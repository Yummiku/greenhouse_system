@echo off
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0login-renew.ps1" %*
exit /b %errorlevel%
