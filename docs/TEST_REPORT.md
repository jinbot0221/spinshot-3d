# LASTORE SpinShot 3D v1.3.4 검증 기록

Cloud Linux에서 `:app:assembleDebug`를 통과했습니다. APK 패키지는 `kr.lastore.spinshot.debug`, 버전은 `1.3.4-debug`(versionCode 17), 최소 Android 10입니다. v2 서명과 ZIP 정렬을 검사했고 v1.3.3 APK와 서명 인증서가 일치했습니다. 두 가이드 PNG가 패키징된 뒤에도 원본 그림과 픽셀이 일치했습니다. APK SHA-256은 `040bfe749b82b4db123c60ac538c8f0d1e8a4e19508f00aaf2941b397362446b`입니다.

## 결과 화면과 촬영 그림

- 촬영 화면은 CameraX 미리보기와 구도 가이드를 표시합니다. 앱의 3D 초안과 최종 모델 뷰어는 흰색으로 화면을 채운 뒤 GLB 메시를 그립니다. GLB에 이미 복원된 표면은 모델의 일부로 표시됩니다.
- 3D 초안 화면은 `photo_preview.jpg`, 결과 검수 화면은 대표 JPG를 인증 경로로 읽어 표시합니다. 그림 안내는 **촬영 방법**에서 기본 높이와 위쪽 사선의 휴대폰 위치와 이동 경로를 보여 줍니다.
- 서버 테스트 28개를 통과했습니다. 모델을 실제 실행해 테스트 원본으로 초안과 최종 JPG를 각각 만들었고 배경 픽셀, 상품 영역 색상 및 원본 보존을 확인했습니다. v1.3.2 워커에서 만든 회전 GIF의 18개 프레임도 흰 배경을 확인했습니다.
- 로컬 HTTPS 프록시를 통해 인증, JPEG 업로드·재전송, 흰 배경 초안 JPG 다운로드를 확인했습니다.
- 실제 휴대폰에서 촬영 가이드의 표시와 GLB 회전, 회사 Cloudflare 주소를 경유하는 결과 JPG 로딩은 현장 검증 범위입니다.

---

# LASTORE SpinShot 3D v1.3.3 검증 기록

- Cloud Linux에서 `:app:assembleDebug`가 성공했습니다. `kr.lastore.spinshot.debug` 버전 `1.3.3-debug`(versionCode 16), 최소 Android 10(API 29)입니다. APK v2 서명과 ZIP 정렬을 검증했고 v1.3.2 배포본과 서명 인증서가 일치했습니다.
- APK의 SHA-256은 `5442578565bcaa77ca308e76c356777d0b6debaaaf9ac028cffe922165fa9017`입니다.
- Kotlin 규칙 39개를 검사했습니다. 10개 사진 분류에서 서로 다른 촬영 팁을 확인했고, 기본 높이에서는 겹치는 사진, 위쪽 사선에서는 30~45° 촬영을 안내합니다.
- Compose가 일반촬영과 연속촬영의 카메라 미리보기 위에 격자와 구도 프레임을 그립니다. CameraX는 별도로 원본 JPEG를 저장합니다. 구도 가이드 전환과 흰 배경 미리보기 위의 실제 표시는 Android 휴대폰 검증 범위입니다.

---

# LASTORE SpinShot 3D v1.3.2 검증 기록

## Android APK 및 기존 데이터

- Cloud Linux의 JDK 21, Gradle 9.6, SDK 37.1에서 `:app:assembleDebug`에 성공했습니다. 패키지는 `kr.lastore.spinshot.debug`, 버전은 `1.3.2-debug`(versionCode 15)입니다. 최소 Android 10(API 29)입니다.
- APK v2 서명, ZIP 정렬, v1.3.1 배포본과 동일한 서명 인증서를 확인했습니다. 네 가지 Android ABI의 ONNX Runtime 라이브러리와 U²-Net 배경 모델을 포함합니다.
- APK의 SHA-256은 `78634949d00210c4740540f1d99295920a20138316024e80e89708e64a63e71b`입니다.
- 이전 APK에서 추출한 데이터베이스 스키마로 Room 버전 1→2 마이그레이션 SQL을 검사했습니다. 기존 촬영, 작업 정보 및 생성 대기 요청을 유지했고 최신 Room 스키마와 일치했습니다.
- Kotlin 규칙 39개와 생성 화면 상태 전환 7개를 검사했습니다. 새 생성 요청의 전송, 서버 대기, 실제 생성 중과 완료가 각각 올바르게 표시됐습니다.

## Docker, 사진 및 삭제

- Linux Docker에서 v1.3.2 API·워커를 빌드했습니다. Python 테스트 28개가 통과했습니다. 인증, 이미 전송된 사진과 늦게 전송되는 사진의 제외, 이전 생성의 원본 보존, 상품 삭제의 재시도와 다른 상품 분리를 검사했습니다.
- 기존 SQLite에 새 테이블을 추가한 뒤 기존 작업·촬영·생성 기록이 유지됐습니다. v1.3과 v1.3.1 폴더에 업데이트 ZIP을 덮어써 `.env`와 `server/runtime`의 시험 데이터 보존을 확인했습니다. Quick Tunnel을 포함한 Compose 구성 검사도 통과했습니다.
- 서버 업데이트 ZIP의 SHA-256은 `87f7e98573b8329bd590815029551369ecd858224ba4f17292312b43766989f4`입니다.
- U²-Net 모델을 Linux에서 실제 실행해 합성 상품과 공개 상품 사진의 배경이 흰색으로 바뀌고 모델이 선택한 상품 영역이 유지되는 것을 확인했습니다. [AliceVision Monstree 데이터](https://github.com/alicevision/dataset_monstree)
- 로컬 TLS 역방향 프록시에서 토큰 인증, JPEG 두 장 업로드와 중복 전송, 원본 바이트 보존, 흰 배경 초안 JPG 다운로드와 상품 삭제를 확인했습니다.
- Linux Docker에서 다각도 합성 사진 40장을 최종 생성했습니다. 흰 배경 500×500 JPG, 내장 텍스처와 삼각형 59,994개를 담은 GLB(4,919,848바이트), 서로 다른 회전 프레임 18개의 500×500 GIF(407,223바이트)를 내려받아 열었습니다.
- 삭제한 촬영 사진이 새 생성에 포함되거나 늦은 재전송으로 돌아오는 것을 막았습니다. 결과 삭제 후 기존 원본 40장의 해시가 모두 일치했습니다. 상품 삭제를 두 번 요청해 해당 상품 폴더가 지워지고 다른 상품 원본이 보존되는 것도 확인했습니다.

## 현장 검증 범위

Android 실기에서 일반·연속촬영 중 흰 배경 미리보기의 반응 속도, 사진 선택 및 전체 삭제, 다운로드 폴더 저장을 확인해야 합니다. 기존 회사 Windows Docker와 실제 Cloudflare HTTPS를 경유하는 직원 휴대폰 연결도 현장 검증 범위입니다. [Windows 업데이트 안내](../server/reconstruction/README.md)

---

# LASTORE SpinShot 3D v1.3.1 검증 기록

## Android APK

- JDK 21, Gradle 9.6 및 Android SDK 37.1로 `:app:assembleDebug`를 통과했습니다.
- `kr.lastore.spinshot.debug` 버전 `1.3.1-debug`(versionCode 14)이며 최소 Android 10(API 29)입니다. APK 서명 및 ZIP 정렬을 검증했고 서명 인증서는 배포된 v1.3과 일치했습니다.
- APK의 SHA-256은 `a126cff11db9d0a4115f717f62e65f3a2fc929e29494bb3680df95956d3b0577`입니다.
- 앱은 일반촬영 한 장과 약 1초 간격의 연속촬영을 지원합니다. 직전 원본을 기록한 뒤 다음 촬영을 진행합니다. 촬영 화면을 벗어나거나 카메라 연결이 끊기면 연속촬영이 멈춥니다.
- GLB 파서의 JVM 검증에서 재구성으로 만든 59,977개 삼각형과 내장 텍스처를 읽었습니다. 휴대폰 실기의 카메라 및 OpenGL 검증은 남아 있습니다.

## 서버

- Python 통합·설정 테스트 25개와 Kotlin 규칙 검사 35개가 통과했습니다. 일부 파일 삭제 실패 후 재시도, 다른 결과 및 촬영 원본 보존, 완료 전 삭제 거부를 검증했습니다.
- Windows 서버 업데이트 ZIP을 기존 v1.3 프로젝트에 덮어쓰는 검증에서 기존 `.env`와 `server/runtime` 시험 데이터가 보존됐습니다. 기본 Compose와 Quick Tunnel 오버레이의 구성 검사도 통과했습니다.
- 실제 Windows Docker Desktop과 직원 휴대폰·Cloudflare 경유 연결은 이 환경에서 직접 검증할 수 없었습니다. [서버 업데이트 및 저장 위치](../server/reconstruction/README.md)

## CPU 3D 복원 검증

- Linux Docker에서 COLMAP 3.10, OpenMVS 2.4.0 및 Blender 4.3.2 CPU 경로를 사용했습니다.
- 공개 Monstree 촬영 사진 18장의 엔진 검증에서 사진 기반 텍스처를 내장한 15,988개 삼각형 GLB와 500×500px 회전 GIF 18프레임을 생성했습니다. [AliceVision Monstree 데이터](https://github.com/alicevision/dataset_monstree)
- 공개 Buddha 데이터는 간격을 둔 14장과 연속 20장으로 각각 검사했으나 충분한 카메라 자세를 정합하지 못했습니다. 촬영 각도와 특징점에 따라 부분완료가 발생할 수 있습니다. [Buddha Dataset, Gasparini·Castan·Lanthony](https://doi.org/10.5281/zenodo.1203283)
- Linux Docker 통합 검증에서 합성 다각도 사진 40장을 API로 업로드하고 최종 생성 요청을 완료했습니다. 59,993개 삼각형과 내장 텍스처를 담은 GLB(4,909,360바이트)와 서로 다른 회전 프레임 18개의 500×500px GIF(353,528바이트)를 다운로드해 열었습니다.
- 완료 결과의 삭제 요청을 두 번 보내도 결과가 다시 생성되지 않았습니다. 삭제 직후 다운로드는 HTTP 404였고, 촬영 원본 40장의 SHA-256은 모두 유지됐습니다.

---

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
