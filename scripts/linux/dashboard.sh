#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

REFRESH_SECONDS=2
PORT=0
LOG_LINES=8
ONCE=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    -r|--refresh)
      REFRESH_SECONDS="$2"
      shift 2
      ;;
    -p|--port)
      PORT="$2"
      shift 2
      ;;
    -l|--log-lines)
      LOG_LINES="$2"
      shift 2
      ;;
    --once)
      ONCE=1
      shift
      ;;
    -h|--help)
      echo "Uso: $0 [--refresh 2] [--port 8080] [--log-lines 8] [--once]"
      exit 0
      ;;
    *)
      echo "Opcao desconhecida: $1" >&2
      exit 1
      ;;
  esac
done

REPO_ROOT="$(get_repo_root)"
LAN_IP="$(get_lan_ip)"

if ! command -v python3 >/dev/null 2>&1; then
  echo "Erro: python3 e necessario para o painel interativo Linux (somente biblioteca padrao)." >&2
  echo "Alternativa rapida: ./scripts/linux/status-background.sh" >&2
  exit 1
fi

exec python3 - "${REPO_ROOT}" "${LAN_IP}" "${PORT}" "${REFRESH_SECONDS}" "${LOG_LINES}" "${ONCE}" <<'PYEOF'
import collections
import datetime
import json
import os
import select
import shutil
import signal
import sys
import time
import urllib.request

try:
    import termios
    import tty
except ImportError:
    termios = None
    tty = None

REPO_ROOT = sys.argv[1]
LAN_IP = sys.argv[2]
REQ_PORT = int(sys.argv[3])
REFRESH_SEC = max(1, int(sys.argv[4]))
INIT_LOG_LINES = max(3, int(sys.argv[5]))
ONCE = sys.argv[6] == "1"

RUN_DIR = os.path.join(REPO_ROOT, "dist", "run")
PID_FILE = os.path.join(RUN_DIR, "stream-tv.pid")
RUNTIME_FILE = os.path.join(RUN_DIR, "runtime.json")
DEFAULT_LOG_FILE = os.path.join(RUN_DIR, "stream-tv.log")

C_RESET = "\033[0m"
C_BOLD = "\033[1m"
C_DIM = "\033[90m"
C_RED = "\033[31m"
C_GREEN = "\033[32m"
C_YELLOW = "\033[33m"
C_CYAN = "\033[36m"
C_WHITE = "\033[97m"

INTERACTIVE = (not ONCE) and sys.stdout.isatty() and sys.stdin.isatty() and (termios is not None)
LOG_OPTIONS = [6, 10, 16]
log_opt_idx = 0
for i, opt in enumerate(LOG_OPTIONS):
    if opt >= INIT_LOG_LINES:
        log_opt_idx = i
        break

paused = False
running_loop = True
prev_net = None
prev_ff_ticks = {}
prev_ff_time = None
prev_width = 0
prev_rendered = 0
first_frame = True


def handle_stop_signal(_signum, _frame):
    global running_loop
    running_loop = False


signal.signal(signal.SIGINT, handle_stop_signal)
signal.signal(signal.SIGTERM, handle_stop_signal)


def fmt_bytes(b):
    if b < 0:
        return "0 B"
    if b >= 1024 ** 3:
        return f"{b / (1024 ** 3):.2f} GB"
    if b >= 1024 ** 2:
        return f"{b / (1024 ** 2):.1f} MB"
    if b >= 1024:
        return f"{b / 1024:.1f} KB"
    return f"{b:.0f} B"


def fmt_throughput(bps):
    if bps <= 0:
        return "0 KB/s"
    mbps = (bps * 8.0) / 1_000_000.0
    if bps >= 1024 ** 2:
        return f"{bps / (1024 ** 2):.2f} MB/s ({mbps:.1f} Mbps)"
    return f"{bps / 1024:.1f} KB/s ({mbps:.2f} Mbps)"


def fmt_bar(pct, width=16):
    pct = max(0.0, min(100.0, pct))
    filled = int(round((pct / 100.0) * width))
    return "[" + ("#" * filled) + ("-" * (width - filled)) + "]"


def fmt_uptime(sec):
    sec = max(0, int(sec))
    days, rem = divmod(sec, 86400)
    hrs, rem = divmod(rem, 3600)
    mins, secs = divmod(rem, 60)
    if days > 0:
        return f"{days}d {hrs:02d}:{mins:02d}:{secs:02d}"
    return f"{hrs:02d}:{mins:02d}:{secs:02d}"


def limit_text(text, max_len):
    if not text:
        return ""
    if max_len <= 3:
        return text[:max_len]
    if len(text) <= max_len:
        return text
    return text[: max_len - 3] + "..."


def read_pid():
    if not os.path.isfile(PID_FILE):
        return None
    try:
        with open(PID_FILE, "r", encoding="utf-8") as f:
            pid = int(f.read().strip())
        os.kill(pid, 0)
        return pid
    except Exception:
        return None


def read_rss_mb(pid):
    try:
        with open(f"/proc/{pid}/status", "r", encoding="utf-8") as f:
            for line in f:
                if line.startswith("VmRSS:"):
                    kb = int(line.split()[1])
                    return kb / 1024.0
    except Exception:
        pass
    return 0.0


def find_child_ffmpeg(parent_pid):
    children = []
    if not parent_pid or not os.path.isdir("/proc"):
        return children
    for entry in os.listdir("/proc"):
        if not entry.isdigit():
            continue
        pid = int(entry)
        try:
            with open(f"/proc/{pid}/stat", "r", encoding="utf-8") as f:
                raw = f.read()
            rparen = raw.rfind(")")
            comm = raw[raw.find("(") + 1 : rparen]
            if comm not in ("ffmpeg", "ffprobe"):
                continue
            fields = raw[rparen + 2 :].split()
            ppid = int(fields[1])
            if ppid != parent_pid:
                continue
            utime = int(fields[11])
            stime = int(fields[12])
            children.append((pid, read_rss_mb(pid), utime + stime))
        except Exception:
            continue
    return children


def read_os_net():
    tcp_sent = None
    tcp_retrans = None
    tx_bytes = 0
    rx_bytes = 0
    nic_errs = 0
    has_nic = False

    try:
        with open("/proc/net/snmp", "r", encoding="utf-8") as f:
            lines = [ln.strip() for ln in f if ln.startswith("Tcp:")]
        if len(lines) >= 2:
            headers = lines[0].split()
            values = lines[1].split()
            mapping = dict(zip(headers, values))
            if "OutSegs" in mapping and "RetransSegs" in mapping:
                tcp_sent = int(mapping["OutSegs"])
                tcp_retrans = int(mapping["RetransSegs"])
    except Exception:
        pass

    try:
        with open("/proc/net/dev", "r", encoding="utf-8") as f:
            for line in f.readlines()[2:]:
                if ":" not in line:
                    continue
                iface, rest = line.split(":", 1)
                iface = iface.strip()
                if iface == "lo" or iface.startswith(("docker", "br-", "veth", "virbr")):
                    continue
                cols = rest.split()
                if len(cols) >= 16:
                    has_nic = True
                    rx_bytes += int(cols[0])
                    nic_errs += int(cols[2]) + int(cols[3]) + int(cols[10]) + int(cols[11])
                    tx_bytes += int(cols[8])
    except Exception:
        pass

    return {
        "ts": time.monotonic(),
        "tcp_sent": tcp_sent,
        "tcp_retrans": tcp_retrans,
        "tx": tx_bytes if has_nic else None,
        "rx": rx_bytes if has_nic else None,
        "errs": nic_errs,
    }


def fetch_dashboard(port):
    url = f"http://127.0.0.1:{port}/api/monitoring/dashboard"
    req = urllib.request.Request(url, headers={"User-Agent": "StreamTV-Dashboard/1.0"})
    try:
        with urllib.request.urlopen(req, timeout=2) as resp:
            return json.loads(resp.read().decode("utf-8"))
    except Exception:
        return None


def read_log_tail(path, count):
    if not os.path.isfile(path):
        return None
    try:
        with open(path, "r", encoding="utf-8", errors="replace") as f:
            return list(collections.deque((ln.rstrip("\r\n") for ln in f), maxlen=count))
    except Exception:
        return []


def render_frame():
    global prev_net, prev_ff_ticks, prev_ff_time, prev_width, prev_rendered, first_frame

    term_size = shutil.get_terminal_size((108, 36))
    width = max(72, term_size.columns)
    safe_w = width - 1
    rule = "=" * min(safe_w, 118)
    sub_rule = "-" * min(safe_w, 118)

    meta = {}
    if os.path.isfile(RUNTIME_FILE):
        try:
            with open(RUNTIME_FILE, "r", encoding="utf-8") as f:
                meta = json.load(f)
        except Exception:
            meta = {}

    port = REQ_PORT if REQ_PORT > 0 else int(meta.get("port") or 8080)
    log_file = str(meta.get("logFile") or DEFAULT_LOG_FILE)
    media_dir = str(meta.get("mediaDir") or "(nao configurado)")
    cds_text = "ativo" if meta.get("cdsUsed") else "inativo"

    pid = read_pid()
    data = fetch_dashboard(port)
    is_online = data is not None

    status_badge = "ONLINE" if is_online else ("INICIANDO / SEM API" if pid else "OFFLINE")
    status_color = C_GREEN if is_online else (C_YELLOW if pid else C_RED)
    pause_tag = " [PAUSADO]" if paused else ""
    now_str = datetime.datetime.now().strftime("%H:%M:%S")

    lines = []

    def add(text, color=C_WHITE):
        lines.append((text, color))

    add(rule, C_CYAN)
    add(f"  STREAM TV - PAINEL DE CONSUMO EM TEMPO REAL  |  {status_badge}  |  {now_str}{pause_tag}", status_color + C_BOLD)
    add(rule, C_CYAN)

    if not is_online:
        add("", C_WHITE)
        add(f"  Servidor nao respondeu em http://127.0.0.1:{port}/api/monitoring/dashboard", C_YELLOW)
        add("  Para iniciar em background:", C_WHITE)
        add('    ./scripts/linux/start-background.sh --media-dir "/caminho/dos/filmes"', C_CYAN)
        add("", C_WHITE)
    else:
        srv = data["server"]
        net = data["network"]
        uptime_txt = fmt_uptime(srv["uptimeSeconds"])
        rss_mb = read_rss_mb(pid) if pid else 0.0

        add(
            f"  PID: {srv['pid']}  |  Uptime: {uptime_txt}  |  CDS: {cds_text}  |  TV: http://{LAN_IP}:{port}  |  PC: http://localhost:{port}",
            C_WHITE,
        )
        add(f"  Biblioteca: {media_dir}", C_DIM)

        # Section 1: CPU, RAM & FFmpeg
        add(sub_rule, C_DIM)
        add("  [1] PROCESSAMENTO, MEMORIA & TRANSCODING", C_CYAN + C_BOLD)

        proc_cpu = float(srv["processCpuPercent"])
        sys_cpu = float(srv["systemCpuPercent"])
        p_txt = f"{proc_cpu:5.1f}%" if proc_cpu >= 0 else "  n/d"
        s_txt = f"{sys_cpu:5.1f}%" if sys_cpu >= 0 else "  n/d"
        cpu_col = C_RED if (proc_cpu >= 75 or sys_cpu >= 85) else (C_YELLOW if (proc_cpu >= 45 or sys_cpu >= 65) else C_GREEN)
        add(
            f"  CPU JVM     : {fmt_bar(max(0.0, proc_cpu))} {p_txt}   |  CPU Sistema : {fmt_bar(max(0.0, sys_cpu))} {s_txt} ({srv['availableProcessors']} cores)",
            cpu_col,
        )

        heap_used = srv["heapUsedBytes"] / (1024 ** 2)
        heap_max = max(1.0, srv["heapMaxBytes"] / (1024 ** 2))
        heap_pct = (heap_used / heap_max) * 100.0
        non_heap = srv["nonHeapUsedBytes"] / (1024 ** 2)
        ram_col = C_RED if heap_pct >= 85 else (C_YELLOW if heap_pct >= 70 else C_WHITE)
        add(
            f"  RAM JVM (OS): {rss_mb:6.1f} MB RSS      |  Heap JVM    : {fmt_bar(heap_pct)} {heap_used:.1f}/{heap_max:.0f} MB ({heap_pct:.0f}%)",
            ram_col,
        )

        sys_tot = srv["systemTotalMemoryBytes"]
        sys_free = srv["systemFreeMemoryBytes"]
        if sys_tot > 0:
            sys_used = sys_tot - sys_free
            sys_pct = (sys_used / sys_tot) * 100.0
            add(
                f"  RAM Host OS : {fmt_bar(sys_pct)} {sys_used / (1024**3):.1f}/{sys_tot / (1024**3):.1f} GB ({sys_pct:.0f}%)  |  Threads: {srv['activeThreads']}  |  Non-Heap: {non_heap:.1f} MB",
                C_WHITE,
            )
        else:
            add(f"  Threads JVM : {srv['activeThreads']}  |  Non-Heap: {non_heap:.1f} MB", C_WHITE)

        ff_procs = find_child_ffmpeg(pid)
        now_mono = time.monotonic()
        clk_tck = os.sysconf(os.sysconf_names.get("SC_CLK_TCK", "SC_CLK_TCK")) if hasattr(os, "sysconf") else 100
        ff_ram = sum(x[1] for x in ff_procs)
        ff_cpu = 0.0
        new_ticks = {}
        cores = max(1, int(srv["availableProcessors"]))
        elapsed_ff = max(0.1, now_mono - prev_ff_time) if prev_ff_time is not None else 0.0
        for fpid, _rmb, ticks in ff_procs:
            new_ticks[fpid] = ticks
            if elapsed_ff > 0 and fpid in prev_ff_ticks:
                delta_sec = max(0.0, (ticks - prev_ff_ticks[fpid]) / float(clk_tck))
                ff_cpu += (delta_sec / (elapsed_ff * cores)) * 100.0
        prev_ff_ticks = new_ticks
        prev_ff_time = now_mono

        running_tr = [t for t in data.get("activeTranscodes", []) if t.get("running")]
        if ff_procs or running_tr:
            ff_pids = ",".join(str(x[0]) for x in ff_procs) if ff_procs else ",".join(str(t["pid"]) for t in running_tr)
            add(
                f"  FFmpeg Ativo: {max(len(ff_procs), len(running_tr))} processo(s) (PID: {ff_pids})  |  CPU: {ff_cpu:.1f}%  |  RAM: {ff_ram:.1f} MB",
                C_YELLOW,
            )
            for tr in running_tr:
                add(
                    f"    -> Transcoding: {limit_text(tr['mediaTitle'], 58)} [Audio #{tr['audioIndex']}] (PID {tr['pid']})",
                    C_YELLOW,
                )
        else:
            add("  FFmpeg Ativo: 0 processos (ocioso — zero consumo de CPU de transcoding)", C_DIM)

        # Section 2: Network & Packet Loss
        add(sub_rule, C_DIM)
        add("  [2] REDE, STREAMING & PERDA DE PACOTES", C_CYAN + C_BOLD)

        cur_net = read_os_net()
        retrans_txt = "coletando..."
        retrans_col = C_WHITE
        nic_txt = "coletando..."
        nic_drop_delta = 0

        if prev_net is not None:
            dt = max(0.2, cur_net["ts"] - prev_net["ts"])
            if cur_net["tx"] is not None and prev_net["tx"] is not None:
                tx_mbps = (max(0, cur_net["tx"] - prev_net["tx"]) * 8.0) / (dt * 1_000_000.0)
                rx_mbps = (max(0, cur_net["rx"] - prev_net["rx"]) * 8.0) / (dt * 1_000_000.0)
                nic_txt = f"TX {tx_mbps:.2f} Mbps | RX {rx_mbps:.2f} Mbps"
                nic_drop_delta = max(0, cur_net["errs"] - prev_net["errs"])
            else:
                nic_txt = "n/d"

            if cur_net["tcp_retrans"] is not None and prev_net["tcp_retrans"] is not None:
                d_ret = max(0, cur_net["tcp_retrans"] - prev_net["tcp_retrans"])
                d_sent = max(0, cur_net["tcp_sent"] - prev_net["tcp_sent"])
                loss_pct = (d_ret / float(d_sent)) * 100.0 if d_sent > 0 else 0.0
                meaningful_sample = d_sent >= 200
                if d_ret >= 20 or (meaningful_sample and loss_pct >= 2.0):
                    tag, retrans_col = "PERDA ALTA", C_RED
                elif d_ret >= 8 or (meaningful_sample and loss_pct >= 0.5):
                    tag, retrans_col = "ATENCAO", C_YELLOW
                else:
                    tag, retrans_col = "ESTAVEL", C_GREEN
                if (not meaningful_sample) and d_ret > 0 and tag == "ESTAVEL":
                    retrans_txt = f"+{d_ret} segs (baixo traf.) [{tag}]"
                else:
                    retrans_txt = f"+{d_ret} segs ({loss_pct:.2f}%) [{tag}]"
            else:
                retrans_txt = "n/d"
        prev_net = cur_net

        add(
            f"  Stream HTTP : {fmt_throughput(net['currentThroughputBytesPerSec'])}  |  Total enviado: {fmt_bytes(net['totalBytesSent'])}  |  Latencia seg: {net['avgSegmentLatencyMs']:.1f} ms",
            C_WHITE,
        )
        add(
            f"  LAN Host OS : {nic_txt}  |  Reqs: {net['totalRequests']} (Stream:{net['streamRequests']} HLS:{net['hlsSegmentRequests']} Pl:{net['hlsPlaylistRequests']} Sub:{net['subtitleRequests']})",
            C_DIM,
        )
        err_col = C_YELLOW if (net["http5xxCount"] > 0 or net["clientDisconnects"] > 5 or nic_drop_delta > 0) else retrans_col
        add(
            f"  Perda/Saude : TCP Retr: {retrans_txt} | NIC Drop: +{nic_drop_delta} | Quedas: {net['clientDisconnects']} | 4xx/5xx: {net['http4xxCount']}/{net['http5xxCount']}",
            err_col,
        )

        # Section 3: Active clients
        add(sub_rule, C_DIM)
        clients = data.get("activeClients", [])
        add(f"  [3] QUEM ESTA ASSISTINDO AGORA ({len(clients)} ativo(s))", C_CYAN + C_BOLD)
        if not clients:
            add(f"  (Nenhum cliente ativo nos ultimos 45s — abra http://{LAN_IP}:{port} na TV LG ou navegador)", C_DIM)
        else:
            add(f"  {'IP':<15} {'DISPOSITIVO':<16} {'FILME / MIDIA':<32} {'MODO':<9} {'TAXA':>11} {'TOTAL':>9} {'QUED':>5}", C_CYAN)
            for cl in clients:
                movie = cl.get("mediaTitle") or "(navegando catalogo)"
                mode = f"HLS A#{cl['audioIndex']}" if cl.get("mode") == "HLS" and cl.get("audioIndex") is not None else str(cl.get("mode", ""))
                bps = cl.get("throughputBytesPerSec", 0)
                if bps >= 1024 ** 2:
                    rate_s = f"{bps / (1024**2):.2f} MB/s"
                elif bps > 0:
                    rate_s = f"{bps / 1024:.0f} KB/s"
                else:
                    rate_s = "0 KB/s"
                row = f"  {limit_text(cl['clientIp'], 15):<15} {limit_text(cl['deviceLabel'], 16):<16} {limit_text(movie, 32):<32} {limit_text(mode, 9):<9} {rate_s:>11} {fmt_bytes(cl['bytesTransferred']):>9} {cl['disconnectCount']:>5}"
                rcol = C_YELLOW if cl["disconnectCount"] > 0 else (C_GREEN if cl["mode"] in ("HLS", "DIRECT") else C_WHITE)
                add(row, rcol)

        events = data.get("recentEvents", [])[:3]
        if events:
            add(sub_rule, C_DIM)
            add("  [4] EVENTOS RECENTES DE STREAMING", C_CYAN + C_BOLD)
            for ev in events:
                ts_s = str(ev.get("timestamp", ""))[11:19] or "--:--:--"
                lvl = ev.get("level", "INFO")
                ecol = C_RED if lvl == "ERROR" else (C_YELLOW if lvl == "WARN" else C_WHITE)
                add(f"  [{ts_s}] [{lvl:<5}] {ev.get('clientIp', ''):<15} {ev.get('message', '')}", ecol)

    # Section 5: Log tail
    add(sub_rule, C_DIM)
    cur_log_lines = INIT_LOG_LINES if ONCE else LOG_OPTIONS[log_opt_idx]
    add(f"  [5] LOGS EM TEMPO REAL ({os.path.basename(log_file)} — ultimas {cur_log_lines} linhas)", C_CYAN + C_BOLD)
    tail = read_log_tail(log_file, cur_log_lines)
    if tail is None:
        add(f"  (Arquivo de log nao encontrado: {log_file})", C_DIM)
    elif not tail:
        add("  (Arquivo de log ainda vazio)", C_DIM)
    else:
        for ln in tail:
            lcol = C_RED if " ERROR " in ln else (C_YELLOW if " WARN " in ln else C_DIM)
            add(f"  {ln}", lcol)

    add(rule, C_CYAN)
    add("  [Q] Sair do painel (SERVIDOR CONTINUA RODANDO)  |  [R] Atualizar  |  [P] Pausar  |  [L] Linhas log", C_CYAN)

    buf = []
    if INTERACTIVE:
        if first_frame or width != prev_width:
            buf.append("\033[2J\033[H")
            first_frame = False
            prev_width = width
        else:
            buf.append("\033[H")

    for text, color in lines:
        clipped = limit_text(text, safe_w)
        if INTERACTIVE:
            buf.append(f"{color}{clipped:<{safe_w}}{C_RESET}\n")
        else:
            buf.append(f"{clipped}\n")

    if INTERACTIVE and prev_rendered > len(lines):
        blank = " " * safe_w
        for _ in range(len(lines), prev_rendered):
            buf.append(f"{blank}\n")
    prev_rendered = len(lines)

    sys.stdout.write("".join(buf))
    sys.stdout.flush()


def main():
    global paused, log_opt_idx, running_loop, prev_net
    if ONCE:
        prev_net = read_os_net()
        time.sleep(0.4)
        render_frame()
        return

    old_tty = None
    if INTERACTIVE:
        old_tty = termios.tcgetattr(sys.stdin.fileno())
        tty.setcbreak(sys.stdin.fileno())
        sys.stdout.write("\033[?25l")
        sys.stdout.flush()

    try:
        while running_loop:
            if not paused:
                render_frame()

            deadline = time.monotonic() + REFRESH_SEC
            while running_loop and time.monotonic() < deadline:
                if INTERACTIVE:
                    rlist, _, _ = select.select([sys.stdin], [], [], 0.15)
                    if rlist:
                        ch = sys.stdin.read(1)
                        if ch in ("q", "Q", "\x1b"):
                            running_loop = False
                            break
                        if ch in ("r", "R"):
                            paused = False
                            break
                        if ch in ("p", "P"):
                            paused = not paused
                            render_frame()
                        if ch in ("l", "L"):
                            log_opt_idx = (log_opt_idx + 1) % len(LOG_OPTIONS)
                            render_frame()
                else:
                    time.sleep(0.15)
    finally:
        if old_tty is not None:
            termios.tcsetattr(sys.stdin.fileno(), termios.TCSADRAIN, old_tty)
        if INTERACTIVE:
            sys.stdout.write("\033[?25h\n")
            sys.stdout.write(f"{C_GREEN}Painel fechado. O servidor Stream TV continua rodando em background.{C_RESET}\n")
            sys.stdout.write(f"{C_DIM}Para encerrar o servidor de fato, execute: ./scripts/linux/stop-background.sh{C_RESET}\n")
            sys.stdout.flush()


if __name__ == "__main__":
    main()
PYEOF
