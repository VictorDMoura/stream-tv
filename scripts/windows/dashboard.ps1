param(
  [int]$RefreshSeconds = 2,
  [int]$Port = 0,
  [int]$LogLines = 8,
  [switch]$Once
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

. (Join-Path $PSScriptRoot 'common.ps1')

if ($RefreshSeconds -lt 1) { $RefreshSeconds = 1 }
if ($LogLines -lt 3) { $LogLines = 3 }

$repoRoot = Get-RepoRoot
$runDir = Join-Path $repoRoot 'dist\run'
$pidFile = Join-Path $runDir 'stream-tv.pid'
$runtimeFile = Join-Path $runDir 'runtime.json'
$defaultLogFile = Join-Path $runDir 'stream-tv.log'

$interactive = (-not $Once) -and (-not [Console]::IsOutputRedirected) -and (-not [Console]::IsInputRedirected)
$paused = $false
$logLineOptions = @(6, 10, 16)
$logOptionIdx = 0
for ($idx = 0; $idx -lt $logLineOptions.Count; $idx++) {
  if ($logLineOptions[$idx] -ge $LogLines) {
    $logOptionIdx = $idx
    break
  }
}

$prevNet = $null
$prevFfmpegCpuMap = @{}
$prevFfmpegTime = $null
$prevWidth = 0
$prevRenderedLines = 0
$firstFrame = $true

function Get-ConsoleWidth {
  try {
    if ($interactive -and $Host.UI.RawUI.WindowSize.Width -gt 40) {
      return [int]$Host.UI.RawUI.WindowSize.Width
    }
  } catch {
    # Non-interactive host
  }
  return 108
}

function Write-FrameLines([System.Collections.Generic.List[object]]$Lines, [int]$Width) {
  $safeWidth = [math]::Max(60, $Width - 1)
  if ($interactive) {
    if ($firstFrame -or $Width -ne $prevWidth) {
      Clear-Host
      $script:firstFrame = $false
      $script:prevWidth = $Width
    }
    try {
      [Console]::SetCursorPosition(0, 0)
    } catch {
      Clear-Host
    }
  }

  foreach ($item in $Lines) {
    $text = Limit-Text -Text $item.Text -MaxLen $safeWidth
    if ($interactive) {
      $text = $text.PadRight($safeWidth)
    }
    Write-Host $text -ForegroundColor $item.Color
  }

  if ($interactive -and $prevRenderedLines -gt $Lines.Count) {
    $blank = ' ' * $safeWidth
    for ($extra = $Lines.Count; $extra -lt $prevRenderedLines; $extra++) {
      Write-Host $blank
    }
  }
  $script:prevRenderedLines = $Lines.Count
}

function Add-Line([System.Collections.Generic.List[object]]$List, [string]$Text, [string]$Color = 'Gray') {
  $List.Add([pscustomobject]@{ Text = $Text; Color = $Color }) | Out-Null
}

function Resolve-TargetPort([int]$RequestedPort, [string]$RuntimeJsonPath) {
  if ($RequestedPort -gt 0) {
    return $RequestedPort
  }
  if (Test-Path $RuntimeJsonPath) {
    try {
      $meta = Get-Content -Path $RuntimeJsonPath -Raw | ConvertFrom-Json
      if ($meta.port) { return [int]$meta.port }
    } catch {
      # Fallback below
    }
  }
  return 8080
}

function Render-Snapshot {
  $width = Get-ConsoleWidth
  $rule = '=' * [math]::Max(60, [math]::Min($width - 1, 118))
  $subRule = '-' * [math]::Max(60, [math]::Min($width - 1, 118))
  $lines = New-Object System.Collections.Generic.List[object]

  $targetPort = Resolve-TargetPort -RequestedPort $Port -RuntimeJsonPath $runtimeFile
  $logFile = $defaultLogFile
  $mediaDir = '(nao configurado)'
  $cdsText = 'n/d'

  if (Test-Path $runtimeFile) {
    try {
      $meta = Get-Content -Path $runtimeFile -Raw | ConvertFrom-Json
      if ($meta.logFile) { $logFile = [string]$meta.logFile }
      if ($meta.mediaDir) { $mediaDir = [string]$meta.mediaDir }
      if ($null -ne $meta.cdsUsed) { $cdsText = if ($meta.cdsUsed) { 'ativo' } else { 'inativo' } }
    } catch {
      # Ignore malformed metadata
    }
  }

  $proc = Get-RunningStreamTvProcess -PidFile $pidFile
  $lanIp = Get-LanIpAddress
  $dashboardData = $null
  try {
    $dashboardData = Invoke-RestMethod -Uri "http://127.0.0.1:$targetPort/api/monitoring/dashboard" -TimeoutSec 2
  } catch {
    $dashboardData = $null
  }

  $isOnline = ($null -ne $dashboardData)
  $statusBadge = if ($isOnline) { 'ONLINE' } elseif ($proc) { 'INICIANDO / SEM API' } else { 'OFFLINE' }
  $statusColor = if ($isOnline) { 'Green' } elseif ($proc) { 'Yellow' } else { 'Red' }
  $pauseTag = if ($paused) { ' [PAUSADO]' } else { '' }
  $clockNow = (Get-Date).ToString('HH:mm:ss')

  Add-Line $lines $rule 'DarkCyan'
  Add-Line $lines ("  STREAM TV - PAINEL DE CONSUMO EM TEMPO REAL  |  {0}  |  {1}{2}" -f $statusBadge, $clockNow, $pauseTag) $statusColor
  Add-Line $lines $rule 'DarkCyan'

  if (-not $isOnline) {
    Add-Line $lines ''
    Add-Line $lines ("  Servidor nao respondeu em http://127.0.0.1:{0}/api/monitoring/dashboard" -f $targetPort) 'Yellow'
    Add-Line $lines '  Para iniciar o servidor em background:' 'White'
    Add-Line $lines '    .\scripts\windows\start-background.ps1 -MediaDir "C:\caminho\dos\filmes"' 'Cyan'
    Add-Line $lines ''
  } else {
    $srv = $dashboardData.server
    $net = $dashboardData.network
    $uptimeText = Format-UptimeSeconds -TotalSeconds ([int64]$srv.uptimeSeconds)
    $osRamMb = if ($proc) { [math]::Round($proc.WorkingSet64 / 1MB, 1) } else { 0.0 }

    Add-Line $lines ("  PID: {0}  |  Uptime: {1}  |  CDS: {2}  |  TV: http://{3}:{4}  |  PC: http://localhost:{4}" -f $srv.pid, $uptimeText, $cdsText, $lanIp, $targetPort) 'White'
    Add-Line $lines ("  Biblioteca: {0}" -f $mediaDir) 'DarkGray'

    # --- SECTION 1: CPU, RAM & FFMPEG ---
    Add-Line $lines $subRule 'DarkGray'
    Add-Line $lines '  [1] PROCESSAMENTO, MEMORIA & TRANSCODING' 'Cyan'

    $procCpu = [double]$srv.processCpuPercent
    $sysCpu = [double]$srv.systemCpuPercent
    $procCpuText = if ($procCpu -ge 0) { ('{0,5:N1}%' -f $procCpu) } else { '  n/d' }
    $sysCpuText = if ($sysCpu -ge 0) { ('{0,5:N1}%' -f $sysCpu) } else { '  n/d' }
    $procCpuBar = Format-PercentBar -Percent ([math]::Max(0, $procCpu)) -Width 16
    $sysCpuBar = Format-PercentBar -Percent ([math]::Max(0, $sysCpu)) -Width 16
    $cpuColor = if ($procCpu -ge 75 -or $sysCpu -ge 85) { 'Red' } elseif ($procCpu -ge 45 -or $sysCpu -ge 65) { 'Yellow' } else { 'Green' }

    Add-Line $lines ("  CPU JVM     : {0} {1}   |  CPU Sistema : {2} {3} ({4} cores)" -f $procCpuBar, $procCpuText, $sysCpuBar, $sysCpuText, $srv.availableProcessors) $cpuColor

    $heapUsedMb = [double]$srv.heapUsedBytes / 1MB
    $heapMaxMb = [math]::Max(1.0, ([double]$srv.heapMaxBytes / 1MB))
    $heapPct = ($heapUsedMb / $heapMaxMb) * 100.0
    $heapBar = Format-PercentBar -Percent $heapPct -Width 16
    $nonHeapMb = [double]$srv.nonHeapUsedBytes / 1MB
    $ramLine = "  RAM JVM (OS): {0,6:N1} MB RSS      |  Heap JVM    : {1} {2:N1}/{3:N0} MB ({4:N0}%)" -f $osRamMb, $heapBar, $heapUsedMb, $heapMaxMb, $heapPct
    Add-Line $lines $ramLine $(if ($heapPct -ge 85) { 'Red' } elseif ($heapPct -ge 70) { 'Yellow' } else { 'White' })

    $sysTotalBytes = [double]$srv.systemTotalMemoryBytes
    $sysFreeBytes = [double]$srv.systemFreeMemoryBytes
    if ($sysTotalBytes -gt 0) {
      $sysUsedBytes = $sysTotalBytes - $sysFreeBytes
      $sysMemPct = ($sysUsedBytes / $sysTotalBytes) * 100.0
      $sysMemBar = Format-PercentBar -Percent $sysMemPct -Width 16
      Add-Line $lines ("  RAM Host OS : {0} {1:N1}/{2:N1} GB ({3:N0}%)  |  Threads: {4}  |  Non-Heap: {5:N1} MB" -f $sysMemBar, ($sysUsedBytes / 1GB), ($sysTotalBytes / 1GB), $sysMemPct, $srv.activeThreads, $nonHeapMb) 'Gray'
    } else {
      Add-Line $lines ("  Threads JVM : {0}  |  Non-Heap: {1:N1} MB" -f $srv.activeThreads, $nonHeapMb) 'Gray'
    }

    # FFmpeg child processes telemetry
    $ffmpegProcs = @()
    if ($proc) {
      $ffmpegProcs = @(Get-ChildFfmpegProcesses -ParentPid $proc.Id | Where-Object { $null -ne $_ })
    }
    $nowUtc = [DateTime]::UtcNow
    $ffmpegRamMb = 0.0
    $ffmpegCpuPct = 0.0
    $newCpuMap = @{}
    $elapsedCpuSec = if ($script:prevFfmpegTime) { [math]::Max(0.1, ($nowUtc - $script:prevFfmpegTime).TotalSeconds) } else { 0.0 }
    $logicalCores = [math]::Max(1, [int]$srv.availableProcessors)

    foreach ($fp in $ffmpegProcs) {
      $ffmpegRamMb += ($fp.WorkingSet64 / 1MB)
      $totalCpuSec = $fp.TotalProcessorTime.TotalSeconds
      $newCpuMap[$fp.Id] = $totalCpuSec
      if ($elapsedCpuSec -gt 0 -and $script:prevFfmpegCpuMap.ContainsKey($fp.Id)) {
        $deltaCpu = [math]::Max(0.0, $totalCpuSec - $script:prevFfmpegCpuMap[$fp.Id])
        $ffmpegCpuPct += (($deltaCpu / ($elapsedCpuSec * $logicalCores)) * 100.0)
      }
    }
    $script:prevFfmpegCpuMap = $newCpuMap
    $script:prevFfmpegTime = $nowUtc

    $runningTranscodes = @($dashboardData.activeTranscodes | Where-Object { $null -ne $_ -and $_.running -eq $true })
    if ($ffmpegProcs.Count -gt 0 -or $runningTranscodes.Count -gt 0) {
      $ffPids = if ($ffmpegProcs.Count -gt 0) { ($ffmpegProcs | ForEach-Object { $_.Id }) -join ',' } else { ($runningTranscodes | ForEach-Object { $_.pid }) -join ',' }
      Add-Line $lines ("  FFmpeg Ativo: {0} processo(s) (PID: {1})  |  CPU: {2:N1}%  |  RAM: {3:N1} MB" -f [math]::Max($ffmpegProcs.Count, $runningTranscodes.Count), $ffPids, $ffmpegCpuPct, $ffmpegRamMb) 'Yellow'
      foreach ($tr in $runningTranscodes) {
        Add-Line $lines ("    -> Transcoding: {0} [Audio #{1}] (PID {2})" -f (Limit-Text $tr.mediaTitle 58), $tr.audioIndex, $tr.pid) 'DarkYellow'
      }
    } else {
      Add-Line $lines '  FFmpeg Ativo: 0 processos (ocioso — zero consumo de CPU de transcoding)' 'DarkGray'
    }

    # --- SECTION 2: NETWORK, STREAMING & PACKET LOSS ---
    Add-Line $lines $subRule 'DarkGray'
    Add-Line $lines '  [2] REDE, STREAMING & PERDA DE PACOTES' 'Cyan'

    $curNet = Get-OsNetworkCounters
    $retransText = 'coletando...'
    $retransColor = 'Gray'
    $nicRateText = 'coletando...'
    $nicDropDelta = 0L

    if ($null -ne $script:prevNet) {
      $dt = [math]::Max(0.2, ($curNet.Timestamp - $script:prevNet.Timestamp).TotalSeconds)

      if ($null -ne $curNet.NicTxBytes -and $null -ne $script:prevNet.NicTxBytes) {
        $txMbps = ([math]::Max(0L, $curNet.NicTxBytes - $script:prevNet.NicTxBytes) * 8.0) / ($dt * 1000000.0)
        $rxMbps = ([math]::Max(0L, $curNet.NicRxBytes - $script:prevNet.NicRxBytes) * 8.0) / ($dt * 1000000.0)
        $nicRateText = ('TX {0:N2} Mbps | RX {1:N2} Mbps' -f $txMbps, $rxMbps)
        $nicDropDelta = [math]::Max(0L, $curNet.NicErrors - $script:prevNet.NicErrors)
      } else {
        $nicRateText = 'n/d'
      }

      if ($null -ne $curNet.TcpRetrans -and $null -ne $script:prevNet.TcpRetrans) {
        $deltaRetrans = [math]::Max(0L, $curNet.TcpRetrans - $script:prevNet.TcpRetrans)
        $deltaSent = [math]::Max(0L, $curNet.TcpSent - $script:prevNet.TcpSent)
        $lossPct = if ($deltaSent -gt 0) { ($deltaRetrans / [double]$deltaSent) * 100.0 } else { 0.0 }
        $hasMeaningfulSample = ($deltaSent -ge 200)
        $healthTag = if ($deltaRetrans -ge 20 -or ($hasMeaningfulSample -and $lossPct -ge 2.0)) {
          'PERDA ALTA'
        } elseif ($deltaRetrans -ge 8 -or ($hasMeaningfulSample -and $lossPct -ge 0.5)) {
          'ATENCAO'
        } else {
          'ESTAVEL'
        }
        $retransColor = if ($healthTag -eq 'PERDA ALTA') { 'Red' } elseif ($healthTag -eq 'ATENCAO') { 'Yellow' } else { 'Green' }
        if (-not $hasMeaningfulSample -and $deltaRetrans -gt 0 -and $healthTag -eq 'ESTAVEL') {
          $retransText = ('+{0} segs (baixo traf.) [{1}]' -f $deltaRetrans, $healthTag)
        } else {
          $retransText = ('+{0} segs ({1:N2}%) [{2}]' -f $deltaRetrans, $lossPct, $healthTag)
        }
      } else {
        $retransText = 'n/d (contador TCP indisponivel)'
      }
    }
    $script:prevNet = $curNet

    $streamRate = Format-Throughput -BytesPerSec ([double]$net.currentThroughputBytesPerSec)
    $totalSentStr = Format-ByteSize -Bytes ([double]$net.totalBytesSent)
    Add-Line $lines ("  Stream HTTP : {0}  |  Total enviado: {1}  |  Latencia seg: {2:N1} ms" -f $streamRate, $totalSentStr, [double]$net.avgSegmentLatencyMs) 'White'
    Add-Line $lines ("  LAN Host OS : {0}  |  Reqs: {1} (Stream:{2} HLS:{3} Pl:{4} Sub:{5})" -f $nicRateText, $net.totalRequests, $net.streamRequests, $net.hlsSegmentRequests, $net.hlsPlaylistRequests, $net.subtitleRequests) 'Gray'

    $errColor = if ($net.http5xxCount -gt 0 -or $net.clientDisconnects -gt 5 -or $nicDropDelta -gt 0) { 'Yellow' } else { $retransColor }
    Add-Line $lines ("  Perda/Saude : TCP Retr: {0} | NIC Drop: +{1} | Quedas: {2} | 4xx/5xx: {3}/{4}" -f $retransText, $nicDropDelta, $net.clientDisconnects, $net.http4xxCount, $net.http5xxCount) $errColor

    # --- SECTION 3: ACTIVE VIEWERS / MOVIES ---
    Add-Line $lines $subRule 'DarkGray'
    $clients = @($dashboardData.activeClients | Where-Object { $null -ne $_ })
    Add-Line $lines ("  [3] QUEM ESTA ASSISTINDO AGORA ({0} ativo(s))" -f $clients.Count) 'Cyan'

    if ($clients.Count -eq 0) {
      Add-Line $lines ("  (Nenhum cliente ativo nos ultimos 45s — abra http://{0}:{1} na TV LG ou navegador)" -f $lanIp, $targetPort) 'DarkGray'
    } else {
      Add-Line $lines ('  {0,-15} {1,-16} {2,-32} {3,-9} {4,11} {5,9} {6,5}' -f 'IP', 'DISPOSITIVO', 'FILME / MIDIA', 'MODO', 'TAXA', 'TOTAL', 'QUED') 'DarkCyan'
      foreach ($cl in $clients) {
        $movieName = if ($cl.mediaTitle) { [string]$cl.mediaTitle } else { '(navegando catalogo)' }
        $modeLabel = if ($cl.mode -eq 'HLS' -and $null -ne $cl.audioIndex) { "HLS A#$($cl.audioIndex)" } else { [string]$cl.mode }
        $rateShort = if ([double]$cl.throughputBytesPerSec -ge 1MB) {
          '{0:N2} MB/s' -f ([double]$cl.throughputBytesPerSec / 1MB)
        } elseif ([double]$cl.throughputBytesPerSec -gt 0) {
          '{0:N0} KB/s' -f ([double]$cl.throughputBytesPerSec / 1KB)
        } else {
          '0 KB/s'
        }
        $totShort = Format-ByteSize -Bytes ([double]$cl.bytesTransferred)
        $row = '  {0,-15} {1,-16} {2,-32} {3,-9} {4,11} {5,9} {6,5}' -f `
          (Limit-Text ([string]$cl.clientIp) 15), `
          (Limit-Text ([string]$cl.deviceLabel) 16), `
          (Limit-Text $movieName 32), `
          (Limit-Text $modeLabel 9), `
          $rateShort, `
          $totShort, `
          $cl.disconnectCount
        $rowColor = if ($cl.disconnectCount -gt 0) { 'Yellow' } elseif ($cl.mode -in @('HLS', 'DIRECT')) { 'Green' } else { 'White' }
        Add-Line $lines $row $rowColor
      }
    }

    # Recent playback events (top 3)
    $events = @($dashboardData.recentEvents | Where-Object { $null -ne $_ } | Select-Object -First 3)
    if ($events.Count -gt 0) {
      Add-Line $lines $subRule 'DarkGray'
      Add-Line $lines '  [4] EVENTOS RECENTES DE STREAMING' 'Cyan'
      foreach ($ev in $events) {
        $evTime = try { ([DateTime]::Parse([string]$ev.timestamp)).ToLocalTime().ToString('HH:mm:ss') } catch { '--:--:--' }
        $evColor = switch ($ev.level) {
          'ERROR' { 'Red' }
          'WARN' { 'Yellow' }
          default { 'White' }
        }
        Add-Line $lines ("  [{0}] [{1,-5}] {2,-15} {3}" -f $evTime, $ev.level, $ev.clientIp, $ev.message) $evColor
      }
    }
  }

  # --- SECTION 5: LIVE LOGS TAIL ---
  Add-Line $lines $subRule 'DarkGray'
  $currentLogLines = if ($Once) { $LogLines } else { $logLineOptions[$logOptionIdx] }
  Add-Line $lines ("  [5] LOGS EM TEMPO REAL ({0} — ultimas {1} linhas)" -f (Split-Path -Leaf $logFile), $currentLogLines) 'Cyan'

  if (Test-Path $logFile) {
    $tail = @(Get-Content -Path $logFile -Tail $currentLogLines -ErrorAction SilentlyContinue | Where-Object { $null -ne $_ })
    if ($tail.Count -eq 0) {
      Add-Line $lines '  (Arquivo de log ainda vazio)' 'DarkGray'
    } else {
      foreach ($logLine in $tail) {
        $lColor = if ($logLine -match '\bERROR\b') { 'Red' } elseif ($logLine -match '\bWARN\b') { 'Yellow' } else { 'DarkGray' }
        Add-Line $lines ("  $logLine") $lColor
      }
    }
  } else {
    Add-Line $lines ("  (Arquivo de log nao encontrado: {0})" -f $logFile) 'DarkGray'
  }

  Add-Line $lines $rule 'DarkCyan'
  Add-Line $lines '  [Q] Sair do painel (SERVIDOR CONTINUA RODANDO)  |  [R] Atualizar  |  [P] Pausar  |  [L] Linhas log' 'Cyan'

  Write-FrameLines -Lines $lines -Width $width
}

try {
  if ($Once) {
    $script:prevNet = Get-OsNetworkCounters
    Start-Sleep -Milliseconds 400
    Render-Snapshot
    exit 0
  }

  if ($interactive) {
    try { [Console]::CursorVisible = $false } catch { }
  }

  while ($true) {
    if (-not $paused) {
      Render-Snapshot
    }

    $waitEnd = [DateTime]::UtcNow.AddSeconds($RefreshSeconds)
    while ([DateTime]::UtcNow -lt $waitEnd) {
      if ($interactive -and [Console]::KeyAvailable) {
        $key = [Console]::ReadKey($true)
        switch ($key.Key) {
          'Q' {
            return
          }
          'Escape' {
            return
          }
          'R' {
            $paused = $false
            break
          }
          'P' {
            $paused = -not $paused
            Render-Snapshot
          }
          'L' {
            $logOptionIdx = ($logOptionIdx + 1) % $logLineOptions.Count
            Render-Snapshot
          }
        }
      }
      Start-Sleep -Milliseconds 150
    }
  }
} finally {
  if ($interactive) {
    try { [Console]::CursorVisible = $true } catch { }
    Write-Host ''
    Write-Host 'Painel fechado. O servidor Stream TV continua rodando em background.' -ForegroundColor Green
    Write-Host 'Para encerrar o servidor de fato, execute: .\scripts\windows\stop-background.ps1' -ForegroundColor DarkGray
  }
}
