@echo off
REM Compile the actual SpinShot3D Android APK in Android Studio SDK environment.
REM Must be launched from CMD on a Windows machine with JDK 17 and Android SDK 37.
cd /d "%~dp0"
call gradlew.bat :app:assembleDebug --stacktrace
if errorlevel 1 (
  echo.
  echo [FAILED] APK build did not finish. Check the error output above.
  exit /b 1
)
if exist "app\build\outputs\apk\debug\app-debug.apk" (
  echo.
  echo [OK] Actual APK file was created:
  echo %CD%\app\build\outputs\apk\debug\app-debug.apk
) else (
  echo [FAILED] Gradle reported success but APK was not found.
  exit /b 1
)
