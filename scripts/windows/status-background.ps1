Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'common.ps1')

$repoRoot = Get-RepoRoot
$runDir = Join-Path $repoRoot 'dist\run'
$pidFile = Join-Path $runDir 'stream-tv.pid'
$runtimeFile = Join-Path $runDir 'runtime.json'

$proc = Get-RunningStreamTvProcess -PidFile $pidFile
if (-not $proc) {
  Write-Host 'Stream TV: STOPPED' -ForegroundColor Yellow
  exit 0
}

$port = 8080
$mediaDir = '(desconhecido)'
$logFile = Join-Path $runDir 'stream-tv.log'
if (Test-Path $runtimeFile) {
  $meta = Get-Content -Path $runtimeFile -Raw | ConvertFrom-Json
  if ($meta.port) { $port = $meta.port }
  if ($meta.mediaDir) { $mediaDir = $meta.mediaDir }
  if ($meta.logFile) { $logFile = $meta.logFile }
}

$healthStatus = 'UNREACHABLE'
try {
  $health = Invoke-RestMethod -Uri "http://127.0.0.1:$port/actuator/health" -TimeoutSec 2
  $healthStatus = $health.status
} catch {
  $healthStatus = 'UNREACHABLE'
}

$ramMb = [math]::Round($proc.WorkingSet64 / 1MB, 1)
$uptime = (Get-Date) - $proc.StartTime
$uptimeText = if ($uptime.Days -gt 0) {
  "$($uptime.Days)d $($uptime.ToString('hh\:mm\:ss'))"
} else {
  $uptime.ToString('hh\:mm\:ss')
}
$lanIp = Get-LanIpAddress

Write-Host 'Stream TV: RUNNING' -ForegroundColor Green
Write-Host "  - PID      : $($proc.Id) ($($proc.ProcessName))"
Write-Host "  - Health   : $healthStatus"
Write-Host "  - RAM      : $ramMb MB"
Write-Host "  - Uptime   : $uptimeText"
Write-Host "  - Midia    : $mediaDir"
Write-Host "  - Local PC : http://localhost:$port"
Write-Host "  - TV LG    : http://${lanIp}:$port"
Write-Host "  - Log      : $logFile"
