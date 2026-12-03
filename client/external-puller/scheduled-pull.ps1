param([Parameter(Mandatory=$true)][string]$ProjectRoot, [string]$Java = 'java.exe')
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath $ProjectRoot).Path
$tools = Join-Path $root 'client\external-puller'
$statusFile = Join-Path $tools 'scheduled-pull-status.json'
$logFile = Join-Path $tools 'scheduled-pull.log'
$marker = Join-Path $tools 'NEED_RELOGIN.txt'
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
    $start.Arguments = '/d /s /c ""'+$batch+'""'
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
    foreach ($line in ($text -split '\r?\n')) {
        if ($line -match '^RESULT accepted=(\d+) duplicated=(\d+) rejected=(\d+) status=(\w+)') {
            $accepted += [long]$Matches[1]; $duplicated += [long]$Matches[2]; $rejected += [long]$Matches[3]
            $summaries++; if ($Matches[4] -eq 'NO_DATA') { $noData++ }
        }
    }
    if ($text -match 'AUTH_REQUIRED') {
        $state = 'AUTH_REQUIRED'; $result = 1
        [IO.File]::WriteAllText($marker,'Normal login and CAPTCHA renewal required. '+$attempt,$utf8)
    } elseif ($nativeCode -eq 0 -and $summaries -eq 3 -and $rejected -eq 0) {
        if ($noData -gt 0) { $state = 'NO_DATA' } else { $state = 'OK'; $lastSuccess = (Get-Date).ToString('o') }
        $result = 0
        if ($state -eq 'OK' -and (Test-Path -LiteralPath $marker)) { Remove-Item -LiteralPath $marker }
    } else { $state = 'FAILED'; $result = 1 }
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
