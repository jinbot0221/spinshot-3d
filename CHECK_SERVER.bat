@echo off
cd /d "%~dp0server"
docker compose ps
echo.
curl.exe --max-time 10 http://127.0.0.1:8006/health
echo.
pause
