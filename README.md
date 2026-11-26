# 라스토어 Spinshot 3D

리퍼브 상품별로 촬영 원본을 관리하고, 사내 서버에서 다운로드 가능한 이미지와 3D 결과를 만드는 Android 앱입니다. 기존 재고 앱과 독립적으로 운영합니다. 360도 결과는 실제 촬영 프레임으로 표시하고, COLMAP으로 복원한 표면만 3D 모델로 표시합니다.

## 구성

| 경로 | 구성 |
| --- | --- |
| [android](android) | Kotlin, Compose Material 3, CameraX, ML Kit, Room, WorkManager, Retrofit/OkHttp |
| [server](server) | .NET 10 LTS Web API, EF Core 10, PostgreSQL, 작업 처리 서비스 |
| [worker](worker) | Python 3.12, OpenCV, Pillow, FFmpeg, COLMAP, Blender |
| [viewer](viewer) | 결과 폴더 및 ZIP에 포함되는 HTML 뷰어, model-viewer |
| [admin](admin) | React + TypeScript 관리자 웹 |
| [tests](tests) | 처리기와 HTTPS API 통합 스모크 테스트 |

## 설치 및 Windows 서버 실행

[Microsoft .NET 10 다운로드](https://dotnet.microsoft.com/download/dotnet/10.0)에서 Windows Server용 SDK를 설치합니다. SDK와 런타임은 최신 .NET 10 서비스 패치를 사용합니다. 대상 Windows Server 버전은 [공식 지원 OS 목록](https://github.com/dotnet/core/blob/main/release-notes/10.0/supported-os.md)에서 확인할 수 있습니다. 기존 설치를 업그레이드할 때는 PostgreSQL과 `DataRoot`를 백업하고, 기존 운영 설정과 경로를 사용해 새 게시본을 실행합니다.

1. Windows Server에 .NET 10 LTS SDK, PostgreSQL, Python 3.12, Node.js 22.12 이상, FFmpeg 및 FFprobe를 설치합니다. 사내 DNS 이름에 유효하고 Android 단말과 브라우저가 신뢰하는 HTTPS 인증서(PFX)를 준비합니다.
2. PostgreSQL에 로그인 가능한 전용 계정과 그 계정이 소유한 빈 `spinshot` 데이터베이스를 만듭니다. 처음 실행하면 EF Core가 스키마를 생성합니다. 초기 버전은 단일 API 프로세스를 전제로 하며 스키마 변경 배포에는 별도의 마이그레이션이 필요합니다.
3. PowerShell에서 저장소 루트로 이동해 처리기와 관리자 웹을 준비합니다.

   ```powershell
   py -3.12 -m venv .venv
   .\.venv\Scripts\python.exe -m pip install -r worker\requirements.txt
   npm --prefix admin ci
   npm --prefix admin run build
   dotnet build server
   ```

4. 직원별 12자 이상 비밀번호를 정하고 다음 명령에 표준 입력으로 제공하여 해시를 생성합니다. `server/appsettings.example.json`을 참고해 `server/appsettings.Production.json`을 구성합니다. 운영 계정의 해시, DB 암호 및 인증서 암호가 있는 설정 파일에는 서비스 계정과 관리자만 접근하게 합니다. 환경 변수로도 주입할 수 있습니다. 예를 들어 DB 연결 문자열은 `ConnectionStrings__Spinshot`입니다.

   ```powershell
   dotnet run --project server -- hash-password
   ```

5. `DataRoot`에 서비스 계정 전용 폴더를 만들고 `admin/dist`의 내용을 그 아래 `admin`에 복사합니다. 관리자 UI와 API가 같은 HTTPS 출처를 사용합니다. 소스 설치 시 워커와 뷰어 템플릿 및 `admin/node_modules/@google/model-viewer` 경로를 유지합니다.
6. 운영 서비스는 아래처럼 게시한 DLL을 시작하도록 Windows 작업 스케줄러 또는 사내 서비스 관리 도구에 등록합니다. 운영 설정 파일은 게시 디렉터리에 배치합니다. 부팅 시 시작, 오류 시 재시작을 지정하고, 작업 디렉터리를 게시 디렉터리로 설정합니다. 외부 연결은 사내망에서 HTTPS 포트만 허용합니다.

   ```powershell
   dotnet publish server -c Release -o D:\Spinshot\service
   Set-Location D:\Spinshot\service
   $env:ASPNETCORE_ENVIRONMENT = "Production"
   dotnet .\Spinshot.dll
   ```

7. HTTPS에서 `/health`가 200으로 응답하는지 확인합니다. 브라우저에서 서버 주소를 열어 관리자 계정으로 로그인하고, Android 앱에도 같은 서버 주소를 입력합니다.

### 데이터와 복구

- PostgreSQL은 프로젝트, 사진 메타데이터, 하자, 작업 상태 및 결과 버전을 저장합니다. 동일 바코드 상품에도 별도 관리번호가 발급됩니다. 직원은 자신의 프로젝트를 보고, 관리자는 전체 프로젝트를 검토할 수 있습니다.
- `DataRoot/originals`에는 원본 바이트를, `DataRoot/jobs/<job-id>/output`에는 각 버전 결과를 저장합니다. 실행 중 중단된 작업은 API 시작 시 다시 대기열에 들어갑니다. 전체 백업에는 DB, 원본, 결과 및 `DataRoot/keys`가 필요합니다.
- 앱은 완료한 촬영 컷과 선택 프로젝트를 로컬에 저장합니다. 업로드는 파일별 서버 오프셋을 확인한 후 최대 1 MiB 단위로 다시 시작합니다. 같은 상품을 다시 촬영한 경우 새 사진 ID가 생성되고, 새 작업이 별도 버전으로 남습니다.
- 배경 보정은 이미지 테두리와 연결된 밝은 중립색을 대상으로 합니다. 무광 촬영 배경을 사용하고 상품과 배경을 분리해 촬영합니다. 밝은 제품 가장자리와 반사부는 보정 전후를 확인합니다. 가격표는 사용자가 지정한 범위에서만 보간합니다. 제품 사양·인증 라벨과 흠집을 선택 영역에서 제외합니다. 승인 검수와 자동 전경·배경 분할은 구현되어 있지 않습니다.

## Android APK

JDK 17 이상, Android SDK 35, Build Tools 35.0.0, Gradle 8.11.1을 설치합니다. Android Studio에서 `android`를 프로젝트로 열거나 `ANDROID_HOME`을 설정한 후 다음 명령을 실행합니다.

```powershell
Set-Location android
gradle :app:assembleDebug
```

APK는 `android/app/build/outputs/apk/debug/app-debug.apk`에 생성됩니다. 사내 배포용 APK에는 조직의 서명 키를 사용합니다. 촬영은 후면 카메라가 있는 Android 8.0 이상 기기에서 검사합니다. 세로 방향을 고정하고 상품 주변을 일정한 간격으로 이동합니다. 3D 모드는 중간·높음·낮음 총 3개 높이에서 각각 24장의 겹치는 사진을 사용합니다. 촬영 시점의 품질 경고는 기본 밝기·해상도·초점 지표입니다.

## 3D 복원 환경

- CUDA를 지원하는 NVIDIA GPU와 드라이버를 설치하고, CUDA 지원 Windows COLMAP 배포판 및 Blender 4.3 이상을 설치합니다. 서비스 계정의 `PATH`에서 `colmap`, `blender`, `ffmpeg`를 실행할 수 있어야 합니다. Windows 배포판에서 실행 파일이 하위 폴더에 있으면 서비스 계정의 `SPINSHOT_COLMAP`에 실제 `colmap.exe` 절대 경로를 설정합니다.
- 3D 작업은 원본 72장으로 COLMAP 특징점·매칭·카메라 추정, 밀집 스테레오, 융합 및 Poisson 메싱을 수행합니다. Blender는 표면을 최대 약 15만 폴리곤으로 줄여 GLB를 생성합니다. 텍스처 베이킹은 적용되어 있지 않으며 메시에 있는 버텍스 색상을 사용합니다.
- 피사체 주위에서 촬영하면서 객체와 배경은 정지시킵니다. 유광·무늬 없는 상품은 복원 실패 가능성이 있습니다. 복원 실패는 작업내역에 표시됩니다.
- 360도 결과에서 MP4·GIF를 생성합니다. ZIP에는 결과 이미지, 해당하는 동영상 또는 GLB, 그리고 HTML 뷰어가 담깁니다. 360도 뷰어는 압축을 풀어 HTML을 열 수 있습니다. 3D 뷰어의 로컬 JS 모듈은 HTTP로 제공해야 합니다. 압축을 푼 디렉터리에서 `python -m http.server --bind 127.0.0.1`로 개인 기기에서 열거나, 인증된 사내 관리자 화면에서 뷰어를 엽니다.

## 테스트 재현

```powershell
dotnet build server
npm --prefix admin run build
.\.venv\Scripts\python.exe tests\worker_smoke.py
$env:SPINSHOT_TEST_CONNECTION = "Host=localhost;Database=spinshot_test;Username=spinshot;Password=<test password>"
.\.venv\Scripts\python.exe tests\api_smoke.py
```

API 스모크 테스트에는 OpenSSL 명령과 비어 있는 테스트 전용 PostgreSQL 데이터베이스가 필요합니다. 실행 시 테스트 계정과 상품을 만들고 포트 55443에서 일회용 HTTPS 서버를 재시작합니다.

검증 범위와 실제 결과는 [VALIDATION.md](VALIDATION.md)에 기록했습니다.
