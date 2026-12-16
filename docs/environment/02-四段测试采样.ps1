param(
    [long]$GreenhouseId = 1,
    [int]$DevicePk = 2,
    [string]$MetricType = 'air_temperature',
    [string]$BaseUrl = 'http://127.0.0.1:8080/greenhouse_system',
    [string]$Username = 'admin',
    [string]$Password = '',
    [double[]]$Values = @(20, 5, 4, 18),
    [string[]]$Labels = @('正常', '低温', '持续低温', '恢复'),
    [int]$StepSeconds = 60,
    [switch]$DryRun
)
# 02 三维低温报警处置：四段测试采样（唐昕煜）
# 正常 -> 低温 -> 持续低温 -> 恢复，采样时间依次递增，写入人工来源，走同一判定入口。
# 运行前：李慧颖已配好该设备的温度规则与控制动作；潘雨希已确认 device_pk 与 greenhouse_id 属于测试棚。
$ErrorActionPreference = 'Stop'

function Invoke-ApiJson {
    param([string]$Method, [string]$Url, [hashtable]$Body, $Session)
    $params = @{ Uri = $Url; Method = $Method; UseBasicParsing = $true; WebSession = $Session; ContentType = 'application/x-www-form-urlencoded;charset=UTF-8' }
    if ($Body) { $params.Body = $Body }
    try {
        $r = Invoke-WebRequest @params
        return ($r.Content | ConvertFrom-Json)
    } catch {
        $resp = $_.Exception.Response
        if ($resp) {
            $reader = New-Object System.IO.StreamReader($resp.GetResponseStream())
            $text = $reader.ReadToEnd()
            throw ("HTTP " + [int]$resp.StatusCode + " " + $text)
        }
        throw
    }
}

if ($Values.Count -ne 4) { throw 'Values 需要 4 个值：正常、低温、持续低温、恢复' }
if ($Labels.Count -ne 4) { $Labels = @('正常', '低温', '持续低温', '恢复') }

$now = Get-Date
$samples = @()
for ($i = 0; $i -lt 4; $i++) {
    $t = $now.AddSeconds(-$StepSeconds * (3 - $i))
    $samples += [pscustomobject]@{
        Label = $Labels[$i]
        Value = $Values[$i]
        Time = $t.ToString('yyyy-MM-dd HH:mm:ss')
    }
}

Write-Output ("目标：大棚 $GreenhouseId / 设备 $DevicePk / 指标 $MetricType / 地址 $BaseUrl")
$samples | ForEach-Object { Write-Output ("  {0}  {1}℃  {2}" -f $_.Label, $_.Value, $_.Time) }
if ($DryRun) { Write-Output 'DryRun：只打印，不写入'; exit 0 }
if (-not $Password) { throw '请用 -Password 传入登录密码（不传时不写入）' }

$session = New-Object Microsoft.PowerShell.Commands.WebRequestSession
$login = Invoke-ApiJson -Method POST -Url ($BaseUrl + '/user_center_servlet_action') -Body @{ username = $Username; password = $Password } -Session $session
Write-Output ('登录：' + $login.result_msg)

$results = @()
foreach ($s in $samples) {
    $body = @{
        greenhouse_id = $GreenhouseId
        device_pk = $DevicePk
        metric_type = $MetricType
        value = $s.Value
        sample_time = $s.Time
    }
    $r = Invoke-ApiJson -Method POST -Url ($BaseUrl + '/api/environment?action=create') -Body $body -Session $session
    if ($r.result_code -ne 0) { throw ("写入失败：" + $s.Label + " " + $r.result_msg) }
    $d = $r.data
    $results += [pscustomobject]@{
        Label = $s.Label
        Value = $s.Value
        Time = $s.Time
        SampleId = $d.id
        AlarmStatus = $d.alarm_status
        Registered = $d.alarm_registered
    }
    Write-Output ("{0}  样本 {1}  判定 {2}  登记 {3}" -f $s.Label, $d.id, $d.alarm_status, $d.alarm_registered)
}

$results | ConvertTo-Json | Out-File -FilePath (Join-Path $PSScriptRoot '四段测试采样结果.json') -Encoding UTF8
Write-Output ('结果已写：' + (Join-Path $PSScriptRoot '四段测试采样结果.json'))
