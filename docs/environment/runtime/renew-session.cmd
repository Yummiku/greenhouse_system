@echo off
chcp 65001 >nul
title platform session renew
"C:\Program Files\PowerShell\7\pwsh.exe" -NoProfile -ExecutionPolicy Bypass -File "%~dp0login-renew.ps1"
echo.
echo done. press any key to close.
pause >nul
