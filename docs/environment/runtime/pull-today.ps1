# Periodic pull of the external platform data (run by Task Scheduler).
# Behaviour required by the project:
#   1) reuse the logged-in session stored in platform-cookie.txt (program logs in separately);
#   2) when the session expires, report "need re-login" instead of "no data", and pop up the
#      renewal window once (not every run), then continue automatically after renewal;
#   3) backfill: start time comes from the newest row in the database, so gaps are filled;
#   4) everything is idempotent: duplicates are rejected by the ingest API.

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
# 数据库口令直接读部署副本的本机配置，避免再复制一份密钥
$propFile = "E:\apache-tomcat-10.1\webapps\greenhouse_system\WEB-INF\greenhouse.local.properties"
$dbPass = ""
if (Test-Path $propFile) {
    $m = Select-String -Path $propFile -Pattern "^greenhouse\.db\.password=(.+)$"
    if ($m) { $dbPass = $m.Matches[0].Groups[1].Value.Trim() }
}

function Write-Log($message) {
    $line = "[" + (Get-Date -Format "yyyy-MM-dd HH:mm:ss") + "] " + $message
    Add-Content -Path $logFile -Value $line -Encoding UTF8
}

# 采集前确保后端在跑：端口不通就先启动 Tomcat（隐藏窗口），最多等 60 秒。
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

if (-not (Ensure-Tomcat)) { exit 3 }
if (-not (Test-Path $cookieFile)) { Write-Log "missing platform-cookie.txt, skipped"; exit 1 }
$cookie = (Get-Content -Raw $cookieFile).Trim()
if ($cookie.Length -lt 20) { Write-Log "platform-cookie.txt is empty, skipped"; exit 1 }
$key = (Get-Content -Raw $keyFile).Trim()

# 补采起点：库里该指标最新一条采样时间往前推 10 分钟；没有则用当天 00:00
function Get-StartTime($metric) {
    $sql = "SELECT IFNULL(DATE_FORMAT(MAX(sample_time), '%Y-%m-%d %H:%i:%s'), '') FROM greenhouse_system.environment_sample WHERE source='real' AND metric_type='$metric';"
    $value = (& $mysql -h 127.0.0.1 -u root "-p$dbPass" -N -B -e $sql 2>$null | Out-String).Trim()
    $todayStart = (Get-Date).ToString("yyyy-MM-dd") + " 00:00:00"
    if (-not $value) { return $todayStart }
    $last = [datetime]::ParseExact($value, "yyyy-MM-dd HH:mm:ss", $null)
    $from = $last.AddMinutes(-10)
    if ($from -lt [datetime]::ParseExact($todayStart, "yyyy-MM-dd HH:mm:ss", $null)) { return $todayStart }
    return $from.ToString("yyyy-MM-dd HH:mm:ss")
}

$end = (Get-Date).ToString("yyyy-MM-dd") + " 23:59:59"

function New-Config($pk, $code, $metric, $unit, $valuePath, $startTime) {
    $json = @"
{
  "platform": "testfood-guzhen",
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
    "envirData.endTime": "$end",
    "envirData.envType": "1",
    "sEcho": "1",
    "iDisplayStart": "0",
    "iDisplayLength": "200",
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
  "batch_size": 200,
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

$spawnRenewWindow = $false
$expired = $false
$summary = @()
foreach ($job in $jobs) {
    $startTime = Get-StartTime $job.metric
    $cfgPath = Join-Path $run $job.file
    Set-Content -Path $cfgPath -Value (New-Config $job.pk $job.code $job.metric $job.unit $job.path $startTime) -Encoding UTF8
    $out = & $java "-Dfile.encoding=UTF-8" -cp "$classes;$jsonJar" greenhouse.environment.external.ExternalSamplePuller --config $cfgPath --repeat 200 2>&1
    $code = $LASTEXITCODE
    $text = ($out | Out-String)
    if ($code -eq 2 -or $text -match "session=expired") {
        $expired = $true
        $summary += ("{0}: session expired" -f $job.name)
        continue
    }
    if ($text -match "RESULT accepted=(\d+) duplicated=(\d+) rejected=(\d+)") {
        $summary += ("{0}: new={1} dup={2} rej={3}" -f $job.name, $Matches[1], $Matches[2], $Matches[3])
    } else {
        $short = ($text -replace "\s+", " ").Trim()
        if ($short.Length -gt 200) { $short = $short.Substring($short.Length - 200) }
        $summary += ("{0}: error -> {1}" -f $job.name, $short)
    }
}
Write-Log ($summary -join "; ")

if ($expired) {
    # 明确标记需要重新登录（不当作没有数据）；30 分钟内只弹一次续期窗口
    $needPopup = $true
    if (Test-Path $markerFile) {
        $age = (Get-Date) - (Get-Item $markerFile).LastWriteTime
        if ($age.TotalMinutes -lt 30) { $needPopup = $false }
    }
    Set-Content -Path $markerFile -Value ("session expired at " + (Get-Date -Format "yyyy-MM-dd HH:mm:ss")) -Encoding UTF8
    if ($spawnRenewWindow -and $needPopup -and (Test-Path $renewScript)) {
        Start-Process -FilePath "pwsh" -ArgumentList "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "`"$renewScript`"" | Out-Null
        Write-Log "SESSION_EXPIRED -> renewal window opened, waiting for captcha input"
    } else {
        Write-Log "SESSION_EXPIRED -> need manual renewal (renew-session.cmd), no popup"
    }
    exit 2
}

if (Test-Path $markerFile) { Remove-Item $markerFile -Force; Write-Log "session restored, marker cleared" }
exit 0
