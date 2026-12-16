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
    # 口令放环境变量，命令行不带 -p；PowerShell 5.1 下也不会把 mysql 的 warning 当终止错误
    $old = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $env:MYSQL_PWD = $dbPass
    try { return (& $mysqlExe -h 127.0.0.1 -u $dbUser -N -B -e $sql 2>$null | Out-String).Trim() }
    finally { $ErrorActionPreference = $old }
}
function Db-Exec($sql) {
    if (-not $mysqlExe) { return }
    $old = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $env:MYSQL_PWD = $dbPass
    try { & $mysqlExe -h 127.0.0.1 -u $dbUser -e $sql 2>$null | Out-Null }
    finally { $ErrorActionPreference = $old }
}
function Sql-Safe($text) {
    if ($null -eq $text) { return '' }
    $t = $text.Replace("'", "''")
    if ($t.Length -gt 200) { $t = $t.Substring(0, 200) }
    return $t
}
function Empty-File($path) { if (Test-Path -LiteralPath $path) { Remove-Item -LiteralPath $path -Force } }

# ---------------------------------------------------------------- 读任务配置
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
                id = [long]$parts[0]; key = $key; metricType = $type
                greenhouse = [long]$parts[2]; devicePk = [int]$parts[3]
                source = $parts[4].Trim(); interval = [int]$parts[5]
                enabled = ($parts[6].Trim() -eq '1'); configOk = $true; configNote = ''
            }
        }
        if ($tasks.Count -eq 0) { $dbState = 'no-task' }
    }
}

if ($dbState -eq 'no-task') {
    Empty-File $enabledFile
    Save-Status 'NO_TASK' 0 0 0 0
    [IO.File]::AppendAllText($logFile,('FINISH '+(Get-Date).ToString('o')+" status=NO_TASK; collector_task 里没有可执行任务。`r`n"),$utf8)
    Write-Output 'FINISH status=NO_TASK; no collector task configured.'
    $lock.Dispose(); exit 0
}

$anyEnabled = @($tasks | Where-Object { $_.enabled })
if ($dbState -eq 'no-mysql') {
    Empty-File $enabledFile
} elseif ($anyEnabled.Count -eq 0) {
    Empty-File $enabledFile
    Save-Status 'DISABLED' 0 0 0 0
    Write-Output 'FINISH status=DISABLED; all collector tasks are turned off.'
    $lock.Dispose(); exit 0
} else {
    foreach ($t in $anyEnabled) {
        $cfgPath = Join-Path $tools ('external-fetch-' + $t.key + '.local.json')
        if (-not (Test-Path -LiteralPath $cfgPath)) {
            $t.configOk = $false; $t.configNote = '缺少配置文件 ' + (Split-Path $cfgPath -Leaf); continue
        }
        try {
            $cfg = Get-Content -LiteralPath $cfgPath -Raw -Encoding UTF8 | ConvertFrom-Json
            $diff = @()
            if ([long]$cfg.greenhouse_id -ne $t.greenhouse) { $diff += ("大棚 " + $cfg.greenhouse_id + "≠" + $t.greenhouse) }
            if ([int]$cfg.device_pk -ne $t.devicePk) { $diff += ("设备 " + $cfg.device_pk + "≠" + $t.devicePk) }
            if ([string]$cfg.metric_type -ne $t.metricType) { $diff += ("指标 " + $cfg.metric_type + "≠" + $t.metricType) }
            if ([string]$cfg.source -ne $t.source) { $diff += ("来源 " + $cfg.source + "≠" + $t.source) }
            if ($diff.Count -gt 0) { $t.configOk = $false; $t.configNote = '任务与配置不一致：' + ($diff -join '，') }
        } catch { $t.configOk = $false; $t.configNote = '配置文件无法解析' }
    }
    $runnable = @($anyEnabled | Where-Object { $_.configOk } | ForEach-Object { $_.key } | Sort-Object)
    if ($runnable.Count -eq 0) { Empty-File $enabledFile }
    else { [IO.File]::WriteAllLines($enabledFile, $runnable, $utf8) }
}

# ---------------------------------------------------------------- 轮次编号
# 页面“立即执行”会先插一条 requested，这里接上它；计划任务触发的就新开一条 schedule。
$groupId = $null
if ($mysqlExe -and $tasks.Count -gt 0) {
    $pending = Db-Query "SELECT id FROM $dbName.collector_run_group WHERE status='requested' ORDER BY requested_at LIMIT 1;"
    if ($pending) {
        $groupId = ($pending -split '\r?\n')[0].Trim()
        Db-Exec "UPDATE $dbName.collector_run_group SET started_at=NOW(), status='running' WHERE id='$groupId';"
    } else {
        $groupId = [guid]::NewGuid().ToString()
        Db-Exec "INSERT INTO $dbName.collector_run_group (id, trigger_type, requested_at, started_at, status) VALUES ('$groupId','schedule',NOW(),NOW(),'running');"
    }
} else {
    $groupId = [guid]::NewGuid().ToString()
}

try {
    if (Test-Path -LiteralPath $statusFile) {
        try { $old = Get-Content -LiteralPath $statusFile -Raw -Encoding UTF8 | ConvertFrom-Json; $lastSuccess = $old.last_success } catch { }
        if ($lastSuccess -is [datetime] -or $lastSuccess -is [datetimeoffset]) { $lastSuccess = $lastSuccess.ToString('o') }
    }
    Save-Status 'RUNNING' $null $null $null $null
    [IO.File]::AppendAllText($logFile,('START '+$attempt+' group='+$groupId+"`r`n"),$utf8)
    $javaPath = (Get-Command $Java -ErrorAction Stop).Source
    $javaDir = [IO.Path]::GetDirectoryName($javaPath)
    $classPath = (Join-Path $root 'web\WEB-INF\classes') + ';' + (Join-Path $root 'web\WEB-INF\lib\json.jar')

    # ============================================================ 一、近期增量
    # 近期窗口固定 26 小时：无论历史缺口多大，都先把近期这批读出来上传，不和补采混在一起。
    $now = Get-Date
    $incStart = $now.AddHours(-26)
    # 正常运行时只补最近一小段（上次成功前 10 分钟起），不必每轮重复搬 26 小时；
    # 只有水位缺失或过旧时才退回 26 小时窗口，其余历史缺口交给补采队列。
    if ($mysqlExe) {
        $minWm = Db-Query "SELECT IFNULL(DATE_FORMAT(MIN(last_sample_time),'%Y-%m-%d %H:%i:%s'),'') FROM $dbName.collector_watermark WHERE platform='testfood-guzhen' AND metric_type IN ('air_temperature','air_humidity','illuminance');"
        if ($minWm) {
            $oldest = [datetime]::ParseExact(($minWm -split '\r?\n')[0].Trim(),'yyyy-MM-dd HH:mm:ss',$null)
            if ($oldest -gt $now.AddHours(-30)) {
                $incStart = $oldest.AddMinutes(-10)
            }
        }
    }
    $ws = $incStart.ToString('yyyy-MM-ddTHH:mm:ss')
    $we = $now.ToString('yyyy-MM-ddTHH:mm:ss')
    $start = New-Object Diagnostics.ProcessStartInfo
    $start.FileName = $env:ComSpec
    $batch = Join-Path $tools 'run-once.cmd'
    # 参数：模式 - ，回看 - ，分页 20 ，窗口开始/结束
    $start.Arguments = '/d /s /c ""' + $batch + '" full - 20 ' + $ws + ' ' + $we + '"'
    $start.WorkingDirectory = $root
    $start.UseShellExecute = $false; $start.CreateNoWindow = $true
    $start.RedirectStandardOutput = $true; $start.RedirectStandardError = $true
    $start.StandardOutputEncoding = [Text.Encoding]::Default; $start.StandardErrorEncoding = [Text.Encoding]::Default
    $start.EnvironmentVariables['PATH'] = $javaDir + ';' + $env:PATH
    $process = New-Object Diagnostics.Process
    $process.StartInfo = $start
    try {
        $process.Start() | Out-Null
        $stdout = $process.StandardOutput.ReadToEndAsync(); $stderr = $process.StandardError.ReadToEndAsync()
        $process.WaitForExit()
        $nativeCode = $process.ExitCode
        $text = $stdout.Result + $stderr.Result
    } finally { $process.Dispose() }
    [IO.File]::AppendAllText($logFile,('INC-START '+$ws+' ~ '+$we+"`r`n"+$text),$utf8)

    # 按 RUN_BEGIN / RUN_END / RUN_FAIL / RUN_SKIP 分段归位
    $resultByKey = @{}; $runState = @{}; $current = $null
    foreach ($line in ($text -split '\r?\n')) {
        if ($line -match '^RUN_BEGIN metric=(\w+)') { $current = $Matches[1]; $runState[$current] = 'running'; continue }
        if ($line -match '^RUN_END metric=(\w+)') { $current = $Matches[1]; $runState[$current] = 'done'; continue }
        if ($line -match '^RUN_SKIP metric=(\w+)') { $runState[$Matches[1]] = 'skipped'; $current = $null; continue }
        if ($line -match '^RUN_FAIL metric=(\w+) code=(\d+)') { $runState[$Matches[1]] = 'failed:' + $Matches[2]; $current = $null; continue }
        if ($line -match '^RESULT accepted=(\d+) duplicated=(\d+) rejected=(\d+) status=(\w+)') {
            if (-not $current) { continue }
            if (-not $resultByKey.ContainsKey($current)) {
                $resultByKey[$current] = [pscustomobject]@{ accepted=[long]$Matches[1]; duplicated=[long]$Matches[2]; rejected=[long]$Matches[3]; status=$Matches[4] }
            }
            continue
        }
    }
    $authRequired = ($text -match 'AUTH_REQUIRED') -or ($runState.Values -contains 'failed:3')
    $incA = 0L; $incD = 0L; $incR = 0L
    foreach ($v in $resultByKey.Values) { $incA += $v.accepted; $incD += $v.duplicated; $incR += $v.rejected }

    # ============================================================ 二、写本轮结果与进度
    $failedCount = 0; $successCount = 0; $noDataCount = 0
    if ($mysqlExe -and $tasks.Count -gt 0) {
        $finished = (Get-Date).ToString('yyyy-MM-dd HH:mm:ss')
        $startedDb = ([datetime]$attempt).ToString('yyyy-MM-dd HH:mm:ss')
        foreach ($t in $tasks) {
            $prev = $null
            if ($t.enabled) {
                $prevRow = Db-Query "SELECT IFNULL(DATE_FORMAT(last_sample_time,'%Y-%m-%d %H:%i:%s'),'') FROM $dbName.collector_watermark WHERE platform='testfood-guzhen' AND device_pk=$($t.devicePk) AND metric_type='$($t.metricType)';"
                if ($prevRow) { $prev = ($prevRow -split '\r?\n')[0].Trim() }
            }
            if (-not $t.enabled) {
                Db-Exec "INSERT INTO $dbName.collector_run (task_id, run_group, started_at, finished_at, status, accepted, duplicated, rejected, message) VALUES ($($t.id), '$groupId', '$startedDb', '$finished', 'skipped', 0, 0, 0, '任务已停用，采集脚本跳过');"
                continue
            }
            if (-not $t.configOk) {
                Db-Exec "INSERT INTO $dbName.collector_run (task_id, run_group, started_at, finished_at, status, accepted, duplicated, rejected, message) VALUES ($($t.id), '$groupId', '$startedDb', '$finished', 'skipped', 0, 0, 0, '$(Sql-Safe $t.configNote)');"
                $failedCount++
                continue
            }
            $key = $t.key
            if ($authRequired) {
                Db-Exec "INSERT INTO $dbName.collector_run (task_id, run_group, started_at, finished_at, status, accepted, duplicated, rejected, message) VALUES ($($t.id), '$groupId', '$startedDb', '$finished', 'session_expired', 0, 0, 0, '平台会话失效，需要人工续期');"
                Db-Exec "UPDATE $dbName.collector_watermark SET last_attempt_at=NOW() WHERE platform='testfood-guzhen' AND device_pk=$($t.devicePk) AND metric_type='$($t.metricType)';"
                continue
            }
            if ($runState.ContainsKey($key) -and $runState[$key] -like 'failed:*') {
                $code = $runState[$key].Split(':')[1]
                Db-Exec "INSERT INTO $dbName.collector_run (task_id, run_group, started_at, finished_at, status, accepted, duplicated, rejected, message) VALUES ($($t.id), '$groupId', '$startedDb', '$finished', 'failed', 0, 0, 0, '取数程序退出码 $code');"
                Db-Exec "UPDATE $dbName.collector_watermark SET last_attempt_at=NOW() WHERE platform='testfood-guzhen' AND device_pk=$($t.devicePk) AND metric_type='$($t.metricType)';"
                $failedCount++
                continue
            }
            if (-not $resultByKey.ContainsKey($key)) {
                Db-Exec "INSERT INTO $dbName.collector_run (task_id, run_group, started_at, finished_at, status, accepted, duplicated, rejected, message) VALUES ($($t.id), '$groupId', '$startedDb', '$finished', 'failed', 0, 0, 0, '没有拿到该指标的回执');"
                Db-Exec "UPDATE $dbName.collector_watermark SET last_attempt_at=NOW() WHERE platform='testfood-guzhen' AND device_pk=$($t.devicePk) AND metric_type='$($t.metricType)';"
                $failedCount++
                continue
            }
            $r = $resultByKey[$key]
            $msg = if ($r.status -eq 'NO_DATA') { '该时段平台无数据' } else { '' }
            Db-Exec "INSERT INTO $dbName.collector_run (task_id, run_group, started_at, finished_at, status, accepted, duplicated, rejected, message) VALUES ($($t.id), '$groupId', '$startedDb', '$finished', 'success', $($r.accepted), $($r.duplicated), $($r.rejected), '$(Sql-Safe $msg)');"
            $successCount++
            if ($r.status -eq 'NO_DATA') { $noDataCount++ }
            # 成功进度只推进到本轮真正写入的采样时间，且只看本设备本指标
            $newMax = Db-Query "SELECT IFNULL(DATE_FORMAT(MAX(sample_time),'%Y-%m-%d %H:%i:%s'),'') FROM $dbName.environment_sample WHERE source='real' AND greenhouse_id=$($t.greenhouse) AND device_pk=$($t.devicePk) AND metric_type='$($t.metricType)' AND sample_time BETWEEN '$($incStart.ToString('yyyy-MM-dd HH:mm:ss'))' AND '$($now.ToString('yyyy-MM-dd HH:mm:ss'))';"
            if ($newMax) {
                Db-Exec "UPDATE $dbName.collector_watermark SET last_sample_time='$newMax', last_run_at=NOW(), last_attempt_at=NOW() WHERE platform='testfood-guzhen' AND device_pk=$($t.devicePk) AND metric_type='$($t.metricType)';"
                # 缺口按库里的实际采样扫描（相邻两条间隔超过 30 分钟），不依赖水位；
                # 每段按 24 小时切开入队，逐段补，失败保留区间，不阻断近期采集。
                $gapRows = Db-Query "SELECT DATE_FORMAT(g1,'%Y-%m-%d %H:%i:%s'), DATE_FORMAT(g2,'%Y-%m-%d %H:%i:%s') FROM (SELECT sample_time g1, LEAD(sample_time) OVER (ORDER BY sample_time) g2 FROM $dbName.environment_sample WHERE source='real' AND greenhouse_id=$($t.greenhouse) AND device_pk=$($t.devicePk) AND metric_type='$($t.metricType)' AND sample_time >= DATE_SUB(NOW(), INTERVAL 30 DAY)) g WHERE TIMESTAMPDIFF(MINUTE, g1, g2) > 30 LIMIT 20;"
                foreach ($gl in ($gapRows -split '\r?\n')) {
                    $gp = $gl.Trim() -split '\t'
                    if ($gp.Count -lt 2) { continue }
                    $gapFrom = [datetime]::ParseExact($gp[0],'yyyy-MM-dd HH:mm:ss',$null)
                    $gapTo = [datetime]::ParseExact($gp[1],'yyyy-MM-dd HH:mm:ss',$null)
                    $cursor = $gapFrom
                    while ($cursor -lt $gapTo) {
                        $next = $cursor.AddHours(24); if ($next -gt $gapTo) { $next = $gapTo }
                        $gf = $cursor.ToString('yyyy-MM-dd HH:mm:ss'); $gt = $next.ToString('yyyy-MM-dd HH:mm:ss')
                        $exists = Db-Query "SELECT COUNT(*) FROM $dbName.collector_backfill_gap WHERE platform='testfood-guzhen' AND device_pk=$($t.devicePk) AND metric_type='$($t.metricType)' AND status IN ('pending','failed','empty') AND gap_from < '$gt' AND gap_to > '$gf';"
                        if (-not $exists -or [int]$exists -eq 0) {
                            Db-Exec "INSERT IGNORE INTO $dbName.collector_backfill_gap (platform, greenhouse_id, device_pk, metric_type, gap_from, gap_to, status) VALUES ('testfood-guzhen', $($t.greenhouse), $($t.devicePk), '$($t.metricType)', '$gf', '$gt', 'pending');"
                        }
                        $cursor = $next
                    }
                }
            } else {
                Db-Exec "UPDATE $dbName.collector_watermark SET last_attempt_at=NOW() WHERE platform='testfood-guzhen' AND device_pk=$($t.devicePk) AND metric_type='$($t.metricType)';"
            }
        }
    }

    # ============================================================ 三、历史补采（限定时段，失败只记区间）
    $bfA = 0L; $bfD = 0L; $bfR = 0L; $bfDone = 0; $bfFail = 0
    if ($mysqlExe -and $tasks.Count -gt 0 -and -not $authRequired) {
        $deadline = (Get-Date).AddSeconds(55)   # 计划任务每 2 分钟一轮，补采限时 55 秒，保证本轮按时收尾
        $gaps = Db-Query "SELECT id, greenhouse_id, device_pk, metric_type, DATE_FORMAT(gap_from,'%Y-%m-%d %H:%i:%s'), DATE_FORMAT(gap_to,'%Y-%m-%d %H:%i:%s'), attempts FROM $dbName.collector_backfill_gap WHERE platform='testfood-guzhen' AND status IN ('pending','failed') ORDER BY gap_from LIMIT 3;"
        foreach ($line in ($gaps -split '\r?\n')) {
            if ((Get-Date) -gt $deadline) { break }
            $p = $line.Trim() -split '\t'
            if ($p.Count -lt 7) { continue }
            $gapId = [long]$p[0]; $gh = [long]$p[1]; $dev = [int]$p[2]; $type = $p[3].Trim()
            $gf = $p[4]; $gt = $p[5]; $att = [int]$p[6]
            $key = $null
            foreach ($k in $metricTypes.Keys) { if ($metricTypes[$k] -eq $type) { $key = $k } }
            if (-not $key) { continue }
            # 停用或不一致的任务，历史补采也不做，等重新启用后再补
            $isEnabled = $false
            foreach ($et in ($anyEnabled | Where-Object { $_.configOk })) { if ($et.key -eq $key) { $isEnabled = $true } }
            if (-not $isEnabled) { continue }
            $cfgPath = Join-Path $tools ('external-fetch-' + $key + '.local.json')
            if (-not (Test-Path -LiteralPath $cfgPath)) { continue }
            $startedDb = (Get-Date).ToString('yyyy-MM-dd HH:mm:ss')
            $job = New-Object Diagnostics.ProcessStartInfo
            $job.FileName = $javaPath
            $job.Arguments = '-cp "' + $classPath + '" greenhouse.environment.external.ExternalSamplePuller --config "' + $cfgPath + '" --repeat 100000 --max-pages 8 --window-start ' + $gf.Replace(' ','T') + ' --window-end ' + $gt.Replace(' ','T')
            $job.WorkingDirectory = $root
            $job.UseShellExecute = $false; $job.CreateNoWindow = $true
            $job.RedirectStandardOutput = $true; $job.RedirectStandardError = $true
            $job.StandardOutputEncoding = [Text.Encoding]::UTF8; $job.StandardErrorEncoding = [Text.Encoding]::UTF8
            $proc = New-Object Diagnostics.Process
            $proc.StartInfo = $job
            $outText = ''; $code = 1
            try {
                $proc.Start() | Out-Null
                $so = $proc.StandardOutput.ReadToEndAsync(); $se = $proc.StandardError.ReadToEndAsync()
                $proc.WaitForExit()
                $code = $proc.ExitCode
                $outText = $so.Result + $se.Result
            } finally { $proc.Dispose() }
            $finishedDb = (Get-Date).ToString('yyyy-MM-dd HH:mm:ss')
            $message = '补采 ' + $gf + ' ~ ' + $gt
            if ($outText -match 'AUTH_REQUIRED' -or $code -eq 3) {
                Db-Exec "INSERT INTO $dbName.collector_run (task_id, run_group, started_at, finished_at, status, accepted, duplicated, rejected, message) SELECT id, '$groupId', '$startedDb', '$finishedDb', 'session_expired', 0, 0, 0, '补采时平台会话失效，需要人工续期' FROM $dbName.collector_task WHERE platform='testfood-guzhen' AND device_pk=$dev AND metric_type='$type' LIMIT 1;"
                $authRequired = $true
                break
            }
            if ($code -eq 0 -and $outText -match 'RESULT accepted=(\d+) duplicated=(\d+) rejected=(\d+) status=(\w+)') {
                $ba = [long]$Matches[1]; $bd = [long]$Matches[2]; $br = [long]$Matches[3]
                $bfA += $ba; $bfD += $bd; $bfR += $br; $bfDone++
                $gapState = if ($Matches[4] -eq 'NO_DATA' -or ($ba + $bd -eq 0)) { 'empty' } else { 'done' }
                Db-Exec "UPDATE $dbName.collector_backfill_gap SET status='$gapState', attempts=attempts+1, last_error=NULL WHERE id=$gapId;"
                $gapNote = if ($gapState -eq 'empty') { '（平台该时段无数据）' } else { '（补采）' }
                Db-Exec "INSERT INTO $dbName.collector_run (task_id, run_group, started_at, finished_at, status, accepted, duplicated, rejected, message) SELECT id, '$groupId', '$startedDb', '$finishedDb', 'success', $ba, $bd, $br, '$(Sql-Safe ($message + $gapNote))' FROM $dbName.collector_task WHERE platform='testfood-guzhen' AND device_pk=$dev AND metric_type='$type' LIMIT 1;"
                Db-Exec "UPDATE $dbName.collector_watermark SET backfill_floor=LEAST(IFNULL(backfill_floor,'$gf'), '$gf'), last_attempt_at=NOW() WHERE platform='testfood-guzhen' AND device_pk=$dev AND metric_type='$type';"
                continue
            }
            $bfFail++
            $tail = ($outText.Trim() -split '\r?\n' | Select-Object -Last 1)
            if (-not $tail) { $tail = 'exit ' + $code }
            $isPagination = ($outText -match 'Pagination limit' -or $outText -match 'max_pages')
            if ($isPagination) {
                $tail = '分页上限：该区间样本过多，未能取全'
            }
            # 分页上限：二拆分页，保留原区间记录，等下一轮继续
            $span = ([datetime]::ParseExact($gt,'yyyy-MM-dd HH:mm:ss',$null)) - ([datetime]::ParseExact($gf,'yyyy-MM-dd HH:mm:ss',$null))
            if (($outText -match 'Pagination limit' -or $outText -match 'max_pages') -and $span.TotalMinutes -ge 30) {
                $mid = ([datetime]::ParseExact($gf,'yyyy-MM-dd HH:mm:ss',$null)).AddMinutes([math]::Floor($span.TotalMinutes/2))
                $mf = $mid.ToString('yyyy-MM-dd HH:mm:ss')
                Db-Exec "UPDATE $dbName.collector_backfill_gap SET status='split', attempts=attempts+1, last_error='$(Sql-Safe $tail)' WHERE id=$gapId;"
                Db-Exec "INSERT IGNORE INTO $dbName.collector_backfill_gap (platform, greenhouse_id, device_pk, metric_type, gap_from, gap_to, status) VALUES ('testfood-guzhen', $gh, $dev, '$type', '$gf', '$mf', 'pending');"
                Db-Exec "INSERT IGNORE INTO $dbName.collector_backfill_gap (platform, greenhouse_id, device_pk, metric_type, gap_from, gap_to, status) VALUES ('testfood-guzhen', $gh, $dev, '$type', '$mf', '$gt', 'pending');"
            } else {
                $newStatus = if ($att + 1 -ge 3) { 'failed' } else { 'pending' }
                Db-Exec "UPDATE $dbName.collector_backfill_gap SET status='$newStatus', attempts=attempts+1, last_error='$(Sql-Safe $tail)' WHERE id=$gapId;"
            }
            Db-Exec "INSERT INTO $dbName.collector_run (task_id, run_group, started_at, finished_at, status, accepted, duplicated, rejected, message) SELECT id, '$groupId', '$startedDb', '$finishedDb', 'failed', 0, 0, 0, '$(Sql-Safe ($message + ' 失败：' + $tail))' FROM $dbName.collector_task WHERE platform='testfood-guzhen' AND device_pk=$dev AND metric_type='$type' LIMIT 1;"
        }
    }

    $totA = $incA + $bfA; $totD = $incD + $bfD; $totR = $incR + $bfR

    # ============================================================ 四、总状态与轮次收尾
    $enabledTasks = @($tasks | Where-Object { $_.enabled })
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
    if ($mysqlExe -and $tasks.Count -gt 0) {
        $gstate = switch ($state) { 'AUTH_REQUIRED' { 'session_expired' } 'FAILED' { 'failed' } 'NO_DATA' { 'success' } default { 'success' } }
        $gmsg = "近期 $successCount/$($enabledTasks.Count) 成功；补采完成 $bfDone 段、失败 $bfFail 段"
        Db-Exec "UPDATE $dbName.collector_run_group SET finished_at=NOW(), status='$gstate', message='$(Sql-Safe $gmsg)' WHERE id='$groupId';"
    }

    Save-Status $state $result $totA $totD $totR
    $summary = 'FINISH '+(Get-Date).ToString('o')+' status='+$state+' accepted='+$totA+' duplicated='+$totD+' rejected='+$totR
    [IO.File]::AppendAllText($logFile,('INC-RESULT accepted='+$incA+' duplicated='+$incD+' rejected='+$incR+"`r`nBACKFILL done="+$bfDone+' failed='+$bfFail+' accepted='+$bfA+' duplicated='+$bfD+"`r`n"),$utf8)
    [IO.File]::AppendAllText($logFile,($summary+"`r`n`r`n"),$utf8)
    Write-Output $summary
    exit $result
} catch {
    Save-Status 'FAILED' 1 $null $null $null
    [IO.File]::AppendAllText($logFile,('FINISH '+(Get-Date).ToString('o')+" status=FAILED; runner could not complete. Check paths and permissions.`r`n"),$utf8)
    throw
} finally { $lock.Dispose() }
