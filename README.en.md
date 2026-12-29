# stream-tv

**Language / Idioma:** English (current) | [Português (BR)](README.md)

Local Video-on-Demand (VOD) streaming monorepo for playing local media from your host PC on an **LG webOS** Smart TV (or browser/tablet) over LAN, featuring **progressive HLS + FFmpeg**, **Dual Audio switching**, **WebVTT subtitles**, **fullscreen cinema mode**, and a **live terminal consumption dashboard**.

## Tech Stack

- **Backend (`backend/`):** Java 21 + Spring Boot 4 (Maven Wrapper) — secure media catalog (anti-Path Traversal), **HTTP Range (`206`)** streaming, **progressive HLS + Dual Audio** via FFmpeg, `ffprobe` metadata inspection (Jackson 3), cached WebVTT subtitles, localhost-restricted real-time telemetry, and static frontend serving in production.
- **Frontend (`frontend/`):** Angular 22 + `hls.js` (lazy-loaded chunk) — 10-foot UI operable with TV remote controls (D-Pad, Back key, and LG webOS colored buttons 🔴🟢🟡🔵), fullscreen cinema player, and download/PiP/context-menu hardening.

## Monorepo Layout

```text
stream-tv/
├── backend/              # REST API, HLS/FFmpeg engine, telemetry & static file server (Java / Spring Boot)
├── frontend/             # Web / LG webOS client (Angular)
├── roku/                 # Optional native Roku TV client (BrightScript / SceneGraph)
├── scripts/
│   ├── windows/          # Production build (CDS), background lifecycle & terminal dashboard (PowerShell)
│   ├── linux/            # Production build (CDS), background lifecycle & terminal dashboard (Bash)
│   └── *.mjs             # Cross-platform Husky pre-commit & lint helpers
├── .github/              # Pull Request CI workflow (Checkstyle, ESLint, Prettier, tests & build)
├── AGENTS.md             # Timeless architectural boundaries & engineering invariants
├── README.md             # Documentação em Português
└── README.en.md          # Documentation in English
```

---

## Lightweight Background Production Mode (Single Port `8080`, Zero Node.js)

In packaged mode, Spring Boot serves the compiled Angular production bundle directly on **port `8080`** (**no Node.js running at runtime**), using Spring Boot's extracted JAR layout (`-Djarmode=tools`), JDK 21 **CDS (`app.jsa`)**, and lean JVM tuning (`-Xms32m -Xmx128m -XX:+UseSerialGC -XX:TieredStopAtLevel=1`, ~140 MB total RAM).

---

### Windows — Clean PC Setup (`scripts/windows/`)

#### 1. Install Prerequisites

Open **PowerShell** and install Git, JDK 21, Node.js LTS (only required during build), and FFmpeg:

```powershell
winget install --id Git.Git --exact --accept-source-agreements --accept-package-agreements
winget install --id EclipseAdoptium.Temurin.21.JDK --exact --accept-source-agreements --accept-package-agreements
winget install --id OpenJS.NodeJS.LTS --exact --accept-source-agreements --accept-package-agreements
winget install --id Gyan.FFmpeg --exact --accept-source-agreements --accept-package-agreements
```

**Close and reopen PowerShell** so the updated `PATH` takes effect. If PowerShell blocks `.ps1` scripts, enable local scripts once for your user:

```powershell
Set-ExecutionPolicy -Scope CurrentUser RemoteSigned
```

#### 2. Clone and Build the Distribution (`dist/`)

```powershell
git clone https://github.com/VictorDMoura/stream-tv.git
cd stream-tv
.\scripts\windows\build-dist.ps1
```

This builds Angular into `dist\web\`, packages and extracts Spring Boot into `dist\app\`, and generates the CDS cache (`dist\app\app.jsa`). After this build, Node.js is no longer needed to run the server.

#### 3. Allow Port `8080` on Your Private LAN Firewall (One-Time)

Open **PowerShell as Administrator**:

```powershell
New-NetFirewallRule -DisplayName "Stream TV (8080)" -Direction Inbound -Protocol TCP -LocalPort 8080 -Action Allow -Profile Private
```

> **Note:** make sure your home Wi-Fi/Ethernet network profile is set to **Private** in Windows *Settings → Network & internet*.

#### 4. Start, Monitor with the Terminal Dashboard, and Stop

```powershell
# Start silently in the background (javaw.exe, no console window)
.\scripts\windows\start-background.ps1 -MediaDir "C:\path\to\your\movies"

# Start and immediately open the live terminal dashboard (closing it NEVER stops the server)
.\scripts\windows\start-background.ps1 -MediaDir "C:\path\to\your\movies" -Dashboard

# Or launch the dashboard in a separate dedicated PowerShell window:
.\scripts\windows\start-background.ps1 -MediaDir "C:\path\to\your\movies" -NewDashboardWindow

# Attach the live dashboard anytime while the server is running
.\scripts\windows\dashboard.ps1
# (Or double-click scripts\windows\open-dashboard.cmd from File Explorer)

# Check quick status (PID, health, RAM, TV URL)
.\scripts\windows\status-background.ps1

# Stop the background server (and any child FFmpeg processes)
.\scripts\windows\stop-background.ps1
```

Optional `start-background.ps1` parameters:
- `-Port 8080` — HTTP port (default `8080`).
- `-MaxHeapMB 128` — maximum JVM heap in MB (default `128`).
- `-CacheDir "D:\stream-tv-cache"` — subtitle and HLS segment cache directory (default `.\cache`).
- `-Dashboard` / `-NewDashboardWindow` — opens the live terminal dashboard after startup.

#### Optional — Auto-Start on Windows Logon

```powershell
$action = New-ScheduledTaskAction -Execute "powershell.exe" -Argument "-NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File `"$PWD\scripts\windows\start-background.ps1`" -MediaDir `"C:\path\to\your\movies`""
$trigger = New-ScheduledTaskTrigger -AtLogOn
Register-ScheduledTask -TaskName "StreamTV" -Action $action -Trigger $trigger -Description "Starts Stream TV in the background"

# To remove auto-start later:
Unregister-ScheduledTask -TaskName "StreamTV" -Confirm:$false
```

---

### Linux — Clean PC Setup (`scripts/linux/`)

#### 1. Install Prerequisites

**Ubuntu / Debian:**

```bash
sudo apt update
sudo apt install -y git openjdk-21-jdk nodejs npm ffmpeg curl python3
```

**Fedora:**

```bash
sudo dnf install -y git java-21-openjdk-devel nodejs npm ffmpeg curl python3
```

*(Node.js/npm is only required during the build step; `python3` uses only the standard library for the terminal dashboard.)*

#### 2. Clone and Build the Distribution (`dist/`)

```bash
git clone https://github.com/VictorDMoura/stream-tv.git
cd stream-tv
chmod +x scripts/linux/*.sh
./scripts/linux/build-dist.sh
```

#### 3. Allow Port `8080` Through the Firewall (One-Time)

```bash
# Ubuntu / Debian (UFW)
sudo ufw allow 8080/tcp

# Fedora / RHEL (firewalld)
sudo firewall-cmd --permanent --add-port=8080/tcp
sudo firewall-cmd --reload
```

#### 4. Start, Monitor with the Terminal Dashboard, and Stop

```bash
# Start fully detached in the background (setsid + nohup)
./scripts/linux/start-background.sh --media-dir "/path/to/your/movies"

# Start and immediately attach the live dashboard (closing the terminal or pressing Q NEVER stops the server)
./scripts/linux/start-background.sh --media-dir "/path/to/your/movies" --dashboard

# Attach the live terminal dashboard anytime
./scripts/linux/dashboard.sh

# Check quick status
./scripts/linux/status-background.sh

# Gracefully stop the server (SIGTERM -> cleanup)
./scripts/linux/stop-background.sh
```

Optional `start-background.sh` flags:
- `-m, --media-dir DIR` — path to your media folder.
- `-p, --port 8080` — HTTP port (default `8080`).
- `--max-heap 128` — maximum JVM heap in MB (default `128`).
- `--cache-dir DIR` — subtitle and HLS segment cache folder.
- `-d, --dashboard` — opens the terminal dashboard after the server boots.

#### Optional — Auto-Start with `systemd --user`

Create `~/.config/systemd/user/stream-tv.service` (adjust paths for your machine):

```ini
[Unit]
Description=Stream TV Local VOD Server
After=network-online.target

[Service]
Type=forking
WorkingDirectory=/home/YOUR_USER/stream-tv
ExecStart=/home/YOUR_USER/stream-tv/scripts/linux/start-background.sh --media-dir /path/to/your/movies
ExecStop=/home/YOUR_USER/stream-tv/scripts/linux/stop-background.sh
PIDFile=/home/YOUR_USER/stream-tv/dist/run/stream-tv.pid
Restart=on-failure

[Install]
WantedBy=default.target
```

Enable and start it:

```bash
systemctl --user daemon-reload
systemctl --user enable --now stream-tv.service
```

---

## Live Terminal Consumption Dashboard

The terminal dashboard (`scripts/windows/dashboard.ps1` or `scripts/linux/dashboard.sh`) is an independent read-only monitor that attaches to the running background server:

- **Closing the terminal window, pressing `Q`, `Esc`, or `Ctrl+C` closes ONLY the dashboard — the server keeps running in the background.**
- **What it monitors in real time:**
  1. **CPU, Memory & Transcoding:** JVM CPU %, host system CPU %, OS Resident Memory (RSS), JVM Heap & Non-Heap usage, host RAM, thread count, and active **FFmpeg processes** (PID, CPU %, RAM, and which movie/audio track is being transcoded).
  2. **Network, Streaming & Packet Loss Indicators:** live HTTP streaming throughput (`MB/s` & `Mbps`), total bytes transferred, average segment latency (`ms`), OS LAN interface TX/RX throughput, **TCP retransmissions** (real OS-level packet loss indicator via `Win32_PerfRawData_Tcpip_TCPv4` on Windows and `/proc/net/snmp` on Linux), NIC packet errors/discards, **HTTP disconnects (`Broken Pipe` / `ClientAbort`)**, and `4xx/5xx` error counts.
  3. **Active Viewers:** LAN IP address, detected device (`LG webOS TV`, `Android Tablet`, `iPad`, desktop browser, etc.), **currently playing movie**, playback mode (`HLS A#0` / `DIRECT`), bitrate, total transferred, and disconnect count per client.
  4. **Recent Events & Live Logs:** recent streaming events plus a live color-coded tail of `dist/run/stream-tv.log`.
- **Keyboard shortcuts:** `Q` / `Esc` exit dashboard (server keeps running) · `R` refresh now · `P` pause/resume · `L` cycle log tail size (`6` / `10` / `16` lines).
- **One-shot snapshot mode:** `.\scripts\windows\dashboard.ps1 -Once` or `./scripts/linux/dashboard.sh --once`.
- **Security:** `GET /api/monitoring/dashboard` is restricted to **loopback (`127.0.0.1` / `::1`)** by default (`streamtv.monitoring.loopback-only=true`), so other devices on the LAN cannot inspect host telemetry.

---

## Watching on Your LG webOS TV (or PC / Tablet)

After starting the server, open the printed LAN address in your TV's web browser:

```text
http://<YOUR-PC-LAN-IP>:8080
```

### Upgrading to a New Version

```powershell
# Windows
.\scripts\windows\stop-background.ps1
git pull
.\scripts\windows\build-dist.ps1
.\scripts\windows\start-background.ps1 -MediaDir "C:\path\to\your\movies"
```

```bash
# Linux
./scripts/linux/stop-background.sh
git pull
./scripts/linux/build-dist.sh
./scripts/linux/start-background.sh --media-dir "/path/to/your/movies"
```

---

## Native Roku TV Client (Optional)

Alongside the Angular client for LG webOS, this repository includes an optional native Roku TV client in `roku/` (BrightScript / SceneGraph) that consumes the same REST API and HLS streams from the backend, with audio track selection and server URL persistence on the TV (`roRegistrySection`).

- Setup instructions and CLI scripts: [roku/README.md](roku/README.md)
- Interactive browser setup guide (checklist, Developer Mode simulator, `.env` generator, and connection test via `npm run roku:guide`): [roku/setup-guide.html](roku/setup-guide.html)
- Interactive terminal setup wizard: `npm run roku:setup`

---

## Development Mode (with Hot-Reload)

```bash
# Terminal 1 — Backend
cd backend
export STREAMTV_MEDIA_DIRS="/path/to/your/movies"   # PowerShell: $env:STREAMTV_MEDIA_DIRS = "..."
./mvnw spring-boot:run                              # Windows: .\mvnw.cmd spring-boot:run

# Terminal 2 — Frontend (proxies /api -> localhost:8080)
cd frontend
npm run start:lan
```

Open `http://localhost:4200` (or `http://<PC-LAN-IP>:4200` on the LAN).

---

## Code Quality, Linting & Tests

On first clone (for development), install root **Husky** `pre-commit` hooks:

```bash
npm install
```

Verification commands:

```bash
# Run all monorepo linters (Checkstyle + ESLint + Prettier)
npm run lint

# Backend (compile, tests, Checkstyle)
cd backend
./mvnw verify    # or .\mvnw.cmd verify on Windows

# Frontend (ESLint, Prettier, tests, build)
cd frontend
npm run lint
npm run format:check
npm test -- --watch=false
npm run build
```

Opening a Pull Request automatically triggers the GitHub Actions workflow [ci.yml](.github/workflows/ci.yml) across both backend and frontend.
