@echo off
setlocal EnableExtensions
REM Query cloudflared container logs. Never read or print API secret.
cd /d "%~dp0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\Get-QuickTunnelUrl.ps1" -ServerDir "%~dp0server" -SaveFile "%~dp0server\runtime\quick-tunnel-url.txt"
if errorlevel 1 echo [NOTE] The tunnel may be starting or offline. See CHECK_QUICK.bat.
pause
