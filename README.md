# stream-tv

**Idioma / Language:** Português (atual) | [English](README.en.md)

Monorepo de streaming de vídeo sob demanda (VOD) para reproduzir mídia local do PC em uma Smart TV **LG webOS** (ou navegador/tablet) na rede local, com **HLS + FFmpeg**, **Dual Audio**, **legendas WebVTT**, **modo cinema em tela cheia** e **painel de monitoramento em tempo real no terminal**.

## Stack

- **Backend (`backend/`):** Java 21 + Spring Boot 4 (Maven Wrapper) — catálogo seguro (anti-*Path Traversal*), streaming **HTTP Range (`206`)**, **HLS progressivo + Dual Audio** com FFmpeg, inspeção via `ffprobe` (Jackson 3), legendas WebVTT com cache, telemetria em tempo real restrita a `localhost` e entrega estática do frontend em produção.
- **Frontend (`frontend/`):** Angular 22 + `hls.js` (*lazy chunk*) — interface 10-foot UI navegável por controle remoto (D-Pad, tecla Voltar e botões coloridos 🔴🟢🟡🔵 do LG webOS) com modo cinema e bloqueio de download/PiP/menu de contexto.

## Estrutura do Monorepo

```text
stream-tv/
├── backend/              # API, motor HLS/FFmpeg, telemetria e servidor estático (Java / Spring Boot)
├── frontend/             # Cliente Web / LG webOS (Angular)
├── roku/                 # Cliente nativo opcional para Roku TV (BrightScript / SceneGraph)
├── scripts/
│   ├── windows/          # Build (CDS), start/stop/status em background e painel TUI (PowerShell)
│   ├── linux/            # Build (CDS), start/stop/status em background e painel TUI (Bash)
│   └── *.mjs             # Hooks de pre-commit (Husky) e lint multiplataforma
├── .github/              # CI de Pull Requests (Checkstyle, ESLint, Prettier, testes e build)
├── AGENTS.md             # Diretrizes arquiteturais e invariantes imunes ao tempo
├── README.md             # Documentação em Português
└── README.en.md          # Documentation in English
```

---

## Modo Produção Leve em Background (porta única `8080`, zero Node.js)

No modo empacotado, o Spring Boot serve o build estático do Angular diretamente na **porta `8080`** (**sem Node.js rodando**), usando layout extraído (`-Djarmode=tools`), cache **CDS (`app.jsa`)** e tuning enxuto de JVM (`-Xms32m -Xmx128m -XX:+UseSerialGC -XX:TieredStopAtLevel=1`, ~140 MB de RAM total).

---

### Windows — Instalação do zero em computador limpo (`scripts/windows/`)

#### 1. Instalar pré-requisitos

Abra o **PowerShell** e instale Git, JDK 21, Node.js LTS (usado apenas no build) e FFmpeg:

```powershell
winget install --id Git.Git --exact --accept-source-agreements --accept-package-agreements
winget install --id EclipseAdoptium.Temurin.21.JDK --exact --accept-source-agreements --accept-package-agreements
winget install --id OpenJS.NodeJS.LTS --exact --accept-source-agreements --accept-package-agreements
winget install --id Gyan.FFmpeg --exact --accept-source-agreements --accept-package-agreements
```

**Feche e abra um novo PowerShell** para atualizar o `PATH`. Se o PowerShell bloquear scripts `.ps1`, libere uma única vez para seu usuário:

```powershell
Set-ExecutionPolicy -Scope CurrentUser RemoteSigned
```

#### 2. Clonar e gerar o pacote otimizado (`dist/`)

```powershell
git clone https://github.com/VictorDMoura/stream-tv.git
cd stream-tv
.\scripts\windows\build-dist.ps1
```

Isso compila o Angular (`dist\web\`), empacota e extrai o Spring Boot (`dist\app\`) e gera o cache CDS (`dist\app\app.jsa`). Depois do build, o Node.js não é mais necessário para rodar o servidor.

#### 3. Liberar a porta `8080` na rede doméstica (uma única vez)

Abra um **PowerShell como Administrador**:

```powershell
New-NetFirewallRule -DisplayName "Stream TV (8080)" -Direction Inbound -Protocol TCP -LocalPort 8080 -Action Allow -Profile Private
```

> **Atenção:** confirme em *Configurações → Rede e Internet → Propriedades do Wi-Fi/Ethernet* que o perfil da sua rede doméstica está marcado como **Privado**.

#### 4. Iniciar, monitorar no painel e encerrar

```powershell
# Iniciar silenciosamente em background (javaw.exe, sem janela)
.\scripts\windows\start-background.ps1 -MediaDir "C:\caminho\dos\seus\filmes"

# Iniciar e já abrir o painel de consumo no terminal (fechar a janela NÃO para o servidor)
.\scripts\windows\start-background.ps1 -MediaDir "C:\caminho\dos\seus\filmes" -Dashboard

# Ou abrir o painel em uma janela separada dedicada:
.\scripts\windows\start-background.ps1 -MediaDir "C:\caminho\dos\seus\filmes" -NewDashboardWindow

# Abrir o painel de monitoramento a qualquer momento com o servidor já rodando
.\scripts\windows\dashboard.ps1
# (Ou dê duplo clique em scripts\windows\open-dashboard.cmd pelo Explorador de Arquivos)

# Consultar status rápido (PID, health, RAM, URL da TV)
.\scripts\windows\status-background.ps1

# Encerrar o servidor (e eventuais processos FFmpeg filhos)
.\scripts\windows\stop-background.ps1
```

Parâmetros opcionais do `start-background.ps1`:
- `-Port 8080` — porta HTTP (padrão `8080`).
- `-MaxHeapMB 128` — limite máximo de heap da JVM em MB (padrão `128`).
- `-CacheDir "D:\cache-stream-tv"` — pasta de cache de legendas e segmentos HLS (padrão `.\cache`).
- `-Dashboard` / `-NewDashboardWindow` — abre o painel interativo após iniciar.

#### Opcional — Iniciar automaticamente ao ligar o Windows

```powershell
$action = New-ScheduledTaskAction -Execute "powershell.exe" -Argument "-NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File `"$PWD\scripts\windows\start-background.ps1`" -MediaDir `"C:\caminho\dos\seus\filmes`""
$trigger = New-ScheduledTaskTrigger -AtLogOn
Register-ScheduledTask -TaskName "StreamTV" -Action $action -Trigger $trigger -Description "Inicia o Stream TV em background"

# Para remover depois:
Unregister-ScheduledTask -TaskName "StreamTV" -Confirm:$false
```

---

### Linux — Instalação do zero em computador limpo (`scripts/linux/`)

#### 1. Instalar pré-requisitos

**Ubuntu / Debian:**

```bash
sudo apt update
sudo apt install -y git openjdk-21-jdk nodejs npm ffmpeg curl python3
```

**Fedora:**

```bash
sudo dnf install -y git java-21-openjdk-devel nodejs npm ffmpeg curl python3
```

*(Node.js/npm é usado apenas na etapa de build; `python3` usa somente a biblioteca padrão para o painel TUI.)*

#### 2. Clonar e gerar o pacote otimizado (`dist/`)

```bash
git clone https://github.com/VictorDMoura/stream-tv.git
cd stream-tv
chmod +x scripts/linux/*.sh
./scripts/linux/build-dist.sh
```

#### 3. Liberar a porta `8080` no firewall (uma única vez)

```bash
# Ubuntu / Debian (UFW)
sudo ufw allow 8080/tcp

# Fedora / RHEL (firewalld)
sudo firewall-cmd --permanent --add-port=8080/tcp
sudo firewall-cmd --reload
```

#### 4. Iniciar, monitorar no painel e encerrar

```bash
# Iniciar totalmente desacoplado em background (setsid + nohup)
./scripts/linux/start-background.sh --media-dir "/caminho/dos/seus/filmes"

# Iniciar e já abrir o painel de consumo (fechar o terminal ou apertar Q NÃO para o servidor)
./scripts/linux/start-background.sh --media-dir "/caminho/dos/seus/filmes" --dashboard

# Abrir o painel de monitoramento a qualquer momento
./scripts/linux/dashboard.sh

# Consultar status rápido
./scripts/linux/status-background.sh

# Encerrar o servidor com shutdown gracioso (SIGTERM -> cleanup)
./scripts/linux/stop-background.sh
```

Parâmetros opcionais do `start-background.sh`:
- `-m, --media-dir DIR` — pasta da biblioteca de vídeos.
- `-p, --port 8080` — porta HTTP (padrão `8080`).
- `--max-heap 128` — limite máximo de heap em MB (padrão `128`).
- `--cache-dir DIR` — pasta de cache de legendas e HLS.
- `-d, --dashboard` — abre o painel no terminal após subir o servidor.

#### Opcional — Iniciar automaticamente com `systemd --user`

Crie `~/.config/systemd/user/stream-tv.service` (ajuste os caminhos):

```ini
[Unit]
Description=Stream TV Local VOD Server
After=network-online.target

[Service]
Type=forking
WorkingDirectory=/home/SEU_USUARIO/stream-tv
ExecStart=/home/SEU_USUARIO/stream-tv/scripts/linux/start-background.sh --media-dir /caminho/dos/seus/filmes
ExecStop=/home/SEU_USUARIO/stream-tv/scripts/linux/stop-background.sh
PIDFile=/home/SEU_USUARIO/stream-tv/dist/run/stream-tv.pid
Restart=on-failure

[Install]
WantedBy=default.target
```

Ative com:

```bash
systemctl --user daemon-reload
systemctl --user enable --now stream-tv.service
```

---

## Painel de Consumo em Tempo Real (Terminal Dashboard)

O painel (`scripts/windows/dashboard.ps1` ou `scripts/linux/dashboard.sh`) funciona como um monitor independente acoplável ao servidor já em execução:

- **Fechar a janela do terminal, apertar `Q`, `Esc` ou `Ctrl+C` fecha apenas o painel — o servidor continua rodando em background.**
- **O que exibe em tempo real:**
  1. **Processamento & Memória:** CPU da JVM, CPU total do host, RAM real (RSS), Heap/Non-Heap JVM, RAM do sistema, threads e processos **FFmpeg ativos** (PID, CPU%, RAM e qual filme/faixa de áudio está sendo transcodificado).
  2. **Rede, Streaming & Perda de Pacotes:** throughput atual do stream HTTP (`MB/s` e `Mbps`), total transferido, latência média de segmentos (`ms`), TX/RX da interface de rede do SO, **retransmissões TCP** (indicador real de perda de pacotes via `Win32_PerfRawData_Tcpip_TCPv4` no Windows e `/proc/net/snmp` no Linux), descartes/erros da placa de rede, **quedas de conexão HTTP (`Broken Pipe` / `ClientAbort`)** e contadores `4xx/5xx`.
  3. **Quem está assistindo agora:** IP na rede local, dispositivo detectado (`LG webOS TV`, `Android Tablet`, `iPad`, navegador desktop, etc.), **título do filme**, modo (`HLS A#0` / `DIRECT`), taxa de transferência, total consumido e quedas por cliente.
  4. **Eventos recentes e logs ao vivo:** últimas linhas de `dist/run/stream-tv.log` com destaque por nível (`INFO` / `WARN` / `ERROR`).
- **Atalhos no painel:** `Q` / `Esc` sair sem parar o servidor · `R` atualizar agora · `P` pausar/retomar · `L` alternar quantidade de linhas de log (`6` / `10` / `16`).
- **Snapshot único (sem loop):** `.\scripts\windows\dashboard.ps1 -Once` ou `./scripts/linux/dashboard.sh --once`.
- **Privacidade:** o endpoint `GET /api/monitoring/dashboard` aceita requisições **somente de `localhost` (`127.0.0.1` / `::1`)** por padrão (`streamtv.monitoring.loopback-only=true`), impedindo que outros dispositivos da rede leiam métricas do servidor.

---

## Assistir na TV LG webOS (ou PC/tablet)

Ao iniciar, o script exibe o endereço exato na sua rede local. Basta abrir no navegador da TV:

```text
http://<IP-DO-SEU-PC>:8080
```

### Atualizar para uma nova versão

```powershell
# Windows
.\scripts\windows\stop-background.ps1
git pull
.\scripts\windows\build-dist.ps1
.\scripts\windows\start-background.ps1 -MediaDir "C:\caminho\dos\seus\filmes"
```

```bash
# Linux
./scripts/linux/stop-background.sh
git pull
./scripts/linux/build-dist.sh
./scripts/linux/start-background.sh --media-dir "/caminho/dos/seus/filmes"
```

---

## Cliente nativo Roku TV (opcional)

Além do frontend Angular para LG webOS, o repositório inclui um cliente nativo opcional em `roku/` (BrightScript / SceneGraph) que consome a mesma API REST e os streams HLS do backend, com seleção de faixa de áudio e configuração do IP do servidor salva na própria TV (`roRegistrySection`).

- Guia passo a passo e scripts: [roku/README.md](roku/README.md)
- Guia interativo no navegador (checklist, simulador do Modo Desenvolvedor, gerador de `.env` e teste de conexão via `npm run roku:guide`): [roku/setup-guide.html](roku/setup-guide.html)
- Configuração guiada no terminal: `npm run roku:setup`

---

## Modo Desenvolvimento (com hot-reload)

```powershell
# Terminal 1 — Backend
cd backend
$env:STREAMTV_MEDIA_DIRS = "C:\caminho\dos\seus\filmes"
.\mvnw.cmd spring-boot:run

# Terminal 2 — Frontend (proxy /api -> localhost:8080)
cd frontend
npm run start:lan
```

Acesse em `http://localhost:4200` (ou `http://<IP-DO-PC>:4200` na rede local).

---

## Qualidade, Lint e Testes

Na primeira vez após clonar (para desenvolvimento), instale os hooks `pre-commit` do **Husky** na raiz:

```bash
npm install
```

Comandos de verificação:

```bash
# Todos os linters do monorepo (Checkstyle + ESLint + Prettier)
npm run lint

# Backend (compila, roda testes e Checkstyle)
cd backend
./mvnw verify    # ou .\mvnw.cmd verify no Windows

# Frontend (ESLint, Prettier, testes e build)
cd frontend
npm run lint
npm run format:check
npm test -- --watch=false
npm run build
```

Ao abrir um Pull Request no GitHub, o workflow [ci.yml](.github/workflows/ci.yml) executa automaticamente todos esses checks de backend e frontend.
