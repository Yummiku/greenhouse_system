# 外部平台采集执行器（计划任务每 5 分钟调用一次）。
#
# 第15周：
#   1) 任务配置与启停来自 collector_task，停用的指标跳过并记 skipped；
#   2) 每次运行写 collector_run（success / failed / session_expired / skipped + 新增、重复、拒绝数）；
#   3) 跨日补采用水位表 collector_watermark：起点取水位（没有则取库里最新采样时间），
#      最多回溯 7 天、最多翻 5 页（每页 200 条），补完把水位推进到该指标最新采样时间；
#   4) 会话失效写 NEED_RELOGIN 标记并记 session_expired，不当作“没有数据”；续期后自动恢复并补采。

$ErrorActionPreference = "Continue"
try { [Console]::OutputEncoding = [Text.Encoding]::UTF8 } catch { }

$run = "E:\agri_runtime"
$java = "E:\jdk\bin\java.exe"
$classes = Join-Path $run "classes"
$jsonJar = "E:\apache-tomcat-10.1\webapps\greenhouse_system\WEB-INF\lib\json.jar"
$cookieFile = Join-Path $run "platform-cookie.txt"
$logFile = Join-Path $run "pull-log.txt"
$keyFile = Join-Path $run "collector_key.txt"
$markerFile = Join-Path $run "NEED_RELOGIN.txt"
$renewScript = Join-Path $run "login-renew.ps1"
$mysql = "C:\Program Files\MySQL\MySQL Server 26.10\bin\mysql.exe"
$propFile = "E:\apache-tomcat-10.1\webapps\greenhouse_system\WEB-INF\greenhouse.local.properties"
$dbPass = ""
if (Test-Path $propFile) {
    $m = Select-String -Path $propFile -Pattern "^greenhouse\.db\.password=(.+)$"
    if ($m) { $dbPass = $m.Matches[0].Groups[1].Value.Trim() }
}

$PLATFORM = "testfood-guzhen"
$MAX_BACKFILL_DAYS = 7
$MAX_PAGES = 5
$BACKFILL_WINDOW_HOURS = 12
$PAGE_SIZE = 200

function Write-Log($message) {
    $line = "[" + (Get-Date -Format "yyyy-MM-dd HH:mm:ss") + "] " + $message
    Add-Content -Path $logFile -Value $line -Encoding UTF8
}

function Db-Exec($sql) {
    & $mysql -h 127.0.0.1 -u root "-p$dbPass" -e $sql 2>$null | Out-Null
}

function Db-Query($sql) {
    return (& $mysql -h 127.0.0.1 -u root "-p$dbPass" -N -B -e $sql 2>$null | Out-String).Trim()
}

function Write-Run($taskId, $startedAt, $status, $accepted, $duplicated, $rejected, $message) {
    if (-not $taskId) { return }
    $safe = if ($message) { $message.Replace("'", "''") } else { "" }
    if ($safe.Length -gt 200) { $safe = $safe.Substring(0, 200) }
    Db-Exec "INSERT INTO greenhouse_system.collector_run (task_id, started_at, finished_at, status, accepted, duplicated, rejected, message) VALUES ($taskId, '$startedAt', NOW(), '$status', $accepted, $duplicated, $rejected, '$safe');"
}

function Get-Task($metric) {
    $row = Db-Query "SELECT CONCAT(id, '|', enabled) FROM greenhouse_system.collector_task WHERE platform='$PLATFORM' AND greenhouse_id=1 AND metric_type='$metric' LIMIT 1;"
    if (-not $row) { return $null }
    $parts = $row -split '\|'
    return @{ id = [long]$parts[0]; enabled = ($parts[1].Trim() -eq '1') }
}

function Get-Watermark($devicePk, $metric) {
    $row = Db-Query "SELECT IFNULL(DATE_FORMAT(last_sample_time, '%Y-%m-%d %H:%i:%s'), '') FROM greenhouse_system.collector_watermark WHERE platform='$PLATFORM' AND device_pk=$devicePk AND metric_type='$metric';"
    return $row
}

function Set-Watermark($devicePk, $metric, $newest) {
    if (-not $newest) { return }
    Db-Exec "INSERT INTO greenhouse_system.collector_watermark (platform, device_pk, metric_type, last_sample_time, last_run_at) VALUES ('$PLATFORM', $devicePk, '$metric', '$newest', NOW()) ON DUPLICATE KEY UPDATE last_sample_time=GREATEST(COALESCE(last_sample_time, VALUES(last_sample_time)), VALUES(last_sample_time)), last_run_at=NOW();"
}

function Ensure-Tomcat {
    $listening = (netstat -ano | Select-String ":8080 .*LISTENING")
    if ($listening) { return $true }
    Write-Log "TOMCAT_DOWN -> starting Tomcat"
    $env:CATALINA_HOME = "E:\apache-tomcat-10.1"
    $env:CATALINA_BASE = "E:\apache-tomcat-10.1"
    $env:JAVA_HOME = "E:\jdk"
    try {
        Start-Process -FilePath "E:\apache-tomcat-10.1\bin\catalina.bat" -ArgumentList "run" -WindowStyle Hidden -WorkingDirectory "E:\apache-tomcat-10.1\bin" | Out-Null
    } catch {
        Write-Log ("TOMCAT_START_FAILED -> " + $_.Exception.Message)
        return $false
    }
    for ($i = 0; $i -lt 30; $i++) {
        Start-Sleep -Seconds 2
        try {
            $probe = Invoke-WebRequest -Uri "http://127.0.0.1:8080/greenhouse_system/" -UseBasicParsing -TimeoutSec 5 -SkipHttpErrorCheck
            if ($probe.StatusCode -gt 0) { Write-Log "TOMCAT_UP -> ready"; return $true }
        } catch { }
    }
    Write-Log "TOMCAT_START_TIMEOUT -> 60s without listening on 8080"
    return $false
}

if (-not (Test-Path $cookieFile)) { Write-Log "missing platform-cookie.txt, skipped"; exit 1 }
$cookie = (Get-Content -Raw $cookieFile).Trim()
if ($cookie.Length -lt 20) { Write-Log "platform-cookie.txt is empty, skipped"; exit 1 }
$key = (Get-Content -Raw $keyFile).Trim()

if (-not (Ensure-Tomcat)) { exit 3 }

function Get-StartTime($devicePk, $metric, $watermark) {
    $floor = (Get-Date).AddDays(-$MAX_BACKFILL_DAYS)
    # 水位是“已经补到哪”的唯一依据；只有没有水位时才退回库中最新采样或当天 0 点
    $base = $null
    if ($watermark) {
        $base = [datetime]::ParseExact($watermark, "yyyy-MM-dd HH:mm:ss", $null)
    } else {
        $dbMax = Db-Query "SELECT IFNULL(DATE_FORMAT(MAX(sample_time), '%Y-%m-%d %H:%i:%s'), '') FROM greenhouse_system.environment_sample WHERE source='real' AND metric_type='$metric';"
        if ($dbMax) {
            $base = [datetime]::ParseExact($dbMax, "yyyy-MM-dd HH:mm:ss", $null)
        } else {
            return ((Get-Date).ToString("yyyy-MM-dd") + " 00:00:00")
        }
    }
    $from = $base.AddMinutes(-10)
    if ($from -lt $floor) { $from = $floor }
    return $from.ToString("yyyy-MM-dd HH:mm:ss")
}

$end = (Get-Date).ToString("yyyy-MM-dd HH:mm:ss")

function New-Config($pk, $code, $metric, $unit, $valuePath, $startTime, $endTime, $offset) {
    $json = @"
{
  "platform": "$PLATFORM",
  "source_url": "http://testfood.cn:203/agro_monitor/monitor/getEnvirDataList.action",
  "request_method": "POST",
  "headers": {
    "Cookie": "$cookie",
    "Referer": "http://testfood.cn:203/agro_monitor/jsp/environment/atmosphereWatch.jsp",
    "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/158.0.0.0",
    "X-Requested-With": "XMLHttpRequest"
  },
  "form_params": {
    "envirData.areaId": "230112142059489809",
    "envirData.eqId": "221228093641042458",
    "envirData.startTime": "$startTime",
    "envirData.endTime": "$endTime",
    "envirData.envType": "1",
    "sEcho": "1",
    "iDisplayStart": "$offset",
    "iDisplayLength": "$PAGE_SIZE",
    "iSortCol_0": "0",
    "sSortDir_0": "desc",
    "iSortingCols": "0"
  },
  "ingest_url": "http://127.0.0.1:8080/greenhouse_system/api/environment/ingest",
  "collector_key": "$key",
  "greenhouse_id": 1,
  "device_pk": $pk,
  "device_code": "$code",
  "metric_type": "$metric",
  "unit": "$unit",
  "source": "real",
  "batch_size": $PAGE_SIZE,
  "value_path": "$valuePath",
  "time_path": "aaData[{i}].collecTime"
}
"@
    return $json
}

$jobs = @(
    @{ name = "temp";  file = "pull-temp.json";  pk = 2;  code = "GH-DEMO-01-air_temperature"; metric = "air_temperature"; unit = "C";  path = "aaData[{i}].KQWD1" },
    @{ name = "humid"; file = "pull-humid.json"; pk = 4;  code = "GH-DEMO-01-air_humidity";    metric = "air_humidity";    unit = "%";  path = "aaData[{i}].KQSD1" },
    @{ name = "light"; file = "pull-light.json"; pk = 10; code = "GH-DEMO-01-illuminance";     metric = "illuminance";     unit = "lx"; path = "aaData[{i}].GZ" }
)

$expired = $false
$summary = @()
foreach ($job in $jobs) {
    $task = Get-Task $job.metric
    $startedAt = (Get-Date).ToString("yyyy-MM-dd HH:mm:ss")
    if ($null -eq $task) {
        $summary += ("{0}: no task config" -f $job.name)
        continue
    }
    if (-not $task.enabled) {
        $summary += ("{0}: disabled, skipped" -f $job.name)
        Write-Run $task.id $startedAt "skipped" 0 0 0 "任务已停用，采集脚本跳过"
        continue
    }

    $watermark = Get-Watermark $job.pk $job.metric
    $startTime = Get-StartTime $job.pk $job.metric $watermark
    # 每次只补 12 小时窗口（平台按时间倒序返回、偏移分页不可靠，用固定窗口最稳）；
    # 窗口扫完就算没有新数据也把水位推到窗口末尾，否则设备停采那段会把水位卡死。
    $startDt = [datetime]::ParseExact($startTime, "yyyy-MM-dd HH:mm:ss", $null)
    $windowEnd = $startDt.AddHours($BACKFILL_WINDOW_HOURS)
    $now = Get-Date
    if ($windowEnd -gt $now) { $windowEnd = $now }
    $endTime = $windowEnd.ToString("yyyy-MM-dd HH:mm:ss")

    $totalAccepted = 0; $totalDup = 0; $totalRej = 0; $newestTime = ""; $fullyScanned = $false
    $status = "success"; $message = ""; $pages = 0
    for ($page = 0; $page -lt $MAX_PAGES; $page++) {
        $offset = $page * $PAGE_SIZE
        $cfgPath = Join-Path $run $job.file
        Set-Content -Path $cfgPath -Value (New-Config $job.pk $job.code $job.metric $job.unit $job.path $startTime $endTime $offset) -Encoding UTF8
        $out = & $java "-Dfile.encoding=UTF-8" -cp "$classes;$jsonJar" greenhouse.environment.external.ExternalSamplePuller --config $cfgPath --repeat $PAGE_SIZE 2>&1
        $code = $LASTEXITCODE
        $text = ($out | Out-String)
        $pages++
        if ($code -eq 2 -or $text -match "session=expired") {
            $status = "session_expired"; $message = "平台会话失效，需要人工续期"
            $expired = $true
            break
        }
        if ($text -match "RANGE from=(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}) to=(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2})") {
            $rangeTo = $Matches[2]
            if ($rangeTo -and (-not $newestTime -or $rangeTo -gt $newestTime)) { $newestTime = $rangeTo }
        }
        if ($text -match "RESULT accepted=(\d+) duplicated=(\d+) rejected=(\d+)") {
            $a = [int]$Matches[1]; $d = [int]$Matches[2]; $r = [int]$Matches[3]
            $totalAccepted += $a; $totalDup += $d; $totalRej += $r
            # 本页不足一页，说明该区间已经翻到底
            if (($a + $d + $r) -lt $PAGE_SIZE) { $fullyScanned = $true; break }
        } else {
            $status = "failed"
            $short = ($text -replace "\s+", " ").Trim()
            if ($short.Length -gt 200) { $short = $short.Substring($short.Length - 200) }
            $message = $short
            break
        }
    }

    if ($status -eq "success") {
        # 整个窗口都扫过且窗口已经结束，就算没有新数据也把水位推到窗口末尾，
        # 否则平台在这段时间没数据时水位会永远卡住（湿度就卡过一次）。
        if ($fullyScanned -and $endTime -lt (Get-Date).ToString("yyyy-MM-dd HH:mm:ss") -and $newestTime -lt $endTime) {
            $newestTime = $endTime
        }
        Set-Watermark $job.pk $job.metric $newestTime
        $summary += ("{0}: new={1} dup={2} rej={3} pages={4}" -f $job.name, $totalAccepted, $totalDup, $totalRej, $pages)
    } else {
        $summary += ("{0}: {1}" -f $job.name, $status)
    }
    Write-Run $task.id $startedAt $status $totalAccepted $totalDup $totalRej $message
    if ($expired) { break }
}
Write-Log ($summary -join "; ")

if ($expired) {
    Set-Content -Path $markerFile -Value ("session expired at " + (Get-Date -Format "yyyy-MM-dd HH:mm:ss")) -Encoding UTF8
    Write-Log "SESSION_EXPIRED -> need manual renewal (renew-session.cmd), no popup"
    exit 2
}

if (Test-Path $markerFile) { Remove-Item $markerFile -Force; Write-Log "session restored, marker cleared" }
exit 0
