#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

REPO_ROOT="$(get_repo_root)"
PID_FILE="${REPO_ROOT}/dist/run/stream-tv.pid"

if ! SERVER_PID="$(get_running_pid "${PID_FILE}")"; then
  rm -f "${PID_FILE}"
  echo "Stream TV nao esta rodando."
  exit 0
fi

echo "Encerrando Stream TV (PID ${SERVER_PID})..."
kill -TERM "${SERVER_PID}" 2>/dev/null || true

for _ in $(seq 1 25); do
  if ! kill -0 "${SERVER_PID}" 2>/dev/null; then
    break
  fi
  sleep 0.2
done

# Best-effort cleanup of any remaining child ffmpeg processes
for child_pid in $(get_child_ffmpeg_pids "${SERVER_PID}"); do
  kill -TERM "${child_pid}" 2>/dev/null || true
done

if kill -0 "${SERVER_PID}" 2>/dev/null; then
  kill -KILL "${SERVER_PID}" 2>/dev/null || true
  sleep 0.2
fi

for child_pid in $(get_child_ffmpeg_pids "${SERVER_PID}"); do
  kill -KILL "${child_pid}" 2>/dev/null || true
done

rm -f "${PID_FILE}"
echo "Stream TV encerrado com sucesso."
