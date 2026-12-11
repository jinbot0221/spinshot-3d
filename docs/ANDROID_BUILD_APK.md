# SpinShot 3D v1.3.4 — Android Studio에서 APK 생성 (Windows CMD)

> v1.3.4 Debug APK는 Cloud Linux의 JDK 21에서 빌드했습니다. [서명 정보와 실기기 검증 범위](TEST_REPORT.md)

## 1. 서버와 앱은 별도입니다

- Windows 회사 PC: Docker + FastAPI로 촬영 원본·결과를 받는 **서버**.
- Android APK: 휴대폰에 설치하는 **카메라 및 작업 앱**.
- Android APK 빌드는 회사 Windows 서버와 별개 컴퓨터(개발용 Windows PC, 지원되는 Mac 또는 CI)에서도 가능합니다. Docker Desktop 안에서 APK를 만들지 않습니다.

## 2. 준비

1. https://developer.android.com/studio 에서 Android Studio를 설치합니다.
2. Android Studio에서 `android/` 폴더를 **프로젝트 루트**로 엽니다. (`server/`가 아님)
3. Android Studio의 **SDK Manager**에서 `Android SDK Platform 37.1`과 Android SDK Build-Tools 37.0.0, 플랫폼 도구(ADB)를 준비합니다.
4. Android Studio의 Gradle JDK를 완전한 JDK 21로 설정합니다. Java 및 Kotlin 바이트코드 대상은 17입니다.
5. 인터넷이 연결된 환경에서 프로젝트 Gradle Sync를 실행합니다. 최초에 Gradle 9.6과 라이브러리를 다운로드합니다.
6. Windows CMD에서 아래 명령으로 빌드를 시도합니다. **경로는 실제 압축 해제 위치로 수정합니다.**

```cmd
cd /d C:\LASTORE\SpinShot3D\android
gradlew.bat --version
gradlew.bat :app:assembleDebug
```

성공하면 아래 경로에 APK가 생성됩니다.

```text
C:\LASTORE\SpinShot3D\android\app\build\outputs\apk\debug\app-debug.apk
```

배포 APK 파일명은 `LASTORE_SpinShot3D_v1.3.4-debug.apk`입니다.

## 3. Android 휴대폰 실기기 테스트

- Android 휴대폰의 `개발자 옵션 → USB 디버깅`을 켠 후 USB로 PC에 연결하고 휴대폰에서 디버깅 권한을 허용합니다.
- CMD에서 `adb devices` 실행하여 단말이 표시되는지 확인합니다. `adb`가 없으면 Android SDK 플랫폼 도구 경로를 설정하거나 Android Studio의 Terminal을 사용하세요.
- `adb install -r app\build\outputs\apk\debug\app-debug.apk`를 실행합니다.
- 또는 APK 파일을 휴대폰에 복사하여 파일 관리자에서 설치합니다. 출처를 알 수 없는 앱 설치 권한이 필요할 수 있습니다.
- 최소 Android 10(API29) 이상. 전화기마다 카메라 권한/저장 동작이 다르므로 실기 확인이 필요합니다.
- `Android Keystore`에 서버 토큰을 보관하며 앱 **설정**에서 회사 Cloudflare Quick Tunnel HTTPS 주소와 서버 `.env`의 API 토큰을 입력합니다. 임시 URL이 바뀔 때마다 주소를 다시 저장해야 합니다. 휴대폰 Tailscale/VPN은 필요하지 않습니다.

## 4. 빌드 오류가 생기면

먼저 아래 명령의 전체 출력으로 확인하세요.

```cmd
cd /d C:\LASTORE\SpinShot3D\android
gradlew.bat :app:assembleDebug --stacktrace
```

- `SDK location not found`: Android Studio SDK Manager에서 SDK 위치를 확인하고 `local.properties`에 예: `sdk.dir=C:\\Users\\사용자\\AppData\\Local\\Android\\Sdk`를 설정합니다. 이 파일은 Git에 포함하지 않습니다.
- `Failed to download Gradle`: 인터넷·프록시·방화벽 연결 확인.
- `Unsupported class file`: Android Studio Gradle JDK 버전 확인. Cloud 검증에서 사용한 Gradle JDK는 21입니다.
- `Could not find com.android.tools.build:gradle`: Google Maven/Gradle 저장소 접근 확인.
- `KSP`/Compose/Room 관련 컴파일 오류가 나오면 로그를 기준으로 의존성 호환을 수정해야 합니다. 검증한 조합은 아래 버전 표와 테스트 보고서를 참고하세요.
- `android/app/src/debug/AndroidManifest.xml`은 **개발용 에뮬레이터에서만** 특정 localhost HTTP 주소를 예외로 허용합니다. 일반 직원용 테스트 연결은 Cloudflare Quick Tunnel HTTPS URL을 사용하세요.

## 5. GitHub Actions 자동 APK 빌드(선택)

- 패키지에 `.github/workflows/android-debug-apk.yml` 예시를 포함합니다.
- GitHub에 사용자가 승인한 저장소를 만든 후 코드를 넣고 Actions를 활성화하면 SDK/Gradle이 마련된 클라우드 환경에서 APK 빌드가 가능합니다.
- 공개 저장소의 릴리스에서 결과 미리보기와 촬영 가이드 그림을 포함한 APK를 받을 수 있습니다. [SpinShot 3D v1.3.4 릴리스](https://github.com/jinbot0221/spinshot-3d/releases/tag/v1.3.4-quick-tunnel)
- `.env`, API 토큰, 상품 사진 등 내부 데이터를 GitHub 공개 저장소에 넣지 마세요.

## 6. 최신 Android 빌드 버전

- Android Gradle Plugin: `9.5.0`; Gradle: `9.6.0`; Android compileSdk `37.1`.
- Kotlin Compose Compiler Plugin: `2.4.21`; Compose BOM `2026.12.00`.
- CameraX 1.7.0, Room 2.8.5, WorkManager 2.12.0.
- 디버그 `applicationId`는 `kr.lastore.spinshot.debug`이고 버전은 `1.3.4-debug`(versionCode 17)입니다.

공식 참고: https://developer.android.com/build/releases/about-agp
