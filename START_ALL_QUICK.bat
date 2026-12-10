@echo off
setlocal EnableExtensions
REM 1) Double-click AFTER Docker Desktop is running.
REM 2) Creates server\.env secret on first run, starts API and worker.
REM 3) Starts a PUBLIC Cloudflare Quick Tunnel to private Docker api:8000.
REM 4) Does not require Tailscale, a domain, port forwarding or an employee VPN.
cd /d "%~dp0"
echo ===============================================================
echo  LASTORE SPINSHOT 3D - START DOCKER AND QUICK TUNNEL (TEST ONLY)
echo ===============================================================
echo.
call "server\START_EASY.bat"
if errorlevel 1 (
  echo [ERROR] Docker API startup failed. Check Docker Desktop and console.
  pause
  exit /b 1
)
echo.
echo [WARNING] This Quick Tunnel has a PUBLIC INTERNET address.
echo [WARNING] Anyone knowing the URL can reach /health or attempt the API.
echo [WARNING] Use TEST photos only. Keep the strong API token secret.
echo [WARNING] Do not use this as a permanent employee production server.
choice /C YN /N /M "Start temporary external access now? [Y/N] "
if errorlevel 2 (
  echo Docker server remains online locally. External tunnel NOT started.
  pause
  exit /b 0
)
cd /d "%~dp0server"
echo.
echo [SpinShot] Starting Cloudflare Quick Tunnel container...
docker compose --env-file .env -f compose.yaml -f compose.quick-tunnel.yaml up -d cloudflared
if errorlevel 1 (
  echo [ERROR] Tunnel start failed. Check docker compose logs cloudflared.
  pause
  exit /b 1
)
echo.
echo [SpinShot] Looking for the temporary https://*.trycloudflare.com URL...
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\Get-QuickTunnelUrl.ps1" -ServerDir "%~dp0server" -SaveFile "%~dp0server\runtime\quick-tunnel-url.txt"
if errorlevel 1 (
  echo [NOTE] URL is not shown yet. Double-click SHOW_QUICK_URL.bat again.
  echo [NOTE] Check Docker logs for cloudflared if it stays missing.
)
echo.
echo NEXT: Open SpinShot Android app - Settings - set HTTPS URL and API token.
echo Quick Tunnel may change URL when restarted. To stop use STOP_QUICK.bat.
echo ==================================================================
pause
