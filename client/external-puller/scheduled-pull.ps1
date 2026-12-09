param([Parameter(Mandatory=$true)][string]$ProjectRoot, [string]$Java = 'java.exe')
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath $ProjectRoot).Path
$tools = Join-Path $root 'client\external-puller'
$statusFile = Join-Path $tools 'scheduled-pull-status.json'
$logFile = Join-Path $tools 'scheduled-pull.log'
$marker = Join-Path $tools 'NEED_RELOGIN.txt'
$enabledFile = Join-Path $tools 'enabled-metrics.txt'
$utf8 = New-Object Text.UTF8Encoding($false)
$lock = $null
try { $lock = [IO.File]::Open((Join-Path $tools 'scheduled-pull.lock'),'OpenOrCreate','ReadWrite','None') }
catch { Write-Output 'SKIPPED: a scheduled pull is already running.'; exit 1 }
$attempt = (Get-Date).ToString('o')
$lastSuccess = $null
function Save-Status($state,$code,$accepted,$duplicated,$rejected) {
    $entry = [ordered]@{ status=$state; attempted_at=$attempt; finished_at=(Get-Date).ToString('o'); last_success=$lastSuccess; exit_code=$code; accepted=$accepted; duplicated=$duplicated; rejected=$rejected }
    $temporary = $statusFile+'.tmp'
    [IO.File]::WriteAllText($temporary,($entry | ConvertTo-Json),$utf8)
    Move-Item -LiteralPath $temporary -Destination $statusFile -Force
}

# ---------------------------------------------------------------- 第15周：数据库任务与水位
# 任务启停、运行记录、补采水位都放在数据库里（collector_task / collector_run / collector_watermark）。
# 没有 mysql 客户端时整体降级为“照旧全量运行”，不影响采集本身。
$mysqlExe = $null
foreach ($candidate in @('mysql.exe', 'C:\Program Files\MySQL\MySQL Server 26.10\bin\mysql.exe')) {
    try { $found = (Get-Command $candidate -ErrorAction Stop).Source; if ($found) { $mysqlExe = $found; break } } catch { }
}
$dbName = 'greenhouse_system'; $dbUser = 'root'; $dbPass = ''
$propertyFile = Join-Path $root 'web\WEB-INF\greenhouse.local.properties'
if (Test-Path -LiteralPath $propertyFile) {
    foreach ($line in (Get-Content -LiteralPath $propertyFile -Encoding UTF8)) {
        if ($line -match '^\s*greenhouse\.db\.name\s*=\s*(.+)$') { $dbName = $Matches[1].Trim() }
        if ($line -match '^\s*greenhouse\.db\.user\s*=\s*(.+)$') { $dbUser = $Matches[1].Trim() }
        if ($line -match '^\s*greenhouse\.db\.password\s*=\s*(.+)$') { $dbPass = $Matches[1].Trim() }
    }
}
function Db-Query($sql) {
    if (-not $mysqlExe) { return '' }
    return (& $mysqlExe -h 127.0.0.1 -u $dbUser "-p$dbPass" -N -B -e $sql 2>$null | Out-String).Trim()
}
function Db-Exec($sql) {
    if (-not $mysqlExe) { return }
    & $mysqlExe -h 127.0.0.1 -u $dbUser "-p$dbPass" -e $sql 2>$null | Out-Null
}
function Sql-Safe($text) {
    if ($null -eq $text) { return '' }
    $t = $text.Replace("'", "''")
    if ($t.Length -gt 200) { $t = $t.Substring(0, 200) }
    return $t
}
# 每个指标的任务配置（id / 是否启用）
$metricInfo = @{}
foreach ($m in @('temperature','humidity','light')) {
    $metricInfo[$m] = @{ taskId = $null; enabled = $true; metricType = @{
        temperature = 'air_temperature'; humidity = 'air_humidity'; light = 'illuminance' }[$m] }
}
if ($mysqlExe) {
    foreach ($m in @('temperature','humidity','light')) {
        $type = $metricInfo[$m].metricType
        $row = Db-Query "SELECT CONCAT(id,'|',enabled) FROM $dbName.collector_task WHERE platform='testfood-guzhen' AND greenhouse_id=1 AND metric_type='$type' LIMIT 1;"
        if ($row) {
            $parts = $row -split '\|'
            $metricInfo[$m].taskId = [long]$parts[0]
            $metricInfo[$m].enabled = ($parts[1].Trim() -eq '1')
        }
    }
    $enabledNames = @($metricInfo.Keys | Where-Object { $metricInfo[$_].enabled })
    if ($enabledNames.Count -eq 0) {
        Save-Status 'DISABLED' 0 0 0 0
        Write-Output 'FINISH status=DISABLED; all collector tasks are turned off.'
        $lock.Dispose()
        exit 0
    }
    # 交给 run-once.cmd 按行跳过停用的指标
    [IO.File]::WriteAllText($enabledFile, (($enabledNames | Sort-Object) -join "`r`n"), $utf8)
} else {
    if (Test-Path -LiteralPath $enabledFile) { Remove-Item -LiteralPath $enabledFile -Force }
}

# 补采：距上次水位超过 30 分钟就整段拉（run-once.cmd full），否则按常规最近若干条
$mode = ''
if ($mysqlExe) {
    $watermark = Db-Query "SELECT IFNULL(DATE_FORMAT(MAX(last_run_at), '%Y-%m-%d %H:%i:%s'),'') FROM $dbName.collector_watermark;"
    if ($watermark) {
        $gap = (New-TimeSpan -Start ([datetime]::ParseExact($watermark,'yyyy-MM-dd HH:mm:ss',$null)) -End (Get-Date)).TotalMinutes
        if ($gap -gt 30) { $mode = 'full' }
    }
}

try {
    if (Test-Path -LiteralPath $statusFile) {
        try { $old = Get-Content -LiteralPath $statusFile -Raw -Encoding UTF8 | ConvertFrom-Json; $lastSuccess = $old.last_success } catch { }
        if ($lastSuccess -is [datetime] -or $lastSuccess -is [datetimeoffset]) { $lastSuccess = $lastSuccess.ToString('o') }
    }
    Save-Status 'RUNNING' $null $null $null $null
    [IO.File]::AppendAllText($logFile,('START '+$attempt+"`r`n"),$utf8)
    $javaPath = (Get-Command $Java -ErrorAction Stop).Source
    $start = New-Object Diagnostics.ProcessStartInfo
    $start.FileName = $env:ComSpec
    $batch = Join-Path $tools 'run-once.cmd'
    $arguments = '/d /s /c ""'+$batch
    if ($mode) { $arguments += ' '+$mode }
    $arguments += '""'
    $start.Arguments = $arguments
    $start.WorkingDirectory = $root
    $start.UseShellExecute = $false; $start.CreateNoWindow = $true
    $start.RedirectStandardOutput = $true; $start.RedirectStandardError = $true
    $start.StandardOutputEncoding = [Text.Encoding]::Default; $start.StandardErrorEncoding = [Text.Encoding]::Default
    $start.EnvironmentVariables['PATH'] = [IO.Path]::GetDirectoryName($javaPath)+';'+$env:PATH
    $process = New-Object Diagnostics.Process
    $process.StartInfo = $start
    try {
        $process.Start() | Out-Null
        $stdout = $process.StandardOutput.ReadToEndAsync(); $stderr = $process.StandardError.ReadToEndAsync()
        $process.WaitForExit()
        $nativeCode = $process.ExitCode
        $text = $stdout.Result + $stderr.Result
    } finally { $process.Dispose() }
    [IO.File]::AppendAllText($logFile,$text,$utf8)
    $accepted = 0L; $duplicated = 0L; $rejected = 0L; $summaries = 0; $noData = 0
    $perMetric = @()
    foreach ($line in ($text -split '\r?\n')) {
        if ($line -match '^RESULT accepted=(\d+) duplicated=(\d+) rejected=(\d+) status=(\w+)') {
            $accepted += [long]$Matches[1]; $duplicated += [long]$Matches[2]; $rejected += [long]$Matches[3]
            $perMetric += [pscustomobject]@{ accepted=[long]$Matches[1]; duplicated=[long]$Matches[2]; rejected=[long]$Matches[3]; status=$Matches[4] }
            $summaries++; if ($Matches[4] -eq 'NO_DATA') { $noData++ }
        }
    }
    if ($text -match 'AUTH_REQUIRED') {
        $state = 'AUTH_REQUIRED'; $result = 1
        [IO.File]::WriteAllText($marker,'Normal login and CAPTCHA renewal required. '+$attempt,$utf8)
    } elseif ($nativeCode -eq 0 -and $summaries -ge 1 -and $rejected -eq 0) {
        if ($noData -gt 0) { $state = 'NO_DATA' } else { $state = 'OK'; $lastSuccess = (Get-Date).ToString('o') }
        $result = 0
        if ($state -eq 'OK' -and (Test-Path -LiteralPath $marker)) { Remove-Item -LiteralPath $marker }
    } else { $state = 'FAILED'; $result = 1 }

    # 第15周：把本次结果写进 collector_run，并推进水位
    if ($mysqlExe) {
        $finished = (Get-Date).ToString('yyyy-MM-dd HH:mm:ss')
        $startedDb = ([datetime]$attempt).ToString('yyyy-MM-dd HH:mm:ss')
        $order = @('temperature','humidity','light')
        for ($i = 0; $i -lt $order.Count; $i++) {
            $m = $order[$i]
            $info = $metricInfo[$m]
            if (-not $info.taskId) { continue }
            if (-not $info.enabled) {
                Db-Exec "INSERT INTO $dbName.collector_run (task_id, started_at, finished_at, status, accepted, duplicated, rejected, message) VALUES ($($info.taskId), '$startedDb', '$finished', 'skipped', 0, 0, 0, '任务已停用，采集脚本跳过');"
                continue
            }
            $row = if ($i -lt $perMetric.Count) { $perMetric[$i] } else { $null }
            if ($state -eq 'AUTH_REQUIRED') {
                Db-Exec "INSERT INTO $dbName.collector_run (task_id, started_at, finished_at, status, accepted, duplicated, rejected, message) VALUES ($($info.taskId), '$startedDb', '$finished', 'session_expired', 0, 0, 0, '平台会话失效，需要人工续期');"
            } elseif ($null -eq $row) {
                Db-Exec "INSERT INTO $dbName.collector_run (task_id, started_at, finished_at, status, accepted, duplicated, rejected, message) VALUES ($($info.taskId), '$startedDb', '$finished', 'failed', 0, 0, 0, '未拿到该指标的结果行');"
            } else {
                $st = if ($row.status -eq 'NO_DATA') { 'success' } else { 'success' }
                Db-Exec "INSERT INTO $dbName.collector_run (task_id, started_at, finished_at, status, accepted, duplicated, rejected, message) VALUES ($($info.taskId), '$startedDb', '$finished', '$st', $($row.accepted), $($row.duplicated), $($row.rejected), '');"
            }
        }
        if ($state -eq 'OK' -or $state -eq 'NO_DATA') {
            foreach ($m in @('temperature','humidity','light')) {
                $info = $metricInfo[$m]
                if (-not $info.enabled) { continue }
                $type = $info.metricType
                $latest = Db-Query "SELECT IFNULL(DATE_FORMAT(MAX(sample_time), '%Y-%m-%d %H:%i:%s'),'') FROM $dbName.environment_sample WHERE source='real' AND metric_type='$type';"
                $value = if ($latest) { $latest } else { $finished }
                $devicePk = @{ temperature = 2; humidity = 4; light = 10 }[$m]
                Db-Exec "INSERT INTO $dbName.collector_watermark (platform, device_pk, metric_type, last_sample_time, last_run_at) VALUES ('testfood-guzhen', $devicePk, '$type', '$value', NOW()) ON DUPLICATE KEY UPDATE last_sample_time=VALUES(last_sample_time), last_run_at=NOW();"
            }
        }
    }

    Save-Status $state $result $accepted $duplicated $rejected
    $summary = 'FINISH '+(Get-Date).ToString('o')+' status='+$state+' accepted='+$accepted+' duplicated='+$duplicated+' rejected='+$rejected
    [IO.File]::AppendAllText($logFile,($summary+"`r`n`r`n"),$utf8)
    Write-Output $summary
    exit $result
} catch {
    Save-Status 'FAILED' 1 $null $null $null
    [IO.File]::AppendAllText($logFile,('FINISH '+(Get-Date).ToString('o')+" status=FAILED; runner could not complete. Check paths and permissions.`r`n"),$utf8)
    throw
} finally { $lock.Dispose() }
