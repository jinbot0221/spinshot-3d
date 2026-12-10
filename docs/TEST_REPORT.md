# LASTORE SpinShot 3D v1.3 빌드 및 테스트 보고서

검증 대상은 사용자가 첨부한 v1.3 ZIP입니다. Android의 Kotlin·Compose·CameraX·Room·WorkManager 구조와 Windows의 API/worker Compose 파일, 루프백 포트, Cloudflare Quick Tunnel 오버레이를 유지했습니다.

## 수정 사항

- 촬영이 끝나기 전에 화면이나 사진 분류가 바뀌어도 요청 당시의 작업 ID와 사진 분류로 JPEG를 등록합니다. CameraX 연결 예외는 화면에 표시합니다.
- 아직 서버에 접수되지 않은 생성 요청을 후속 요청이 덮어쓰지 않게 했습니다. 서버가 요청을 저장한 뒤 응답이 유실되면 같은 요청 UUID가 이미 있는지 조회해 처리를 이어갑니다. 동기화에 실패한 작업이 있어도 나머지 작업의 전송을 시도합니다.
- Gradle 배포 파일의 공식 SHA-256을 고정하고 GitHub Actions의 SDK 패키지 ID를 실제 배포 이름인 `platforms;android-37.1`으로 맞췄습니다.

## Android Debug APK

- 실행 명령은 `android/`의 `./gradlew :app:assembleDebug --no-daemon --max-workers=4`입니다. JDK 21.0.13.1, Gradle 9.6.0, AGP 9.5.0 및 SDK 37.1로 빌드가 성공했습니다.
- `apksigner`에서 Android Debug 인증서의 APK 서명 v2를 검증했고 ZIP 정렬 검사도 통과했습니다. 패키지는 `kr.lastore.spinshot.debug`, 버전은 `1.3.0-debug`입니다. 최소 Android 10(API 29), 대상 API 35입니다.
- APK SHA-256은 `6ae1fce88509cd5fbbb1bb7e4acdf7c75937e9261172096b8a8feab5ecc324ec`입니다.
- 빌드에 Compose 비밀번호 입력 API의 사용 중단 경고와 일부 네이티브 라이브러리의 디버그 심벌 유지 안내가 남아 있습니다. 빌드와 서명 확인을 완료했습니다.
- Android 10 이상 휴대폰에서 APK를 열어 설치하거나 USB 디버깅이 활성화된 개발 기기에서 `adb install -r LASTORE_SpinShot3D_v1.3-debug.apk`를 실행할 수 있습니다. 이번 검증에서는 APK 패키징과 서명까지 확인했습니다.

## 서버 및 규칙 검증

- Kotlin 규칙 스모크 검사 35개 통과.
- Python 테스트 23개 통과. API 인증, 업로드 재시도, 스냅샷, 결과 파일, GLB 픽스처 처리 및 Compose/Quick Tunnel 설정을 포함합니다.
- Linux Docker에서 API 및 워커를 기동했습니다. Cloud 빌드에서만 신뢰된 프록시 CA를 BuildKit secret으로 공급했습니다. 배포용 Dockerfile은 원본 그대로입니다.
- 실제 TLS 연결을 맺는 로컬 역방향 프록시에서 합성 JPEG 40장을 전송했습니다. 인증 없는 요청 거부, 중복 업로드 및 생성 요청 재시도, 원본 바이트 보존, 20장 초안과 40장 최종의 고정 버전, 내려받은 JPG 15개의 파일 저장 및 500×500 디코딩을 검증했습니다. API·워커 컨테이너 재시작 후에도 원본 목록, 버전 및 JPG 다운로드가 유지됐습니다.
- Cloudflare Quick Tunnel API로 향하는 Cloud 프록시 연결은 HTTP 403으로 거부됐습니다. 회사 Windows 서버의 실행 중인 임시 URL과 테스트 단말도 이 작업 환경에는 제공되지 않았습니다. 회사 서버의 모바일 데이터 접근, CameraX 실기 촬영, WorkManager의 실기 재전송, Android 다운로드 폴더 저장은 현장 검증 범위로 남습니다.

### 실기기 검증 절차

1. Windows에서 기존 `START_ALL_QUICK.bat`으로 테스트 서버를 시작합니다. 휴대폰 모바일 데이터로 임시 주소의 `/health`와 앱의 서버 연결·인증을 확인합니다. 앱 설정에는 루트 HTTPS 주소와 해당 서버의 테스트 토큰을 입력합니다.
2. 시험 상품을 등록하고 CameraX로 20장을 촬영합니다. 초안을 요청한 뒤 각도 사진을 포함해 40장까지 촬영해 최종을 요청합니다. 중간에 연결을 끊었다 복구해 재전송 후 서버 사진 수와 초안·최종 버전을 각각 확인합니다.
3. 앱에서 서버 결과 JPG를 선택해 저장하고 `Download/SpinShot3D`에서 다시 엽니다. 엔진 미연결 서버에서는 JPG와 부분 완료 상태가 예상됩니다.

## 실제 GLB 복원 구현 계획

1. 기존 `SPINSHOT_RECON_COMMAND`의 `--input`, `--output`, `--quality` 계약을 구현하는 독립 실행 파일을 GPU 워커에 추가합니다. Windows Docker Desktop의 WSL2에서 NVIDIA GPU와 컨테이너 접근을 확인하고, 기존 CPU 워커를 기본으로 유지합니다.
2. COLMAP으로 카메라 위치를 추정하고 밀집 스테레오 및 융합을 수행합니다. 표면 메시를 생성한 뒤 원본 사진으로 UV 텍스처를 베이크하고, Android 뷰어 호환을 위해 삼각형 메시, 적용된 노드 변환, 내장 PNG/JPEG를 사용하는 GLB 2.0으로 내보냅니다.
3. 초안과 최종에 별도 해상도·면 수 한도를 두고, 원본을 유지하면서 임시 결과에 기록합니다. 유효성 검사 통과 후에만 공개하고, 정합 실패·VRAM 부족·시간 초과 시 원인과 기존 JPG를 보존합니다. 생성된 실제 모델로 최종 GIF를 렌더링합니다.
4. 무광·무늬·광택 제품별 40~60장으로 처리 시간, 표면 누락, 라벨·흠집 보존 및 Android의 회전·확대·텍스처 표시를 검사합니다. 현재 자동 테스트의 합성 GLB는 파일 처리 검증용입니다. 실상품 다중 시점 복원 결과는 아직 없습니다.
