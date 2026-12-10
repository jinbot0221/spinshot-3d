@echo off
REM LASTORE SpinShot3D: This script executes ONLY on the Windows host when manually invoked.
REM Do not run it until .env contains a randomly generated strong token.
cd /d "%~dp0"
if not exist ".env" (
  echo [STOP] .env file missing. Copy .env.example to .env then enter your strong token.
  echo See docs\WINDOWS_DOCKER_SETUP_CMD.md for exact commands.
  exit /b 1
)
where docker >nul 2>nul
if errorlevel 1 (
  echo [STOP] Docker is not in PATH. Open Docker Desktop and use a new CMD.
  exit /b 1
)
docker compose --env-file .env config >nul
if errorlevel 1 (
  echo [STOP] compose configuration invalid. Check .env and compose.yaml.
  exit /b 1
)
docker compose --env-file .env up -d --build
if errorlevel 1 (
  echo [STOP] Docker container build or start failed. See logs in CMD.
  exit /b 1
)
docker compose ps
echo.
echo [INFO] Check local API: curl.exe http://127.0.0.1:8006/health
echo [INFO] Tailscale Serve setup must be completed separately (staff only).
