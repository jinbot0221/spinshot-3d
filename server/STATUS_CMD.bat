@echo off
REM Display private container status, recent logs and health response.
cd /d "%~dp0"
docker compose ps
docker compose logs --tail 25 api
docker compose logs --tail 25 worker
curl.exe http://127.0.0.1:8006/health
