@echo off
setlocal EnableExtensions
REM Stops external tunnel AND internal API/worker. Does NOT delete the DB/photos.
cd /d "%~dp0server"
if not exist ".env" (
  echo No local .env found; server has probably never started.
  pause
  exit /b 1
)
docker compose --env-file .env -f compose.yaml -f compose.quick-tunnel.yaml stop
if errorlevel 1 echo [ERROR] Docker stop failed. Check Docker Desktop.
if exist runtime\quick-tunnel-url.txt del /q runtime\quick-tunnel-url.txt
pause
