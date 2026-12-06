# Verify a protected read before replacing the shared cookie; never save passwords.
param([string]$ProjectRoot = '', [string]$Java = 'java.exe', [switch]$NoOpen)
$ErrorActionPreference = 'Stop'
if (!$ProjectRoot) { $ProjectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path }
$tools = Join-Path $ProjectRoot 'client\external-puller'
$config = Join-Path $tools 'testfood-login.local.json'
if (!(Test-Path -LiteralPath $config)) { $config = Join-Path $tools 'external-fetch-temperature.local.json' }
& (Join-Path $tools 'login-testfood.ps1') -Config $config -ClassesDirectory (Join-Path $ProjectRoot 'web\WEB-INF\classes') -JsonJar (Join-Path $ProjectRoot 'web\WEB-INF\lib\json.jar') -Java $Java -NoOpen:$NoOpen
exit $LASTEXITCODE
