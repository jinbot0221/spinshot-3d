@echo off
REM Only on your private Windows server; never send the token by messenger.
cd /d "%~dp0"
if not exist "server\.env" (
  echo Please run START_SERVER.bat once first.
  pause
  exit /b 1
)
echo Opening local .env. Copy ONLY the value after SPINSHOT_API_TOKEN= into Android settings.
echo NEVER send this file to other people or a public GitHub repository.
notepad.exe "server\.env"
