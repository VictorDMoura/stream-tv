Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Get-RepoRoot {
  return (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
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
    throw "JAR extraido nao encontrado em $AppDir. Execute .\scripts\windows\build-dist.ps1 primeiro."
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

function Get-ChildFfmpegProcesses([int]$ParentPid) {
  $result = @()
  try {
    $children = Get-CimInstance Win32_Process -Filter "ParentProcessId = $ParentPid" -ErrorAction SilentlyContinue
    foreach ($child in $children) {
      if ($child.Name -match '^ff(mpeg|probe)(\.exe)?$') {
        $proc = Get-Process -Id $child.ProcessId -ErrorAction SilentlyContinue
        if ($proc) {
          $result += $proc
        }
      }
    }
  } catch {
    # Best-effort inspection
  }
  return $result
}

function Get-OsNetworkCounters {
  $tcpSent = $null
  $tcpRetrans = $null
  $nicTxBytes = $null
  $nicRxBytes = $null
  $nicErrors = 0L

  try {
    $tcp = Get-CimInstance Win32_PerfRawData_Tcpip_TCPv4 -ErrorAction Stop | Select-Object -First 1
    if ($tcp) {
      $tcpSent = [int64]$tcp.SegmentsSentPersec
      $tcpRetrans = [int64]$tcp.SegmentsRetransmittedPersec
    }
  } catch {
    # Counter unavailable on this host
  }

  try {
    $adapters = Get-NetAdapter -ErrorAction Stop | Where-Object {
      $_.Status -eq 'Up' -and $_.Name -notmatch 'vEthernet|WSL|Loopback|Docker|Bluetooth'
    }
    if ($adapters) {
      $tx = 0L
      $rx = 0L
      $errs = 0L
      foreach ($ad in $adapters) {
        $stats = Get-NetAdapterStatistics -Name $ad.Name -ErrorAction SilentlyContinue
        if ($stats) {
          $tx += [int64]$stats.SentBytes
          $rx += [int64]$stats.ReceivedBytes
          if ($stats.PSObject.Properties['OutboundPacketErrors']) { $errs += [int64]$stats.OutboundPacketErrors }
          if ($stats.PSObject.Properties['InboundPacketErrors']) { $errs += [int64]$stats.InboundPacketErrors }
          if ($stats.PSObject.Properties['OutboundDiscardedPackets']) { $errs += [int64]$stats.OutboundDiscardedPackets }
          if ($stats.PSObject.Properties['ReceivedDiscardedPackets']) { $errs += [int64]$stats.ReceivedDiscardedPackets }
        }
      }
      $nicTxBytes = $tx
      $nicRxBytes = $rx
      $nicErrors = $errs
    }
  } catch {
    # Adapter stats unavailable
  }

  return [pscustomobject]@{
    Timestamp  = [DateTime]::UtcNow
    TcpSent    = $tcpSent
    TcpRetrans = $tcpRetrans
    NicTxBytes = $nicTxBytes
    NicRxBytes = $nicRxBytes
    NicErrors  = $nicErrors
  }
}

function Format-ByteSize([double]$Bytes) {
  if ($Bytes -lt 0) { return '0 B' }
  if ($Bytes -ge 1GB) { return '{0:N2} GB' -f ($Bytes / 1GB) }
  if ($Bytes -ge 1MB) { return '{0:N1} MB' -f ($Bytes / 1MB) }
  if ($Bytes -ge 1KB) { return '{0:N1} KB' -f ($Bytes / 1KB) }
  return '{0:N0} B' -f $Bytes
}

function Format-Throughput([double]$BytesPerSec) {
  if ($BytesPerSec -le 0) { return '0 KB/s' }
  $mbps = ($BytesPerSec * 8.0) / 1000000.0
  if ($BytesPerSec -ge 1MB) {
    return '{0:N2} MB/s ({1:N1} Mbps)' -f ($BytesPerSec / 1MB), $mbps
  }
  return '{0:N1} KB/s ({1:N2} Mbps)' -f ($BytesPerSec / 1KB), $mbps
}

function Format-PercentBar([double]$Percent, [int]$Width = 16) {
  if ($Percent -lt 0) { $Percent = 0 }
  if ($Percent -gt 100) { $Percent = 100 }
  $filled = [int][math]::Round(($Percent / 100.0) * $Width)
  if ($filled -gt $Width) { $filled = $Width }
  $empty = $Width - $filled
  return ('[' + ('#' * $filled) + ('-' * $empty) + ']')
}

function Format-UptimeSeconds([int64]$TotalSeconds) {
  if ($TotalSeconds -lt 0) { $TotalSeconds = 0 }
  $ts = [TimeSpan]::FromSeconds($TotalSeconds)
  if ($ts.Days -gt 0) {
    return '{0}d {1:D2}:{2:D2}:{3:D2}' -f $ts.Days, $ts.Hours, $ts.Minutes, $ts.Seconds
  }
  return '{0:D2}:{1:D2}:{2:D2}' -f $ts.Hours, $ts.Minutes, $ts.Seconds
}

function Limit-Text([string]$Text, [int]$MaxLen) {
  if ([string]::IsNullOrEmpty($Text)) { return '' }
  if ($MaxLen -le 3) { return $Text.Substring(0, [math]::Min($Text.Length, $MaxLen)) }
  if ($Text.Length -le $MaxLen) { return $Text }
  return $Text.Substring(0, $MaxLen - 3) + '...'
}
