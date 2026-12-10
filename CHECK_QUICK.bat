@echo off
setlocal EnableExtensions EnableDelayedExpansion
REM Check local server health and Cloudflare HTTPS address.
cd /d "%~dp0server"
echo [1] Docker services:
docker compose --env-file .env -f compose.yaml -f compose.quick-tunnel.yaml ps
echo.
echo [2] Local API health:
curl.exe --fail --max-time 10 http://127.0.0.1:8006/health
echo.
echo [3] Tunnel URL:
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\Get-QuickTunnelUrl.ps1" -ServerDir "%~dp0server" -SaveFile "%~dp0server\runtime\quick-tunnel-url.txt"
echo.
echo [4] Test temporary external HTTPS /health (no token required):
set "PUBLIC_URL="
if exist "%~dp0server\runtime\quick-tunnel-url.txt" (
  for /f "usebackq delims=" %%U in ("%~dp0server\runtime\quick-tunnel-url.txt") do set "PUBLIC_URL=%%U"
)
if defined PUBLIC_URL (
  curl.exe --fail --max-time 15 "!PUBLIC_URL!/health"
) else (
  echo No published URL saved yet; check cloudflared logs below.
)
echo.
echo [5] Last tunnel logs (no credentials):
docker compose --env-file .env -f compose.yaml -f compose.quick-tunnel.yaml logs --no-color --tail 25 cloudflared
pause
