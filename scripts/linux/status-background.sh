#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

REPO_ROOT="$(get_repo_root)"
RUN_DIR="${REPO_ROOT}/dist/run"
PID_FILE="${RUN_DIR}/stream-tv.pid"
RUNTIME_FILE="${RUN_DIR}/runtime.json"

if ! SERVER_PID="$(get_running_pid "${PID_FILE}")"; then
  echo "Stream TV: STOPPED"
  exit 0
fi

PORT="$(read_json_field "${RUNTIME_FILE}" "port" "8080")"
MEDIA_DIR="$(read_json_field "${RUNTIME_FILE}" "mediaDir" "(desconhecido)")"
LOG_FILE="$(read_json_field "${RUNTIME_FILE}" "logFile" "${RUN_DIR}/stream-tv.log")"

HEALTH_STATUS="UNREACHABLE"
if curl -fsS --max-time 2 "http://127.0.0.1:${PORT}/actuator/health" 2>/dev/null | grep -q '"UP"'; then
  HEALTH_STATUS="UP"
fi

RAM_MB="$(get_process_rss_mb "${SERVER_PID}")"
UPTIME="$(ps -o etime= -p "${SERVER_PID}" 2>/dev/null | xargs || echo "n/d")"
LAN_IP="$(get_lan_ip)"

echo "Stream TV: RUNNING"
echo "  - PID      : ${SERVER_PID} (java)"
echo "  - Health   : ${HEALTH_STATUS}"
echo "  - RAM      : ${RAM_MB} MB"
echo "  - Uptime   : ${UPTIME}"
echo "  - Midia    : ${MEDIA_DIR}"
echo "  - Local PC : http://localhost:${PORT}"
echo "  - TV LG    : http://${LAN_IP}:${PORT}"
echo "  - Log      : ${LOG_FILE}"
