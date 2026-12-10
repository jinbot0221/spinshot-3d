@echo off
setlocal EnableExtensions
REM One-click setup for LASTORE SpinShot 3D on Windows 11 with Docker Desktop.
REM The API binds only to 127.0.0.1:8006. Do NOT enable port forwarding.
cd /d "%~dp0"
echo [SpinShot] Checking Docker Desktop...
where docker >nul 2>nul
if errorlevel 1 (
  echo [ERROR] Docker command missing. Install/open Docker Desktop, then reopen this script.
  exit /b 1
)
docker info >nul 2>nul
if errorlevel 1 (
  echo [ERROR] Docker engine not running. Open Docker Desktop and check Engine Running.
  exit /b 1
)
REM Generate a random 256-bit API token ONLY on first boot; never include it in ZIP.
if not exist ".env" (
  echo [SpinShot] First boot: creating local .env and a random access token...
  powershell.exe -NoProfile -Command "$b=New-Object byte[] 32; $rng=[Security.Cryptography.RandomNumberGenerator]::Create(); try {$rng.GetBytes($b)} finally {$rng.Dispose()}; $key=[BitConverter]::ToString($b).Replace('-','').ToLowerInvariant(); @('SPINSHOT_API_TOKEN='+$key,'SPINSHOT_MIN_DRAFT_PHOTOS=20','SPINSHOT_MIN_FINAL_PHOTOS=40','SPINSHOT_RECON_COMMAND=') | Set-Content -Path '.env' -Encoding Ascii"
  if errorlevel 1 (
    echo [ERROR] Could not generate a token with Windows PowerShell.
    exit /b 1
  )
)
REM Refuse to start if a copied template token is still present.
findstr /C:"CHANGE_TO_A_RANDOM_SECRET" ".env" >nul 2>nul
if not errorlevel 1 (
  echo [ERROR] You are using a placeholder token. Replace it in server\.env.
  exit /b 1
)
if not exist "compose.yaml" (
  echo [ERROR] compose.yaml missing. Use the complete source ZIP.
  exit /b 1
)
echo [SpinShot] Validating Compose configuration...
docker compose --env-file .env config -q
if errorlevel 1 (
  echo [ERROR] Invalid Docker Compose configuration. Check server\.env.
  exit /b 1
)
echo [SpinShot] Building and launching API + worker...
docker compose --env-file .env up -d --build
if errorlevel 1 (
  echo [ERROR] Build/start failed. Check Docker Desktop or run docker compose logs.
  exit /b 1
)
echo.
docker compose ps
echo.
echo [SpinShot] Checking localhost API... (first startup may take a moment)
curl.exe --max-time 10 http://127.0.0.1:8006/health
echo.
echo [NOTE] External Android: run START_ALL_QUICK.bat, then enter temporary HTTPS URL and token.
echo [NOTE] See docs\QUICK_START_WINDOWS.md. Never send your .env to someone.
exit /b 0
