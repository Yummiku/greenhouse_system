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

# ---------------------------------------------------------------- 数据库连接
$mysqlExe = $null
foreach ($candidate in @('mysql.exe', 'C:\Program Files\MySQL\MySQL Server 8.0\bin\mysql.exe', 'C:\Program Files\MySQL\MySQL Server 26.10\bin\mysql.exe')) {
    try { $found = (Get-Command $candidate -ErrorAction Stop).Source; if ($found) { $mysqlExe = $found; break } } catch { }
}
$dbPort = 3366
$dbName = 'greenhouse_system'; $dbUser = 'root'; $dbPass = ''
$propertyFile = Join-Path $root 'web\WEB-INF\greenhouse.local.properties'
if (Test-Path -LiteralPath $propertyFile) {
    foreach ($line in (Get-Content -LiteralPath $propertyFile -Encoding UTF8)) {
        if ($line -match '^\s*greenhouse\.db\.port\s*=\s*(\d+)\s*$') { $dbPort = [int]$Matches[1] }
        if ($line -match '^\s*greenhouse\.db\.name\s*=\s*(.+)$') { $dbName = $Matches[1].Trim() }
        if ($line -match '^\s*greenhouse\.db\.user\s*=\s*(.+)$') { $dbUser = $Matches[1].Trim() }
        if ($line -match '^\s*greenhouse\.db\.password\s*=\s*(.+)$') { $dbPass = $Matches[1].Trim() }
    }
}
function Db-Query($sql) {
    if (-not $mysqlExe) { return '' }
    # 口令放环境变量，命令行不再带 -p，也就没有那条 warning；5.1 下 stderr 不会再被当成终止错误
    $old = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $env:MYSQL_PWD = $dbPass
    try { return (& $mysqlExe -h 127.0.0.1 -P $dbPort -u $dbUser -N -B -e $sql 2>$null | Out-String).Trim() }
    finally { $ErrorActionPreference = $old }
}
function Db-Exec($sql) {
    if (-not $mysqlExe) { return }
    $old = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $env:MYSQL_PWD = $dbPass
    try { & $mysqlExe -h 127.0.0.1 -P $dbPort -u $dbUser -e $sql 2>$null | Out-Null }
    finally { $ErrorActionPreference = $old }
}
function Sql-Safe($text) {
    if ($null -eq $text) { return '' }
    $t = $text.Replace("'", "''")
    if ($t.Length -gt 200) { $t = $t.Substring(0, 200) }
    return $t
}

# ---------------------------------------------------------------- 读任务配置
# 任务表是唯一依据：指标、大棚、设备、来源都从库里取，不再写死 1 号棚和设备主键。
$metricTypes = [ordered]@{ temperature = 'air_temperature'; humidity = 'air_humidity'; light = 'illuminance' }
$tasks = @()
$dbState = 'ok'          # ok / no-mysql / no-task
if ($mysqlExe) {
    $rows = Db-Query "SELECT id, metric_type, greenhouse_id, device_pk, source, interval_minutes, enabled FROM $dbName.collector_task WHERE platform='testfood-guzhen' ORDER BY id;"
    if (-not $rows) {
        $dbState = 'no-task'
    } else {
        foreach ($line in ($rows -split '\r?\n')) {
            $parts = $line.Trim() -split '\t'
            if ($parts.Count -lt 7) { continue }
            $type = $parts[1].Trim()
            $key = $null
            foreach ($k in $metricTypes.Keys) { if ($metricTypes[$k] -eq $type) { $key = $k } }
            if (-not $key) { continue }
            $tasks += [pscustomobject]@{
                id          = [long]$parts[0]
                key         = $key
                metricType  = $type
                greenhouse  = [long]$parts[2]
                devicePk    = [int]$parts[3]
                source      = $parts[4].Trim()
                interval    = [int]$parts[5]
                enabled     = ($parts[6].Trim() -eq '1')
                configOk    = $true
                configNote  = ''
            }
        }
        if ($tasks.Count -eq 0) { $dbState = 'no-task' }
    }
}

if ($dbState -eq 'no-task') {
    if (Test-Path -LiteralPath $enabledFile) { Remove-Item -LiteralPath $enabledFile -Force }
    Save-Status 'NO_TASK' 0 0 0 0
    [IO.File]::AppendAllText($logFile,('FINISH '+(Get-Date).ToString('o')+" status=NO_TASK; collector_task 里没有可执行任务。`r`n"),$utf8)
    Write-Output 'FINISH status=NO_TASK; no collector task configured.'
    $lock.Dispose()
    exit 0
}

if ($dbState -eq 'no-mysql') {
    # 没有 mysql 客户端：退化为原版行为，全量跑三项
    if (Test-Path -LiteralPath $enabledFile) { Remove-Item -LiteralPath $enabledFile -Force }
} else {
    $anyEnabled = @($tasks | Where-Object { $_.enabled })
    if ($anyEnabled.Count -eq 0) {
        if (Test-Path -LiteralPath $enabledFile) { Remove-Item -LiteralPath $enabledFile -Force }
        Save-Status 'DISABLED' 0 0 0 0
        Write-Output 'FINISH status=DISABLED; all collector tasks are turned off.'
        $lock.Dispose()
        exit 0
    }
    # 任务和本地配置要对得上：目标大棚、设备、指标、来源任一项不一致就跳过并写原因
    foreach ($t in $anyEnabled) {
        $cfgPath = Join-Path $tools ('external-fetch-' + $t.key + '.local.json')
        if (-not (Test-Path -LiteralPath $cfgPath)) {
            $t.configOk = $false
            $t.configNote = '缺少配置文件 ' + (Split-Path $cfgPath -Leaf)
            continue
        }
        try {
            $cfg = Get-Content -LiteralPath $cfgPath -Raw -Encoding UTF8 | ConvertFrom-Json
            $diff = @()
            if ([long]$cfg.greenhouse_id -ne $t.greenhouse) { $diff += ("大棚 " + $cfg.greenhouse_id + "≠" + $t.greenhouse) }
            if ([int]$cfg.device_pk -ne $t.devicePk) { $diff += ("设备 " + $cfg.device_pk + "≠" + $t.devicePk) }
            if ([string]$cfg.metric_type -ne $t.metricType) { $diff += ("指标 " + $cfg.metric_type + "≠" + $t.metricType) }
            if ([string]$cfg.source -ne $t.source) { $diff += ("来源 " + $cfg.source + "≠" + $t.source) }
            if ($diff.Count -gt 0) {
                $t.configOk = $false
                $t.configNote = '任务与配置不一致：' + ($diff -join '，')
            }
        } catch {
            $t.configOk = $false
            $t.configNote = '配置文件无法解析'
        }
    }
    # 启用清单按行写，WriteAllLines 会补上末尾换行，findstr /X 才能匹配到最后一项
    $runnable = @($anyEnabled | Where-Object { $_.configOk } | ForEach-Object { $_.key } | Sort-Object)
    if ($runnable.Count -eq 0) {
        if (Test-Path -LiteralPath $enabledFile) { Remove-Item -LiteralPath $enabledFile -Force }
    } else {
        [IO.File]::WriteAllLines($enabledFile, $runnable, $utf8)
    }
}

# ---------------------------------------------------------------- 补采判断
$mode = ''
if ($mysqlExe -and $tasks.Count -gt 0) {
    $oldest = $null
    foreach ($t in ($tasks | Where-Object { $_.enabled -and $_.configOk })) {
        $wm = Db-Query "SELECT IFNULL(DATE_FORMAT(last_run_at,'%Y-%m-%d %H:%i:%s'),'') FROM $dbName.collector_watermark WHERE platform='testfood-guzhen' AND device_pk=$($t.devicePk) AND metric_type='$($t.metricType)';"
        if ($wm) {
            $dt = [datetime]::ParseExact($wm,'yyyy-MM-dd HH:mm:ss',$null)
            if ($null -eq $oldest -or $dt -lt $oldest) { $oldest = $dt }
        }
    }
    if ($oldest) {
        $gap = (New-TimeSpan -Start $oldest -End (Get-Date)).TotalMinutes
        if ($gap -gt 30) {
            # 缺口超过 30 分钟就整段补：回看天数按缺口算，分页上限放到 60 页（约 12000 条）
            $mode = 'full'
            $gapDays = [int][math]::Ceiling($gap / 1440) + 1
            if ($gapDays -gt 30) { $gapDays = 30 }
            $maxPages = 60
        }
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
    # cmd 的调用形式是 ""<批处理>" 参数"；带参数时内层引号位置不能省，否则整串会被当成命令名
    $arguments = '/d /s /c ""' + $batch + '"'
    if ($mode) { $arguments += ' ' + $mode + ' ' + $gapDays + ' ' + $maxPages }
    $arguments += '"'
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

    # 按 RUN_BEGIN / RUN_END / RUN_FAIL / RUN_SKIP 分段，把每条 RESULT 归到对应指标
    $resultByKey = @{}
    $runState = @{}
    $current = $null
    foreach ($line in ($text -split '\r?\n')) {
        if ($line -match '^RUN_BEGIN metric=(\w+)') { $current = $Matches[1]; $runState[$current] = 'running'; continue }
        if ($line -match '^RUN_END metric=(\w+)') { $current = $Matches[1]; $runState[$current] = 'done'; continue }
        if ($line -match '^RUN_SKIP metric=(\w+)') { $runState[$Matches[1]] = 'skipped'; $current = $null; continue }
        if ($line -match '^RUN_FAIL metric=(\w+) code=(\d+)') {
            $runState[$Matches[1]] = 'failed:' + $Matches[2]
            $current = $null
            continue
        }
        if ($line -match '^RESULT accepted=(\d+) duplicated=(\d+) rejected=(\d+) status=(\w+)') {
            if (-not $current) { continue }
            if (-not $resultByKey.ContainsKey($current)) {
                $resultByKey[$current] = [pscustomobject]@{
                    accepted = [long]$Matches[1]; duplicated = [long]$Matches[2]
                    rejected = [long]$Matches[3]; status = $Matches[4]
                }
            }
            continue
        }
    }

    $authRequired = ($text -match 'AUTH_REQUIRED') -or ($runState.Values -contains 'failed:3')
    $totA = 0L; $totD = 0L; $totR = 0L
    foreach ($v in $resultByKey.Values) { $totA += $v.accepted; $totD += $v.duplicated; $totR += $v.rejected }

    # 每个任务一条运行记录：停用、配置不符、失败、无回执、成功都写清楚
    if ($mysqlExe -and $tasks.Count -gt 0) {
        $finished = (Get-Date).ToString('yyyy-MM-dd HH:mm:ss')
        $startedDb = ([datetime]$attempt).ToString('yyyy-MM-dd HH:mm:ss')
        foreach ($t in $tasks) {
            if (-not $t.enabled) {
                Db-Exec "INSERT INTO $dbName.collector_run (task_id, started_at, finished_at, status, accepted, duplicated, rejected, message) VALUES ($($t.id), '$startedDb', '$finished', 'skipped', 0, 0, 0, '任务已停用，采集脚本跳过');"
                continue
            }
            if (-not $t.configOk) {
                Db-Exec "INSERT INTO $dbName.collector_run (task_id, started_at, finished_at, status, accepted, duplicated, rejected, message) VALUES ($($t.id), '$startedDb', '$finished', 'skipped', 0, 0, 0, '$(Sql-Safe $t.configNote)');"
                continue
            }
            $key = $t.key
            if ($authRequired) {
                Db-Exec "INSERT INTO $dbName.collector_run (task_id, started_at, finished_at, status, accepted, duplicated, rejected, message) VALUES ($($t.id), '$startedDb', '$finished', 'session_expired', 0, 0, 0, '平台会话失效，需要人工续期');"
                continue
            }
            if ($runState.ContainsKey($key) -and $runState[$key] -like 'failed:*') {
                $code = $runState[$key].Split(':')[1]
                Db-Exec "INSERT INTO $dbName.collector_run (task_id, started_at, finished_at, status, accepted, duplicated, rejected, message) VALUES ($($t.id), '$startedDb', '$finished', 'failed', 0, 0, 0, '取数程序退出码 $code');"
                continue
            }
            if (-not $resultByKey.ContainsKey($key)) {
                Db-Exec "INSERT INTO $dbName.collector_run (task_id, started_at, finished_at, status, accepted, duplicated, rejected, message) VALUES ($($t.id), '$startedDb', '$finished', 'failed', 0, 0, 0, '没有拿到该指标的回执');"
                continue
            }
            $r = $resultByKey[$key]
            $msg = if ($r.status -eq 'NO_DATA') { '该时段平台无数据' } else { '' }
            Db-Exec "INSERT INTO $dbName.collector_run (task_id, started_at, finished_at, status, accepted, duplicated, rejected, message) VALUES ($($t.id), '$startedDb', '$finished', 'success', $($r.accepted), $($r.duplicated), $($r.rejected), '$(Sql-Safe $msg)');"
        }

        # 水位按平台 + 设备 + 指标推进，只统计本设备自己的采样
        foreach ($t in ($tasks | Where-Object { $_.enabled -and $_.configOk })) {
            if ($authRequired) { continue }
            if ($runState.ContainsKey($t.key) -and $runState[$t.key] -like 'failed:*') { continue }
            $value = Db-Query "SELECT IFNULL(DATE_FORMAT(MAX(sample_time),'%Y-%m-%d %H:%i:%s'),'') FROM $dbName.environment_sample WHERE source='real' AND greenhouse_id=$($t.greenhouse) AND device_pk=$($t.devicePk) AND metric_type='$($t.metricType)';"
            if (-not $value) { continue }
            Db-Exec "INSERT INTO $dbName.collector_watermark (platform, device_pk, metric_type, last_sample_time, last_run_at) VALUES ('testfood-guzhen', $($t.devicePk), '$($t.metricType)', '$value', NOW()) ON DUPLICATE KEY UPDATE last_sample_time=VALUES(last_sample_time), last_run_at=NOW();"
        }
    }

    # 总状态和各启用项一致：全部成功才 OK；任一失败就 FAILED；会话失效优先
    $enabledTasks = @($tasks | Where-Object { $_.enabled })
    $failedCount = 0; $successCount = 0; $noDataCount = 0
    foreach ($t in $enabledTasks) {
        if (-not $t.configOk) { $failedCount++; continue }
        if ($runState.ContainsKey($t.key) -and $runState[$t.key] -like 'failed:*') { $failedCount++; continue }
        if (-not $resultByKey.ContainsKey($t.key)) { $failedCount++; continue }
        $successCount++
        if ($resultByKey[$t.key].status -eq 'NO_DATA') { $noDataCount++ }
    }
    if ($authRequired) {
        $state = 'AUTH_REQUIRED'; $result = 1
        [IO.File]::WriteAllText($marker,'Normal login and CAPTCHA renewal required. '+$attempt,$utf8)
    } elseif ($failedCount -gt 0) {
        $state = 'FAILED'; $result = 1
    } elseif ($noDataCount -eq $successCount) {
        $state = 'NO_DATA'; $result = 0
    } else {
        $state = 'OK'; $result = 0; $lastSuccess = (Get-Date).ToString('o')
        if (Test-Path -LiteralPath $marker) { Remove-Item -LiteralPath $marker }
    }

    Save-Status $state $result $totA $totD $totR
    $summary = 'FINISH '+(Get-Date).ToString('o')+' status='+$state+' accepted='+$totA+' duplicated='+$totD+' rejected='+$totR
    [IO.File]::AppendAllText($logFile,($summary+"`r`n`r`n"),$utf8)
    Write-Output $summary
    exit $result
} catch {
    Save-Status 'FAILED' 1 $null $null $null
    [IO.File]::AppendAllText($logFile,('FINISH '+(Get-Date).ToString('o')+" status=FAILED; runner could not complete. Check paths and permissions.`r`n"),$utf8)
    throw
} finally { $lock.Dispose() }
