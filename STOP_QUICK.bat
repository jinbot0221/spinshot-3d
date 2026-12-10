@echo off
setlocal EnableExtensions
REM Stops ONLY public temporary access. API and worker remain running locally.
cd /d "%~dp0server"
docker compose --env-file .env -f compose.yaml -f compose.quick-tunnel.yaml stop cloudflared
if errorlevel 1 (
  echo [ERROR] Could not stop tunnel. Check Docker Desktop.
) else (
  echo [OK] External Quick Tunnel stopped. Local Docker API still running.
  if exist runtime\quick-tunnel-url.txt del /q runtime\quick-tunnel-url.txt
)
pause
