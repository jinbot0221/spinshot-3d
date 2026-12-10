@echo off
REM Double click this file AFTER starting Docker Desktop on Windows.
cd /d "%~dp0"
call "server\START_EASY.bat"
echo.
echo If an error appeared above, read docs\QUICK_START_WINDOWS.md.
pause
