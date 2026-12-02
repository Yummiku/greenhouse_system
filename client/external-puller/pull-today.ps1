param(
    [Parameter(Mandatory=$true)][string]$ConfigDirectory,
    [Parameter(Mandatory=$true)][string]$ClassesDirectory,
    [Parameter(Mandatory=$true)][string]$JsonJar,
    [string]$Java = 'java',
    [int]$MaxRows = 100000
)
# One scheduled run; never reads browser profiles or solves CAPTCHAs.
# Keep *.local.json, Cookie and collector-key files outside shared source.
$ErrorActionPreference = 'Stop'
$configRoot = (Resolve-Path -LiteralPath $ConfigDirectory).Path
$classesRoot = (Resolve-Path -LiteralPath $ClassesDirectory).Path
$jsonLibrary = (Resolve-Path -LiteralPath $JsonJar).Path
$statusPath = Join-Path $configRoot 'external-pull-status.json'
$lockPath = Join-Path $configRoot 'external-pull.lock'
$lockHandle = $null
try { $lockHandle = [IO.File]::Open($lockPath,[IO.FileMode]::OpenOrCreate,[IO.FileAccess]::ReadWrite,[IO.FileShare]::None) }
catch { Write-Output 'Another external pull is running; skipped.'; exit 1 }
try {
    $configs = @(Get-ChildItem -LiteralPath $configRoot -Filter 'external-fetch*.local.json' -File)
    if ($configs.Count -eq 0) { throw 'No external-fetch*.local.json configurations were found.' }
    $previous = @{}
    if (Test-Path -LiteralPath $statusPath) {
        foreach ($entry in @(Get-Content -LiteralPath $statusPath -Raw -Encoding UTF8 | ConvertFrom-Json)) {
            $previous[$entry.configuration] = $entry
        }
    }
    $results = @()
    $overall = 0
    foreach ($config in $configs) {
        $old = $previous[$config.Name]
        $lastSuccess = if ($null -ne $old) { $old.last_success } else { $null }
        # ConvertFrom-Json may materialize ISO timestamps as DateTime. Keep the
        # original round-trip format instead of reserializing with lost digits.
        if ($lastSuccess -is [datetime] -or $lastSuccess -is [datetimeoffset]) {
            $lastSuccess = $lastSuccess.ToString('o')
        }
        $lines = @(& $Java -cp "$classesRoot;$jsonLibrary" greenhouse.environment.external.ExternalSamplePuller --config $config.FullName --repeat $MaxRows 2>&1)
        $code = $LASTEXITCODE
        $summary = @($lines | Where-Object { "$_" -match '^RESULT ' } | Select-Object -Last 1)
        $result = if ($code -eq 0) { 'OK' } elseif ($code -eq 3) { 'AUTH_REQUIRED' } elseif ($code -eq 2) { 'PARTIAL_REJECTED' } else { 'FAILED' }
        if ($code -eq 0) { $lastSuccess = (Get-Date).ToString('o') } else { $overall = 1 }
        $accepted = $null; $duplicated = $null; $rejected = $null
        if ($summary.Count -gt 0 -and "$($summary[0])" -match 'accepted=(\d+) duplicated=(\d+) rejected=(\d+)') {
            $accepted = [long]$Matches[1]; $duplicated = [long]$Matches[2]; $rejected = [long]$Matches[3]
        }
        $results += [pscustomobject]@{
            configuration=$config.Name; attempted_at=(Get-Date).ToString('o'); last_success=$lastSuccess
            status=$result; exit_code=$code; accepted=$accepted; duplicated=$duplicated; rejected=$rejected
        }
        # No credentials, responses or source request headers in status output.
        Write-Output "$($config.Name): $result accepted=$accepted duplicated=$duplicated rejected=$rejected"
    }
    $temporaryStatus = Join-Path $configRoot 'external-pull-status.tmp'
    ConvertTo-Json -InputObject @($results) -Depth 4 | Set-Content -LiteralPath $temporaryStatus -Encoding UTF8
    Move-Item -LiteralPath $temporaryStatus -Destination $statusPath -Force
    exit $overall
} finally {
    if ($null -ne $lockHandle) { $lockHandle.Dispose() }
}
