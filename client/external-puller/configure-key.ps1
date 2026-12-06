param(
    [Parameter(Mandatory=$true)][string]$ProjectRoot,
    [string]$ConfigDirectory = ''
)
# Compatible with Windows PowerShell 5.1. No scheduled task registration.
$ErrorActionPreference = 'Stop'
if ([string]::IsNullOrWhiteSpace($ConfigDirectory)) {
    $ConfigDirectory = Split-Path -Parent $MyInvocation.MyCommand.Path
}
$project = (Resolve-Path -LiteralPath $ProjectRoot).Path
$configs = (Resolve-Path -LiteralPath $ConfigDirectory).Path
$propertiesFile = Join-Path $project 'web\WEB-INF\greenhouse.local.properties'
if (-not (Test-Path -LiteralPath $propertiesFile -PathType Leaf)) {
    throw 'Missing web/WEB-INF/greenhouse.local.properties. Keep the existing deployment configuration; do not create a replacement database configuration.'
}
$utf8 = New-Object System.Text.UTF8Encoding($false)
$original = [IO.File]::ReadAllText($propertiesFile, $utf8)
$pattern = '(?m)^[ \t]*greenhouse\.environment\.collectorKey[ \t]*[=:][ \t]*([^\r\n]*)'
$found = [regex]::Matches($original, $pattern)
if ($found.Count -gt 1) { throw 'Duplicate collectorKey entries; resolve the duplicates before continuing.' }
$key = $null
if ($env:GH_COLLECTOR_KEY) { $key = $env:GH_COLLECTOR_KEY.Trim() }
elseif ($found.Count -eq 1) { $key = $found[0].Groups[1].Value.Trim() }
if ([string]::IsNullOrWhiteSpace($key)) { $key = [guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N') }
if ($key.Contains("`n") -or $key.Contains("`r") -or $key.Contains('\')) {
    throw 'Existing key requires manual properties decoding; no files were changed.'
}
$replacement = 'greenhouse.environment.collectorKey=' + $key
if ($found.Count -eq 1) {
    $updated = $original.Substring(0,$found[0].Index) + $replacement + $original.Substring($found[0].Index+$found[0].Length)
} else {
    $updated = $original.TrimEnd("`r","`n") + "`r`n" + $replacement + "`r`n"
}
if ($updated -cne $original) {
    $backupDirectory = Join-Path $configs 'local-backups'
    [IO.Directory]::CreateDirectory($backupDirectory) | Out-Null
    $backup = Join-Path $backupDirectory ('greenhouse.local.properties.' + [guid]::NewGuid().ToString('N') + '.bak')
    [IO.File]::Copy($propertiesFile,$backup,$false)
    [IO.File]::WriteAllText($propertiesFile,$updated,$utf8)
}
[IO.File]::WriteAllText((Join-Path $configs 'collector-key.txt'),$key,$utf8)
Write-Output 'KEY_READY: local server properties and collector-key.txt agree; no key was printed.'
Write-Output 'Rebuild/redeploy the original Web artifact and restart Tomcat before uploading.'
Write-Output 'If Tomcat uses -Dgreenhouse.environment.collectorKey, ensure that override agrees with this local key.'
