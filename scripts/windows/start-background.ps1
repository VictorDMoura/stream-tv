param(
  [string]$MediaDir,
  [int]$Port = 8080,
  [int]$MaxHeapMB = 128,
  [string]$CacheDir,
  [switch]$Dashboard,
  [switch]$NewDashboardWindow
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'common.ps1')

$repoRoot = Get-RepoRoot
$distDir = Join-Path $repoRoot 'dist'
$appDir = Join-Path $distDir 'app'
$webDir = Join-Path $distDir 'web'
$runDir = Join-Path $distDir 'run'
$pidFile = Join-Path $runDir 'stream-tv.pid'
$runtimeFile = Join-Path $runDir 'runtime.json'
$logFile = Join-Path $runDir 'stream-tv.log'
$dashboardScript = Join-Path $PSScriptRoot 'dashboard.ps1'

if (-not (Test-Path $appDir) -or -not (Test-Path (Join-Path $webDir 'index.html'))) {
  throw 'Distribuicao nao encontrada em dist\. Execute primeiro: .\scripts\windows\build-dist.ps1'
}

$existing = Get-RunningStreamTvProcess -PidFile $pidFile
if ($existing) {
  $ramMb = [math]::Round($existing.WorkingSet64 / 1MB, 1)
  Write-Host "Stream TV ja esta rodando em background (PID $($existing.Id), RAM $ramMb MB)." -ForegroundColor Yellow
  if ($NewDashboardWindow) {
    Start-Process -FilePath 'powershell.exe' -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File `"$dashboardScript`" -Port $Port"
  } elseif ($Dashboard) {
    & $dashboardScript -Port $Port
  } else {
    Write-Host 'Use .\scripts\windows\dashboard.ps1 para abrir o painel ou .\scripts\windows\stop-background.ps1 para encerrar.'
  }
  exit 0
}

if (-not $MediaDir) {
  if ($env:STREAMTV_MEDIA_DIRS) {
    $MediaDir = $env:STREAMTV_MEDIA_DIRS
  } else {
    $MediaDir = Join-Path $repoRoot 'media'
    if (-not (Test-Path $MediaDir)) {
      New-Item -ItemType Directory -Path $MediaDir -Force | Out-Null
    }
  }
}
if ($MediaDir.Length -gt 3 -and $MediaDir.EndsWith('\')) {
  $MediaDir = $MediaDir.TrimEnd('\')
}

if (-not $CacheDir) {
  $CacheDir = if ($env:STREAMTV_CACHE_DIR) { $env:STREAMTV_CACHE_DIR } else { Join-Path $repoRoot 'cache' }
}
if ($CacheDir.Length -gt 3 -and $CacheDir.EndsWith('\')) {
  $CacheDir = $CacheDir.TrimEnd('\')
}

New-Item -ItemType Directory -Path $runDir -Force | Out-Null

$javaHome = Resolve-JavaHome
$javawExe = Join-Path $javaHome 'bin\javaw.exe'
if (-not (Test-Path $javawExe)) {
  $javawExe = Join-Path $javaHome 'bin\java.exe'
}

$extractedJar = Get-ExtractedAppJar -AppDir $appDir
$jarFileName = Split-Path -Leaf $extractedJar
$cdsArchive = Join-Path $appDir 'app.jsa'
$ffmpegBinDir = Resolve-FfmpegBinDir

$jvmArgs = New-Object System.Collections.Generic.List[string]
$jvmArgs.Add('-Xms32m')
$jvmArgs.Add("-Xmx${MaxHeapMB}m")
$jvmArgs.Add('-XX:+UseSerialGC')
$jvmArgs.Add('-XX:TieredStopAtLevel=1')
$jvmArgs.Add('-XX:ReservedCodeCacheSize=32m')
$jvmArgs.Add('-Xss256k')
if (Test-Path $cdsArchive) {
  $jvmArgs.Add('-XX:SharedArchiveFile=app.jsa')
}
$jvmArgs.Add('-Dspring.main.banner-mode=off')
$jvmArgs.Add('-Dserver.tomcat.threads.max=16')
$jvmArgs.Add("-Dserver.port=$Port")
$dataDir = Join-Path $repoRoot 'data'
$jvmArgs.Add("-Dstreamtv.media.library-dirs=$MediaDir")
$jvmArgs.Add("-Dstreamtv.ffmpeg.cache-dir=$CacheDir")
$jvmArgs.Add("-Dstreamtv.user-state.data-dir=$dataDir")
$jvmArgs.Add("-Dstreamtv.web.static-dir=$webDir")
$jvmArgs.Add("-Dlogging.file.name=$logFile")
if ($ffmpegBinDir) {
  $jvmArgs.Add("-Dstreamtv.ffmpeg.ffmpeg-path=$(Join-Path $ffmpegBinDir 'ffmpeg.exe')")
  $jvmArgs.Add("-Dstreamtv.ffmpeg.ffprobe-path=$(Join-Path $ffmpegBinDir 'ffprobe.exe')")
}
$jvmArgs.Add('-jar')
$jvmArgs.Add($jarFileName)

$quotedArgs = ($jvmArgs | ForEach-Object {
  if ($_ -match '\s') { "`"$_`"" } else { $_ }
}) -join ' '

$stopwatch = [System.Diagnostics.Stopwatch]::StartNew()
$proc = Start-Process `
  -FilePath $javawExe `
  -ArgumentList $quotedArgs `
  -WorkingDirectory $appDir `
  -WindowStyle Hidden `
  -PassThru

Set-Content -Path $pidFile -Value $proc.Id -Encoding ascii

$healthUrl = "http://127.0.0.1:$Port/actuator/health"
$ready = $false
for ($attempt = 0; $attempt -lt 80; $attempt++) {
  Start-Sleep -Milliseconds 250
  $proc.Refresh()
  if ($proc.HasExited) {
    Remove-Item -Path $pidFile -Force -ErrorAction SilentlyContinue
    throw "Processo encerrou inesperadamente (exit code $($proc.ExitCode)). Veja o log em $logFile."
  }
  try {
    $health = Invoke-RestMethod -Uri $healthUrl -TimeoutSec 2
    if ($health.status -eq 'UP') {
      $ready = $true
      break
    }
  } catch {
    # Still booting
  }
}
$stopwatch.Stop()

if (-not $ready) {
  throw "Servidor iniciou (PID $($proc.Id)), mas nao respondeu UP em $healthUrl. Veja $logFile."
}

$proc.Refresh()
$ramMb = [math]::Round($proc.WorkingSet64 / 1MB, 1)
$lanIp = Get-LanIpAddress

$runtimeInfo = @{
  pid       = $proc.Id
  port      = $Port
  mediaDir  = $MediaDir
  cacheDir  = $CacheDir
  webDir    = $webDir
  logFile   = $logFile
  cdsUsed   = (Test-Path $cdsArchive)
  startedAt = (Get-Date).ToString('o')
}
$runtimeInfo | ConvertTo-Json | Set-Content -Path $runtimeFile -Encoding utf8

Write-Host 'Stream TV iniciado em background!' -ForegroundColor Green
Write-Host "  - PID      : $($proc.Id)"
Write-Host "  - Startup  : $([math]::Round($stopwatch.Elapsed.TotalSeconds, 2))s (CDS: $(if (Test-Path $cdsArchive) { 'ativo' } else { 'inativo' }))"
Write-Host "  - RAM atual: $ramMb MB (heap max: ${MaxHeapMB} MB)"
Write-Host "  - Midia    : $MediaDir"
Write-Host "  - Local PC : http://localhost:$Port"
Write-Host "  - TV LG    : http://${lanIp}:$Port"
Write-Host "  - Log      : $logFile"
Write-Host "  - Painel   : .\scripts\windows\dashboard.ps1 (pode abrir e fechar sem parar o servidor)"

if ($NewDashboardWindow) {
  Start-Process -FilePath 'powershell.exe' -ArgumentList "-NoProfile -ExecutionPolicy Bypass -File `"$dashboardScript`" -Port $Port"
} elseif ($Dashboard) {
  & $dashboardScript -Port $Port
}
