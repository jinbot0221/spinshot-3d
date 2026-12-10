@echo off
REM Stop containers only; the persistent runtime folder is retained.
cd /d "%~dp0"
docker compose stop
