param(
    [Parameter(Mandatory=$true)][string]$Config,
    [Parameter(Mandatory=$true)][string]$ClassesDirectory,
    [Parameter(Mandatory=$true)][string]$JsonJar,
    [string]$Java = 'java',
    [switch]$NoOpen
)
$ErrorActionPreference = 'Stop'
$configFile = (Resolve-Path -LiteralPath $Config).Path
$classesRoot = (Resolve-Path -LiteralPath $ClassesDirectory).Path
$jsonLibrary = (Resolve-Path -LiteralPath $JsonJar).Path
$arguments = @('-cp', "$classesRoot;$jsonLibrary", 'greenhouse.environment.external.ExternalSessionLogin', '--config', $configFile)
if ($NoOpen) { $arguments += '--no-open' }
& $Java @arguments
exit $LASTEXITCODE
