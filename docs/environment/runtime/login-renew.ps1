# 平台会话续期：程序自己请求登录，拿到新的 JSESSIONID 写回会话文件。
#
# 老师要求的思路即此：先请求登录取得会话，后续数据请求沿用同一会话。
#
# 两种用法：
#   1) 一次跑完（会弹图片并提示输入验证码）：
#        pwsh -File login-renew.ps1
#   2) 分两步（适合脚本/远程协助）：
#        pwsh -File login-renew.ps1 -Stage captcha
#        pwsh -File login-renew.ps1 -Stage login -SessionId <上一步输出的会话> -Code <验证码>
#
# 成功后写入 platform-cookie.txt，下一次定时采集自动沿用。

param(
    [ValidateSet("all", "captcha", "login")]
    [string]$Stage = "all",
    [string]$SessionId = "",
    [string]$Code = "",
    [string]$AccountFile = "E:\agri_runtime\platform-account.txt",
    [string]$CookieFile = "E:\agri_runtime\platform-cookie.txt",
    [string]$CaptchaFile = "E:\agri_runtime\captcha.jpg",
    [string]$SidFile = "E:\agri_runtime\platform-sid.txt"
)

$ErrorActionPreference = "Continue"
$base = "http://testfood.cn:203"
$loginPage = "$base/agro_monitor/login.jsp"
$captchaUrl = "$base/agro_monitor/common/jsp/code.jsp"
$loginAction = "$base/agro_monitor/j_spring_security_check"
$ua = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/158.0.0.0"

function Get-Account {
    if (-not (Test-Path $AccountFile)) {
        Write-Host "缺少账号文件：$AccountFile（第一行账号，第二行密码，不要提交仓库）" -ForegroundColor Red
        exit 1
    }
    $lines = Get-Content $AccountFile -Encoding UTF8
    $user = $lines[0].Trim()
    $pass = if ($lines.Count -ge 2) { $lines[1].Trim() } else { "" }
    if (-not $user -or -not $pass) {
        Write-Host "账号文件内容不完整（第一行账号，第二行密码）" -ForegroundColor Red
        exit 1
    }
    return @($user, $pass)
}

function New-SessionWithCookie($sid) {
    $ws = New-Object Microsoft.PowerShell.Commands.WebRequestSession
    $c = New-Object System.Net.Cookie("JSESSIONID", $sid, "/agro_monitor", "testfood.cn")
    $ws.Cookies.Add($c)
    return $ws
}

function Invoke-CaptchaStage {
    # 1) 打开登录页，建立会话
    $ws = New-Object Microsoft.PowerShell.Commands.WebRequestSession
    $r0 = Invoke-WebRequest -Uri $loginPage -WebSession $ws -UseBasicParsing -TimeoutSec 20 -SkipHttpErrorCheck
    $sid = ""
    foreach ($cookie in $ws.Cookies.GetCookies([uri]$loginPage)) {
        if ($cookie.Name -eq "JSESSIONID") { $sid = $cookie.Value }
    }
    if (-not $sid) { Write-Host "登录页没有返回会话" -ForegroundColor Red; exit 1 }

    # 2) 取验证码图片（会话绑定）
    $img = Invoke-WebRequest -Uri $captchaUrl -WebSession $ws -UseBasicParsing -TimeoutSec 20 -SkipHttpErrorCheck
    [System.IO.File]::WriteAllBytes($CaptchaFile, $img.RawContentStream.ToArray())

    Set-Content -Path $SidFile -Value $sid -Encoding UTF8
    Write-Host "会话：$sid"
    Write-Host "验证码图片：$CaptchaFile"
    return $sid
}

function Invoke-LoginStage($sid, $user, $pass, $code) {
    $ws = New-SessionWithCookie $sid
    $body = @{ j_username = $user; j_password = $pass; checkCode = $code; remember = "on" }
    $resp = Invoke-WebRequest -Uri $loginAction -Method POST -Body $body -WebSession $ws `
        -Headers @{ Referer = $loginPage; Origin = $base; "User-Agent" = $ua } `
        -UseBasicParsing -TimeoutSec 20 -SkipHttpErrorCheck
    $finalUrl = ""
    try { $finalUrl = $resp.BaseResponse.RequestMessage.RequestUri.AbsoluteUri } catch { }
    Write-Host "登录后页面：$finalUrl"

    if ($finalUrl -match "login.jsp" -or $finalUrl -match "loginFailure") {
        $reason = if ($finalUrl -match "loginFailure=([^&]+)") { $Matches[1] } else { "未知" }
        Write-Host "登录失败（$reason）。codeError 表示验证码错误或已过期，重跑 -Stage captcha 换一张即可。" -ForegroundColor Red
        return $false
    }

    # 收集会话 Cookie，并补上登录信息
    $pairs = @{}
    foreach ($cookie in $ws.Cookies.GetCookies([uri]"$base/agro_monitor/")) { $pairs[$cookie.Name] = $cookie.Value }
    if (-not $pairs.ContainsKey("JSESSIONID")) { $pairs["JSESSIONID"] = $sid }
    $pairs["loginName"] = $user
    $pairs["loginPass"] = $pass
    $cookieText = ($pairs.GetEnumerator() | ForEach-Object { "$($_.Key)=$($_.Value)" }) -join "; "
    Set-Content -Path $CookieFile -Value $cookieText -Encoding UTF8
    Write-Host "续期成功，会话已写回：$CookieFile" -ForegroundColor Green
    # 续期成功后立即补采一次，把中断期间的数据补上（去重由采集入口保证）
    try {
        & pwsh -NoProfile -ExecutionPolicy Bypass -File (Join-Path (Split-Path $CookieFile) "pull-today.ps1") | Out-Null
        Write-Host "已立即执行一次补采。"
    } catch { }
    return $true
}

$account = Get-Account
$user = $account[0]
$pass = $account[1]

switch ($Stage) {
    "captcha" {
        Invoke-CaptchaStage | Out-Null
        exit 0
    }
    "login" {
        if (-not $SessionId) { $SessionId = (Get-Content $SidFile -Encoding UTF8).Trim() }
        if (-not $Code) {
            Start-Process $CaptchaFile | Out-Null
            $Code = (Read-Host "请输入图片中的 4 位验证码").Trim()
        }
        if (Invoke-LoginStage $SessionId $user $pass $Code) { exit 0 } else { exit 1 }
    }
    default {
        $sid = Invoke-CaptchaStage
        Start-Process $CaptchaFile | Out-Null
        $code = (Read-Host "请输入图片中的 4 位验证码").Trim()
        if (-not $code) { Write-Host "验证码为空，已取消" -ForegroundColor Red; exit 1 }
        if (Invoke-LoginStage $sid $user $pass $code) { exit 0 } else { exit 1 }
    }
}
