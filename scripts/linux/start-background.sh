#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

MEDIA_DIR=""
PORT=8080
MAX_HEAP_MB=128
CACHE_DIR=""
OPEN_DASHBOARD=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    -m|--media-dir)
      MEDIA_DIR="$2"
      shift 2
      ;;
    -p|--port)
      PORT="$2"
      shift 2
      ;;
    --max-heap)
      MAX_HEAP_MB="$2"
      shift 2
      ;;
    --cache-dir)
      CACHE_DIR="$2"
      shift 2
      ;;
    -d|--dashboard)
      OPEN_DASHBOARD=1
      shift
      ;;
    -h|--help)
      echo "Uso: $0 [--media-dir DIR] [--port 8080] [--max-heap 128] [--cache-dir DIR] [--dashboard]"
      exit 0
      ;;
    *)
      echo "Opcao desconhecida: $1" >&2
      exit 1
      ;;
  esac
done

REPO_ROOT="$(get_repo_root)"
DIST_DIR="${REPO_ROOT}/dist"
APP_DIR="${DIST_DIR}/app"
WEB_DIR="${DIST_DIR}/web"
RUN_DIR="${DIST_DIR}/run"
PID_FILE="${RUN_DIR}/stream-tv.pid"
RUNTIME_FILE="${RUN_DIR}/runtime.json"
LOG_FILE="${RUN_DIR}/stream-tv.log"

if [[ ! -d "${APP_DIR}" || ! -f "${WEB_DIR}/index.html" ]]; then
  echo "Erro: Distribuicao nao encontrada em dist/. Execute primeiro: ./scripts/linux/build-dist.sh" >&2
  exit 1
fi

if existing_pid="$(get_running_pid "${PID_FILE}")"; then
  ram_mb="$(get_process_rss_mb "${existing_pid}")"
  echo "Stream TV ja esta rodando em background (PID ${existing_pid}, RAM ${ram_mb} MB)."
  if [[ "${OPEN_DASHBOARD}" -eq 1 ]]; then
    exec "${SCRIPT_DIR}/dashboard.sh" --port "${PORT}"
  fi
  echo "Use ./scripts/linux/dashboard.sh para abrir o painel ou ./scripts/linux/stop-background.sh para encerrar."
  exit 0
fi

if [[ -z "${MEDIA_DIR}" ]]; then
  if [[ -n "${STREAMTV_MEDIA_DIRS:-}" ]]; then
    MEDIA_DIR="${STREAMTV_MEDIA_DIRS}"
  else
    MEDIA_DIR="${REPO_ROOT}/media"
    mkdir -p "${MEDIA_DIR}"
  fi
fi

if [[ -z "${CACHE_DIR}" ]]; then
  CACHE_DIR="${STREAMTV_CACHE_DIR:-${REPO_ROOT}/cache}"
fi

mkdir -p "${RUN_DIR}"

JAVA_BIN="$(resolve_java_bin)"
EXTRACTED_JAR="$(get_extracted_app_jar "${APP_DIR}")"
JAR_LEAF="$(basename "${EXTRACTED_JAR}")"
CDS_ARCHIVE="${APP_DIR}/app.jsa"
FFMPEG_BIN="$(resolve_ffmpeg_bin)"
FFPROBE_BIN="$(resolve_ffprobe_bin)"

JVM_ARGS=(
  "-Xms32m"
  "-Xmx${MAX_HEAP_MB}m"
  "-XX:+UseSerialGC"
  "-XX:TieredStopAtLevel=1"
  "-XX:ReservedCodeCacheSize=32m"
  "-Xss256k"
)

CDS_USED="false"
if [[ -f "${CDS_ARCHIVE}" ]]; then
  JVM_ARGS+=("-XX:SharedArchiveFile=app.jsa")
  CDS_USED="true"
fi

DATA_DIR="${STREAMTV_DATA_DIR:-${REPO_ROOT}/data}"
JVM_ARGS+=(
  "-Dspring.main.banner-mode=off"
  "-Dserver.tomcat.threads.max=16"
  "-Dserver.port=${PORT}"
  "-Dstreamtv.media.library-dirs=${MEDIA_DIR}"
  "-Dstreamtv.ffmpeg.cache-dir=${CACHE_DIR}"
  "-Dstreamtv.user-state.data-dir=${DATA_DIR}"
  "-Dstreamtv.web.static-dir=${WEB_DIR}"
  "-Dlogging.file.name=${LOG_FILE}"
)

if [[ -n "${FFMPEG_BIN}" ]]; then
  JVM_ARGS+=("-Dstreamtv.ffmpeg.ffmpeg-path=${FFMPEG_BIN}")
fi
if [[ -n "${FFPROBE_BIN}" ]]; then
  JVM_ARGS+=("-Dstreamtv.ffmpeg.ffprobe-path=${FFPROBE_BIN}")
fi

JVM_ARGS+=("-jar" "${JAR_LEAF}")

START_NS="$(date +%s%N 2>/dev/null || echo 0)"

(
  cd "${APP_DIR}"
  if command -v setsid >/dev/null 2>&1; then
    setsid nohup "${JAVA_BIN}" "${JVM_ARGS[@]}" </dev/null >/dev/null 2>&1 &
  else
    nohup "${JAVA_BIN}" "${JVM_ARGS[@]}" </dev/null >/dev/null 2>&1 &
  fi
  echo $! > "${PID_FILE}"
)

SERVER_PID="$(tr -d '[:space:]' < "${PID_FILE}")"
HEALTH_URL="http://127.0.0.1:${PORT}/actuator/health"
READY=0

for _ in $(seq 1 80); do
  sleep 0.25
  if ! kill -0 "${SERVER_PID}" 2>/dev/null; then
    rm -f "${PID_FILE}"
    echo "Erro: Processo encerrou inesperadamente. Veja o log em ${LOG_FILE}." >&2
    exit 1
  fi
  if curl -fsS --max-time 2 "${HEALTH_URL}" 2>/dev/null | grep -q '"UP"'; then
    READY=1
    break
  fi
done

if [[ "${READY}" -ne 1 ]]; then
  echo "Erro: Servidor iniciou (PID ${SERVER_PID}), mas nao respondeu UP em ${HEALTH_URL}. Veja ${LOG_FILE}." >&2
  exit 1
fi

END_NS="$(date +%s%N 2>/dev/null || echo 0)"
STARTUP_TEXT="n/d"
if [[ "${START_NS}" != "0" && "${END_NS}" != "0" ]]; then
  STARTUP_TEXT="$(awk -v s="${START_NS}" -v e="${END_NS}" 'BEGIN {printf "%.2fs", (e - s) / 1000000000}')"
fi

RAM_MB="$(get_process_rss_mb "${SERVER_PID}")"
LAN_IP="$(get_lan_ip)"
STARTED_AT="$(date -Iseconds)"

if command -v python3 >/dev/null 2>&1; then
  python3 -c '
import json, sys
data = {
  "pid": int(sys.argv[1]),
  "port": int(sys.argv[2]),
  "mediaDir": sys.argv[3],
  "cacheDir": sys.argv[4],
  "webDir": sys.argv[5],
  "logFile": sys.argv[6],
  "cdsUsed": sys.argv[7] == "true",
  "startedAt": sys.argv[8]
}
with open(sys.argv[9], "w", encoding="utf-8") as f:
  json.dump(data, f, indent=2)
' "${SERVER_PID}" "${PORT}" "${MEDIA_DIR}" "${CACHE_DIR}" "${WEB_DIR}" "${LOG_FILE}" "${CDS_USED}" "${STARTED_AT}" "${RUNTIME_FILE}"
else
  cat > "${RUNTIME_FILE}" <<EOF
{
  "pid": ${SERVER_PID},
  "port": ${PORT},
  "mediaDir": "${MEDIA_DIR}",
  "cacheDir": "${CACHE_DIR}",
  "webDir": "${WEB_DIR}",
  "logFile": "${LOG_FILE}",
  "cdsUsed": ${CDS_USED},
  "startedAt": "${STARTED_AT}"
}
EOF
fi

echo "Stream TV iniciado em background!"
echo "  - PID      : ${SERVER_PID}"
echo "  - Startup  : ${STARTUP_TEXT} (CDS: $([[ "${CDS_USED}" == "true" ]] && echo ativo || echo inativo))"
echo "  - RAM atual: ${RAM_MB} MB (heap max: ${MAX_HEAP_MB} MB)"
echo "  - Midia    : ${MEDIA_DIR}"
echo "  - Local PC : http://localhost:${PORT}"
echo "  - TV LG    : http://${LAN_IP}:${PORT}"
echo "  - Log      : ${LOG_FILE}"
echo "  - Painel   : ./scripts/linux/dashboard.sh (pode abrir e fechar sem parar o servidor)"

if [[ "${OPEN_DASHBOARD}" -eq 1 ]]; then
  exec "${SCRIPT_DIR}/dashboard.sh" --port "${PORT}"
fi
