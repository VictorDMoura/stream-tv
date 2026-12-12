#!/usr/bin/env bash
set -euo pipefail

get_repo_root() {
  local script_dir
  script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
  (cd "${script_dir}/../.." && pwd)
}

resolve_java_bin() {
  if [[ -n "${JAVA_HOME:-}" && -x "${JAVA_HOME}/bin/java" ]]; then
    echo "${JAVA_HOME}/bin/java"
    return 0
  fi

  if command -v java >/dev/null 2>&1; then
    command -v java
    return 0
  fi

  local candidate
  for candidate in /usr/lib/jvm/*21*/bin/java /usr/lib/jvm/java-21*/bin/java /opt/jdk-21*/bin/java; do
    if [[ -x "${candidate}" ]]; then
      echo "${candidate}"
      return 0
    fi
  done

  echo "Erro: JDK 21 nao encontrado. Instale OpenJDK/Temurin 21 (ex.: sudo apt install openjdk-21-jdk)." >&2
  return 1
}

resolve_java_home() {
  local java_bin
  java_bin="$(resolve_java_bin)"
  java_bin="$(readlink -f "${java_bin}")"
  dirname "$(dirname "${java_bin}")"
}

resolve_ffmpeg_bin() {
  command -v ffmpeg 2>/dev/null || true
}

resolve_ffprobe_bin() {
  command -v ffprobe 2>/dev/null || true
}

get_extracted_app_jar() {
  local app_dir="$1"
  local jar
  jar="$(find "${app_dir}" -maxdepth 1 -type f -name '*.jar' | head -n 1 || true)"
  if [[ -z "${jar}" ]]; then
    echo "Erro: JAR extraido nao encontrado em ${app_dir}. Execute ./scripts/linux/build-dist.sh primeiro." >&2
    return 1
  fi
  echo "${jar}"
}

get_lan_ip() {
  local ip=""
  if command -v ip >/dev/null 2>&1; then
    ip="$(ip route get 1.1.1.1 2>/dev/null | awk '{for(i=1;i<=NF;i++) if($i=="src") {print $(i+1); exit}}' || true)"
  fi
  if [[ -z "${ip}" ]] && command -v hostname >/dev/null 2>&1; then
    ip="$(hostname -I 2>/dev/null | awk '{print $1}' || true)"
  fi
  if [[ -z "${ip}" ]]; then
    ip="127.0.0.1"
  fi
  echo "${ip}"
}

get_running_pid() {
  local pid_file="$1"
  if [[ ! -f "${pid_file}" ]]; then
    return 1
  fi

  local pid
  pid="$(tr -d '[:space:]' < "${pid_file}" 2>/dev/null || true)"
  if [[ ! "${pid}" =~ ^[0-9]+$ ]]; then
    return 1
  fi

  if ! kill -0 "${pid}" 2>/dev/null; then
    return 1
  fi

  if [[ -r "/proc/${pid}/comm" ]]; then
    local comm
    comm="$(cat "/proc/${pid}/comm" 2>/dev/null || true)"
    if [[ "${comm}" != "java" ]]; then
      return 1
    fi
  fi

  echo "${pid}"
  return 0
}

get_process_rss_mb() {
  local pid="$1"
  if [[ -r "/proc/${pid}/status" ]]; then
    awk '/^VmRSS:/ {printf "%.1f", $2 / 1024}' "/proc/${pid}/status"
    return 0
  fi
  ps -o rss= -p "${pid}" 2>/dev/null | awk '{printf "%.1f", $1 / 1024}' || echo "0.0"
}

get_child_ffmpeg_pids() {
  local parent_pid="$1"
  if command -v pgrep >/dev/null 2>&1; then
    pgrep -P "${parent_pid}" -f 'ff(mpeg|probe)' 2>/dev/null || true
    return 0
  fi
  ps --ppid "${parent_pid}" -o pid=,comm= 2>/dev/null | awk '$2 ~ /^ff(mpeg|probe)$/ {print $1}' || true
}

read_json_field() {
  local json_file="$1"
  local field="$2"
  local default_val="${3:-}"
  if [[ ! -f "${json_file}" ]]; then
    echo "${default_val}"
    return 0
  fi
  if command -v python3 >/dev/null 2>&1; then
    python3 -c '
import json, sys
try:
    with open(sys.argv[1], "r", encoding="utf-8") as f:
        data = json.load(f)
    val = data.get(sys.argv[2], sys.argv[3])
    if isinstance(val, bool):
        print("true" if val else "false")
    elif val is None:
        print(sys.argv[3])
    else:
        print(val)
except Exception:
    print(sys.argv[3])
' "${json_file}" "${field}" "${default_val}"
    return 0
  fi
  local extracted
  extracted="$(sed -n "s/.*\"${field}\"[[:space:]]*:[[:space:]]*\"\\([^\"]*\\)\".*/\\1/p" "${json_file}" | head -n 1 || true)"
  if [[ -z "${extracted}" ]]; then
    extracted="$(sed -n "s/.*\"${field}\"[[:space:]]*:[[:space:]]*\\([0-9a-zA-Z._-]*\\).*/\\1/p" "${json_file}" | head -n 1 || true)"
  fi
  echo "${extracted:-${default_val}}"
}
