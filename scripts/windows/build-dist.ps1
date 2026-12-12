param(
  [switch]$SkipFrontendInstall,
  [switch]$SkipCds
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'common.ps1')

$repoRoot = Get-RepoRoot
$frontendDir = Join-Path $repoRoot 'frontend'
$backendDir = Join-Path $repoRoot 'backend'
$distDir = Join-Path $repoRoot 'dist'
$webOutDir = Join-Path $distDir 'web'
$appOutDir = Join-Path $distDir 'app'
$pidFile = Join-Path $distDir 'run\stream-tv.pid'

$running = Get-RunningStreamTvProcess -PidFile $pidFile
if ($running) {
  throw "Stream TV esta rodando em background (PID $($running.Id)). Pare antes com .\scripts\windows\stop-background.ps1."
}

$javaHome = Resolve-JavaHome
$javaExe = Join-Path $javaHome 'bin\java.exe'
$env:JAVA_HOME = $javaHome
$env:Path = "$javaHome\bin;$env:Path"
$env:NG_CLI_ANALYTICS = 'false'

Write-Host '[1/4] Compilando frontend Angular (producao)...' -ForegroundColor Cyan
Push-Location $frontendDir
try {
  if (-not $SkipFrontendInstall -and -not (Test-Path (Join-Path $frontendDir 'node_modules'))) {
    npm ci
    if ($LASTEXITCODE -ne 0) { throw 'npm ci falhou no frontend.' }
  }
  npm run build
  if ($LASTEXITCODE -ne 0) { throw 'ng build falhou no frontend.' }
} finally {
  Pop-Location
}

$browserBuildDir = Join-Path $frontendDir 'dist\stream-tv-frontend\browser'
if (-not (Test-Path (Join-Path $browserBuildDir 'index.html'))) {
  throw "Build estatico do Angular nao encontrado em $browserBuildDir."
}

if (Test-Path $webOutDir) { Remove-Item -Path $webOutDir -Recurse -Force }
New-Item -ItemType Directory -Path $webOutDir -Force | Out-Null
Copy-Item -Path (Join-Path $browserBuildDir '*') -Destination $webOutDir -Recurse -Force

Write-Host '[2/4] Empacotando backend Spring Boot (Maven)...' -ForegroundColor Cyan
Push-Location $backendDir
try {
  .\mvnw.cmd --batch-mode -DskipTests package
  if ($LASTEXITCODE -ne 0) { throw 'Maven package falhou no backend.' }
} finally {
  Pop-Location
}

$builtJar = Get-ChildItem -Path (Join-Path $backendDir 'target') -Filter 'stream-tv-backend-*.jar' -File |
  Where-Object { $_.Name -notlike '*.original' } |
  Sort-Object LastWriteTime -Descending |
  Select-Object -First 1
if (-not $builtJar) {
  throw 'JAR do Spring Boot nao encontrado em backend\target.'
}

Write-Host '[3/4] Extraindo layout otimizado do Spring Boot (-Djarmode=tools)...' -ForegroundColor Cyan
if (Test-Path $appOutDir) { Remove-Item -Path $appOutDir -Recurse -Force }
& $javaExe -Djarmode=tools -jar $builtJar.FullName extract --destination $appOutDir --force
if ($LASTEXITCODE -ne 0) { throw 'Falha ao extrair JAR com -Djarmode=tools.' }

$extractedJar = Get-ExtractedAppJar -AppDir $appOutDir
$cdsArchive = Join-Path $appOutDir 'app.jsa'

if (-not $SkipCds) {
  Write-Host '[4/4] Gerando arquivo CDS (app.jsa) para startup rapido e menor RAM...' -ForegroundColor Cyan
  Push-Location $appOutDir
  try {
    & $javaExe `
      '-Xms32m' `
      '-Xmx128m' `
      '-XX:+UseSerialGC' `
      '-XX:TieredStopAtLevel=1' `
      '-XX:ReservedCodeCacheSize=32m' `
      '-Xss256k' `
      '-Xlog:cds=error' `
      '-XX:ArchiveClassesAtExit=app.jsa' `
      '-Dspring.context.exit=onRefresh' `
      '-Dspring.main.banner-mode=off' `
      '-jar' (Split-Path -Leaf $extractedJar)
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path $cdsArchive)) {
      Write-Warning 'Nao foi possivel gerar app.jsa (CDS); o servidor funcionara normalmente sem CDS.'
    }
  } finally {
    Pop-Location
  }
} else {
  Write-Host '[4/4] Geracao de CDS pulada (-SkipCds).' -ForegroundColor Yellow
}

$webSizeKb = [math]::Round(((Get-ChildItem $webOutDir -Recurse -File | Measure-Object -Property Length -Sum).Sum / 1KB), 1)
$cdsInfo = if (Test-Path $cdsArchive) {
  "$([math]::Round((Get-Item $cdsArchive).Length / 1MB, 1)) MB"
} else {
  'desativado'
}

Write-Host ''
Write-Host 'Distribuicao gerada com sucesso em dist\' -ForegroundColor Green
Write-Host "  - Frontend estatico: $webOutDir ($webSizeKb KB)"
Write-Host "  - Backend extraido : $appOutDir"
Write-Host "  - Cache CDS        : $cdsInfo"
Write-Host ''
Write-Host 'Proximos comandos:' -ForegroundColor Cyan
Write-Host '  .\scripts\windows\start-background.ps1 -MediaDir "C:\caminho\dos\filmes"'
Write-Host '  .\scripts\windows\start-background.ps1 -MediaDir "C:\caminho\dos\filmes" -Dashboard'
Write-Host '  .\scripts\windows\dashboard.ps1'
