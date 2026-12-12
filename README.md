# stream-tv

Monorepo de streaming de vídeo sob demanda (VOD) para reproduzir mídia local do PC em uma Smart TV **LG webOS** (ou navegador/tablet) na rede local, com **HLS + FFmpeg**, **Dual Audio**, **legendas WebVTT** e **modo cinema em tela cheia**.

## Stack

- **Backend (`backend/`):** Java 21 + Spring Boot 4 (Maven Wrapper) — catálogo seguro (anti-*Path Traversal*), streaming **HTTP Range (`206`)**, **HLS progressivo + Dual Audio** com FFmpeg, inspeção via `ffprobe` (Jackson 3), legendas WebVTT com cache e entrega estática do frontend em produção.
- **Frontend (`frontend/`):** Angular 22 + `hls.js` (*lazy chunk*) — interface 10-foot UI navegável por controle remoto (D-Pad, tecla Voltar e botões coloridos 🔴🟢🟡🔵 do LG webOS) com modo cinema e bloqueio de download/PiP/menu de contexto.

## Estrutura do Monorepo

```text
stream-tv/
├── backend/       # API, motor HLS/FFmpeg e servidor estático (Java / Spring Boot / Maven)
├── frontend/      # Cliente Web / LG webOS (Angular)
├── scripts/       # Build de produção (CDS), start/stop/status em background e pre-commit
├── .github/       # CI de Pull Requests (Checkstyle, ESLint, Prettier, testes e build)
├── AGENTS.md      # Diretrizes arquiteturais e invariantes imunes ao tempo
└── README.md
```

---

## Como instalar e rodar em background em qualquer computador limpo (Windows)

Neste modo o Spring Boot serve o build estático do Angular diretamente na **porta `8080`** (**zero Node.js rodando**), usando **`javaw.exe`** silencioso + **CDS (`app.jsa`)** + heap enxuto (`-Xmx128m`).

### 1. Instalar os pré-requisitos

Abra o **PowerShell** e instale Git, JDK 21, Node.js LTS (usado apenas no build) e FFmpeg:

```powershell
winget install --id Git.Git --exact --accept-source-agreements --accept-package-agreements
winget install --id EclipseAdoptium.Temurin.21.JDK --exact --accept-source-agreements --accept-package-agreements
winget install --id OpenJS.NodeJS.LTS --exact --accept-source-agreements --accept-package-agreements
winget install --id Gyan.FFmpeg --exact --accept-source-agreements --accept-package-agreements
```

**Feche e abra um novo PowerShell** para carregar o `PATH` atualizado.

*(Se o PowerShell do computador limpo bloquear execução de scripts `.ps1`, libere uma única vez para seu usuário:)*

```powershell
Set-ExecutionPolicy -Scope CurrentUser RemoteSigned
```

### 2. Clonar o repositório

```powershell
git clone https://github.com/VictorDMoura/stream-tv.git
cd stream-tv
```

### 3. Gerar o pacote otimizado (`dist/`)

```powershell
.\scripts\build-dist.ps1
```

Isso executa automaticamente:
1. `npm ci` + `ng build` do Angular → copia o estático para `dist\web\`.
2. `.\mvnw.cmd -DskipTests package` do Spring Boot → extrai o layout otimizado (`-Djarmode=tools`) em `dist\app\`.
3. Gera o cache **CDS (`dist\app\app.jsa`)** para startup mais rápido e menor uso de memória.

*(Depois desse build, o Node.js não é mais necessário para rodar o servidor.)*

### 4. Liberar a porta `8080` na rede doméstica (uma única vez)

Abra um **PowerShell como Administrador** e libere apenas a porta `8080` no perfil **Private** (rede doméstica):

```powershell
New-NetFirewallRule -DisplayName "Stream TV (8080)" -Direction Inbound -Protocol TCP -LocalPort 8080 -Action Allow -Profile Private
```

> **Atenção:** confirme em *Configurações → Rede e Internet → Propriedades do Wi-Fi/Ethernet* que o perfil da sua rede doméstica está marcado como **Privado** (e não *Público*).

### 5. Iniciar, monitorar e parar em background

```powershell
# Iniciar silenciosamente em background (aponte a pasta onde estão seus filmes)
.\scripts\start-background.ps1 -MediaDir "C:\caminho\dos\seus\filmes"

# Ver status, PID, RAM consumida, health e link exato para a TV
.\scripts\status-background.ps1

# Encerrar o servidor em background
.\scripts\stop-background.ps1
```

Parâmetros opcionais do `start-background.ps1`:
- `-Port 8080` — porta HTTP (padrão `8080`).
- `-MaxHeapMB 128` — limite máximo de heap da JVM em MB (padrão `128`).
- `-CacheDir "D:\cache-stream-tv"` — pasta de cache de legendas e segmentos HLS (padrão `.\cache`).

### 6. Assistir na TV LG webOS (ou PC/tablet)

Ao iniciar, o script imprime o endereço da sua rede local — basta abrir no navegador da TV:

```text
http://<IP-DO-SEU-PC>:8080
```

### Opcional — Iniciar automaticamente ao ligar o Windows

Para subir o servidor sozinho ao fazer login (sem abrir janela):

```powershell
$action = New-ScheduledTaskAction -Execute "powershell.exe" -Argument "-NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File `"$PWD\scripts\start-background.ps1`" -MediaDir `"C:\caminho\dos\seus\filmes`""
$trigger = New-ScheduledTaskTrigger -AtLogOn
Register-ScheduledTask -TaskName "StreamTV" -Action $action -Trigger $trigger -Description "Inicia o Stream TV em background"

# Para remover a inicializacao automatica depois:
Unregister-ScheduledTask -TaskName "StreamTV" -Confirm:$false
```

### Atualizar para uma nova versão

```powershell
.\scripts\stop-background.ps1
git pull
.\scripts\build-dist.ps1
.\scripts\start-background.ps1 -MediaDir "C:\caminho\dos\seus\filmes"
```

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

```powershell
npm install
```

Comandos de verificação:

```powershell
# Todos os linters do monorepo (Checkstyle + ESLint + Prettier)
npm run lint

# Backend (compila, roda testes e Checkstyle)
cd backend
.\mvnw.cmd verify

# Frontend (ESLint, Prettier, testes e build)
cd frontend
npm run lint
npm run format:check
npm test -- --watch=false
npm run build
```

Ao abrir um Pull Request no GitHub, o workflow [ci.yml](.github/workflows/ci.yml) executa automaticamente todos esses checks de backend e frontend.
