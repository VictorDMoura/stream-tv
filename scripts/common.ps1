Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Get-RepoRoot {
  return (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
}

function Resolve-JavaHome {
  if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin\java.exe'))) {
    return $env:JAVA_HOME
  }

  $javaCmd = Get-Command java.exe -ErrorAction SilentlyContinue
  if ($javaCmd) {
    $binDir = Split-Path -Parent $javaCmd.Source
    return (Split-Path -Parent $binDir)
  }

  $searchRoots = @(
    'C:\Program Files\Eclipse Adoptium',
    'C:\Program Files\Java',
    'C:\Program Files\Microsoft',
    'C:\Program Files\Temurin',
    'C:\Program Files\Amazon Corretto'
  )

  foreach ($root in $searchRoots) {
    if (Test-Path $root) {
      $candidate = Get-ChildItem -Path $root -Directory -Filter 'jdk-21*' -ErrorAction SilentlyContinue |
        Sort-Object Name -Descending |
        Select-Object -First 1
      if ($candidate -and (Test-Path (Join-Path $candidate.FullName 'bin\java.exe'))) {
        return $candidate.FullName
      }
    }
  }

  throw 'JDK 21 nao encontrado. Instale com: winget install --id EclipseAdoptium.Temurin.21.JDK --exact'
}

function Resolve-FfmpegBinDir {
  $ffmpegCmd = Get-Command ffmpeg.exe -ErrorAction SilentlyContinue
  if ($ffmpegCmd) {
    return (Split-Path -Parent $ffmpegCmd.Source)
  }

  $wingetRoot = Join-Path $env:LOCALAPPDATA 'Microsoft\WinGet\Packages'
  if (Test-Path $wingetRoot) {
    $found = Get-ChildItem -Path $wingetRoot -Filter 'ffmpeg.exe' -Recurse -ErrorAction SilentlyContinue |
      Select-Object -First 1
    if ($found) {
      return $found.DirectoryName
    }
  }

  return $null
}

function Get-ExtractedAppJar([string]$AppDir) {
  $jar = Get-ChildItem -Path $AppDir -Filter '*.jar' -File -ErrorAction SilentlyContinue |
    Select-Object -First 1
  if (-not $jar) {
    throw "JAR extraido nao encontrado em $AppDir. Execute .\scripts\build-dist.ps1 primeiro."
  }
  return $jar.FullName
}

function Get-LanIpAddress {
  try {
    $ips = Get-NetIPAddress -AddressFamily IPv4 -ErrorAction Stop |
      Where-Object {
        $_.IPAddress -notlike '127.*' -and
        $_.IPAddress -notlike '169.254.*' -and
        $_.InterfaceAlias -notmatch 'vEthernet|WSL|Loopback|Docker'
      } |
      Sort-Object InterfaceMetric
    if ($ips) {
      return ($ips | Select-Object -First 1).IPAddress
    }
  } catch {
    # Fallback below
  }
  return '127.0.0.1'
}

function Get-RunningStreamTvProcess([string]$PidFile) {
  if (-not (Test-Path $PidFile)) {
    return $null
  }
  $rawPid = (Get-Content -Path $PidFile -ErrorAction SilentlyContinue | Select-Object -First 1)
  if (-not $rawPid) {
    return $null
  }
  $pidNumber = 0
  if (-not [int]::TryParse($rawPid.Trim(), [ref]$pidNumber)) {
    return $null
  }
  $proc = Get-Process -Id $pidNumber -ErrorAction SilentlyContinue
  if ($proc -and $proc.ProcessName -match '^javaw?$') {
    return $proc
  }
  return $null
}
