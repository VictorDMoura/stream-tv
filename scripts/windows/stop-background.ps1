Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'common.ps1')

$repoRoot = Get-RepoRoot
$pidFile = Join-Path $repoRoot 'dist\run\stream-tv.pid'

$proc = Get-RunningStreamTvProcess -PidFile $pidFile
if (-not $proc) {
  if (Test-Path $pidFile) {
    Remove-Item -Path $pidFile -Force -ErrorAction SilentlyContinue
  }
  Write-Host 'Stream TV nao esta rodando.' -ForegroundColor Yellow
  exit 0
}

Write-Host "Encerrando Stream TV (PID $($proc.Id))..." -ForegroundColor Cyan
try {
  $children = Get-CimInstance Win32_Process -Filter "ParentProcessId = $($proc.Id)" -ErrorAction SilentlyContinue
  foreach ($child in $children) {
    Stop-Process -Id $child.ProcessId -Force -ErrorAction SilentlyContinue
  }
} catch {
  # Best-effort cleanup of child ffmpeg processes
}
Stop-Process -Id $proc.Id -Force

for ($i = 0; $i -lt 20; $i++) {
  Start-Sleep -Milliseconds 200
  if (-not (Get-Process -Id $proc.Id -ErrorAction SilentlyContinue)) {
    break
  }
}

Remove-Item -Path $pidFile -Force -ErrorAction SilentlyContinue
Write-Host 'Stream TV encerrado com sucesso.' -ForegroundColor Green
