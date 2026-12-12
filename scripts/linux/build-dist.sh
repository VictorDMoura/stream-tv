#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=common.sh
source "${SCRIPT_DIR}/common.sh"

SKIP_FRONTEND_INSTALL=0
SKIP_CDS=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --skip-frontend-install)
      SKIP_FRONTEND_INSTALL=1
      shift
      ;;
    --skip-cds)
      SKIP_CDS=1
      shift
      ;;
    -h|--help)
      echo "Uso: $0 [--skip-frontend-install] [--skip-cds]"
      exit 0
      ;;
    *)
      echo "Opcao desconhecida: $1" >&2
      exit 1
      ;;
  esac
done

REPO_ROOT="$(get_repo_root)"
FRONTEND_DIR="${REPO_ROOT}/frontend"
BACKEND_DIR="${REPO_ROOT}/backend"
DIST_DIR="${REPO_ROOT}/dist"
WEB_OUT_DIR="${DIST_DIR}/web"
APP_OUT_DIR="${DIST_DIR}/app"
PID_FILE="${DIST_DIR}/run/stream-tv.pid"

if running_pid="$(get_running_pid "${PID_FILE}")"; then
  echo "Erro: Stream TV esta rodando em background (PID ${running_pid}). Pare antes com ./scripts/linux/stop-background.sh." >&2
  exit 1
fi

JAVA_HOME="$(resolve_java_home)"
JAVA_BIN="${JAVA_HOME}/bin/java"
export JAVA_HOME
export PATH="${JAVA_HOME}/bin:${PATH}"
export NG_CLI_ANALYTICS=false

echo "[1/4] Compilando frontend Angular (producao)..."
(
  cd "${FRONTEND_DIR}"
  if [[ "${SKIP_FRONTEND_INSTALL}" -eq 0 && ! -d "node_modules" ]]; then
    npm ci
  fi
  npm run build
)

BROWSER_BUILD_DIR="${FRONTEND_DIR}/dist/stream-tv-frontend/browser"
if [[ ! -f "${BROWSER_BUILD_DIR}/index.html" ]]; then
  echo "Erro: Build estatico do Angular nao encontrado em ${BROWSER_BUILD_DIR}." >&2
  exit 1
fi

rm -rf "${WEB_OUT_DIR}"
mkdir -p "${WEB_OUT_DIR}"
cp -R "${BROWSER_BUILD_DIR}/." "${WEB_OUT_DIR}/"

echo "[2/4] Empacotando backend Spring Boot (Maven)..."
(
  cd "${BACKEND_DIR}"
  chmod +x ./mvnw
  ./mvnw --batch-mode -DskipTests package
)

BUILT_JAR="$(find "${BACKEND_DIR}/target" -maxdepth 1 -type f -name 'stream-tv-backend-*.jar' ! -name '*.original' | head -n 1 || true)"
if [[ -z "${BUILT_JAR}" ]]; then
  echo "Erro: JAR do Spring Boot nao encontrado em backend/target." >&2
  exit 1
fi

echo "[3/4] Extraindo layout otimizado do Spring Boot (-Djarmode=tools)..."
rm -rf "${APP_OUT_DIR}"
"${JAVA_BIN}" -Djarmode=tools -jar "${BUILT_JAR}" extract --destination "${APP_OUT_DIR}" --force

EXTRACTED_JAR="$(get_extracted_app_jar "${APP_OUT_DIR}")"
JAR_LEAF="$(basename "${EXTRACTED_JAR}")"
CDS_ARCHIVE="${APP_OUT_DIR}/app.jsa"

if [[ "${SKIP_CDS}" -eq 0 ]]; then
  echo "[4/4] Gerando arquivo CDS (app.jsa) para startup rapido e menor RAM..."
  (
    cd "${APP_OUT_DIR}"
    if ! "${JAVA_BIN}" \
      -Xms32m \
      -Xmx128m \
      -XX:+UseSerialGC \
      -XX:TieredStopAtLevel=1 \
      -XX:ReservedCodeCacheSize=32m \
      -Xss256k \
      -Xlog:cds=error \
      -XX:ArchiveClassesAtExit=app.jsa \
      -Dspring.context.exit=onRefresh \
      -Dspring.main.banner-mode=off \
      -jar "${JAR_LEAF}"; then
      echo "Aviso: Nao foi possivel gerar app.jsa (CDS); o servidor funcionara normalmente sem CDS." >&2
    fi
  )
else
  echo "[4/4] Geracao de CDS pulada (--skip-cds)."
fi

WEB_SIZE="$(du -sh "${WEB_OUT_DIR}" | awk '{print $1}')"
if [[ -f "${CDS_ARCHIVE}" ]]; then
  CDS_INFO="$(du -sh "${CDS_ARCHIVE}" | awk '{print $1}')"
else
  CDS_INFO="desativado"
fi

echo ""
echo "Distribuicao gerada com sucesso em dist/"
echo "  - Frontend estatico: ${WEB_OUT_DIR} (${WEB_SIZE})"
echo "  - Backend extraido : ${APP_OUT_DIR}"
echo "  - Cache CDS        : ${CDS_INFO}"
echo ""
echo "Proximos comandos:"
echo "  ./scripts/linux/start-background.sh --media-dir \"/caminho/dos/filmes\""
echo "  ./scripts/linux/start-background.sh --media-dir \"/caminho/dos/filmes\" --dashboard"
echo "  ./scripts/linux/dashboard.sh"
