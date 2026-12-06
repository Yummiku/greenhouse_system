# Compatibility entry: share the deployed collector's lock, status and exit codes.
param([string]$ProjectRoot = '', [string]$Java = 'java.exe')
$ErrorActionPreference = 'Stop'
if (!$ProjectRoot) { $ProjectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..\..')).Path }
& (Join-Path $ProjectRoot 'client\external-puller\scheduled-pull.ps1') -ProjectRoot $ProjectRoot -Java $Java
exit $LASTEXITCODE
