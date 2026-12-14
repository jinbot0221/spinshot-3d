# LASTORE SpinShot 3D · 서버 v1.3.5 · Android v1.3.4 · Cloudflare Quick Tunnel

> **2026-12-10 외부 접속 시험 패키지:** 직원 휴대폰은 추가 VPN/Tailscale 없이 Android APK 한 개에서 HTTPS를 이용해 회사 Windows Docker 서버로 연결합니다. Android Debug APK의 빌드·서명 결과와 지원 버전은 [테스트 보고서](docs/TEST_REPORT.md)에서 확인할 수 있습니다.

## 기존 v1.3 서버 업데이트

1. 진행 중인 생성이 끝나면 [서버 업데이트 ZIP v1.3.5](deliverables/LASTORE_SpinShot3D_v1.3.5-server-update.zip)을 풀어 안에 있는 `server` 폴더를 기존 프로젝트의 `server` 폴더와 병합합니다. 같은 이름의 파일은 덮어쓰고 기존 폴더는 삭제하지 마세요.
2. Docker Desktop을 켜고 기존 프로젝트의 `START_ALL_QUICK.bat`을 실행합니다. `server/.env`의 `SPINSHOT_RECON_COMMAND=`는 그대로 비워 두면 내장 엔진이 실행됩니다. 임시 주소가 바뀌면 앱 설정에서 주소를 갱신합니다.
3. 기존 Android v1.3.4에서 사진이 남아 있는 작업을 열고 **최종 3D 생성 요청**을 다시 누릅니다. 기본 기준은 40장입니다. 이전 결과와 촬영 원본은 유지됩니다.

새로 생성하는 3D 초안과 최종 GLB에서 여러 사진에 공통으로 보이는 상품을 찾아 바닥과 주변 사물을 줄입니다. 회전 GIF도 새 모델을 사용합니다. 분리가 불확실하면 복원된 표면을 유지하고 결과 화면에 안내합니다. 투명하거나 반사되는 상품, 가는 부품, 바닥과 닿는 부분은 결과를 확인해 주세요.

[서버 복원 및 저장 위치](server/reconstruction/README.md)

## 앱 사용법

- 촬영 화면은 카메라의 원래 배경으로 보여 줍니다. **구도 가이드**로 상품을 가운데에 맞추고, **촬영 방법**에서 기본 높이와 위쪽 사선의 휴대폰 위치와 이동 경로를 그림으로 볼 수 있습니다.
- **3D 초안**과 **결과 검수**는 서버가 만든 상품 JPG를 화면에 표시합니다. 서버는 상품 영역이 식별되면 대표·각도 JPG에 흰 배경을 합성합니다. 앱에서 초안이나 완성 GLB를 회전해 볼 때도 흰색 화면을 사용합니다.
- **사진 관리**에서 여러 장을 골라 삭제하거나 현재 작업의 모든 촬영 사진을 삭제할 수 있습니다. 생성에 사용된 서버 원본은 해당 결과를 위해 보관합니다.
- **작업 목록 → 상품 삭제**에서 해당 작업 등록, 촬영 원본과 서버 결과를 함께 삭제합니다. **결과 검수 → 서버 결과 삭제**는 선택한 버전의 결과만 삭제합니다.
- 초안과 최종 결과 화면에서 사진 전송, 서버 대기, 3D 생성 중을 구분해 표시합니다.

## 딱 세 단계

1. Windows에 Docker Desktop을 켜고, 프로젝트 폴더의 **`START_ALL_QUICK.bat`**를 더블클릭합니다. 첫 시작 시 강력한 API 토큰을 자동 생성하고 Docker API/worker를 빌드합니다. 공개 주소 생성에 동의하면 `Y`를 누릅니다.
2. 화면에 `https://xxxxx.trycloudflare.com` 형태의 주소가 나오면 직원 휴대폰 **모바일 데이터**로 `https://xxxxx.trycloudflare.com/health`를 열어 `{"status":"ok"}`를 확인합니다. URL이 안 나오면 `SHOW_QUICK_URL.bat`를 실행합니다.
3. **실제 빌드된** Android SpinShot 앱의 **설정**에서 위 HTTPS URL(뒤에 `/health` 제외)과 `SHOW_TOKEN_LOCAL.bat`로 확인한 API 토큰 값을 입력하고 **서버 연결/인증 테스트**를 실행합니다.

### 다운로드 패키지 구성

```text
SpinShot3D/
├── START_ALL_QUICK.bat                 <- Windows 더블클릭: 서버+외부주소 실행
├── SHOW_QUICK_URL.bat                  <- 발급된 임시 HTTPS 주소 표시
├── CHECK_QUICK.bat                     <- 서버 상태 및 로그 확인
├── STOP_QUICK.bat                      <- 외부 공개 연결만 중지
├── STOP_SERVER.bat                     <- 서버 전체 중지 (데이터 보존)
├── SHOW_TOKEN_LOCAL.bat                <- Windows 관리자 PC에서 토큰 확인
├── Windows_Cloudflare_간편설치가이드.html <- 브라우저로 읽는 상세 설치 문서
├── android/                             <- Kotlin / Jetpack Compose / CameraX / Room / WorkManager
├── server/
│   ├── compose.yaml                    <- Windows 루프백 127.0.0.1:8006
│   ├── compose.quick-tunnel.yaml       <- cloudflared -> http://api:8000 (Docker 내부)
│   ├── spinshot/                        <- FastAPI API / 이미지 처리 워커
│   └── runtime/                         <- 최초 실행 후 DB와 사진 생성, ZIP에 포함 안 됨
├── docs/
│   ├── QUICK_TUNNEL_SETUP_WINDOWS.md  <- 자세한 외부 접속 설치/오류 해결
│   ├── ANDROID_BUILD_APK.md           <- 실제 설치용 APK 빌드 방법
│   ├── TEST_REPORT.md                 <- 검증 결과와 미검증 부분
│   └── SOURCE_WALKTHROUGH.md          <- 코드 구조/주석 설명
└── originals/                          <- 기존 화면 디자인과 QA 원본
```

## 설계 이유

- `compose.yaml`의 FastAPI API를 **Windows `127.0.0.1:8006`에서만** 실행합니다. 공유기/Windows 포트를 인터넷으로 노출하지 않습니다.
- 추가된 `compose.quick-tunnel.yaml` 컨테이너가 Docker 내부 DNS인 `http://api:8000`으로 연결하여, 임시 `https://...trycloudflare.com` URL을 발급받습니다.
- **추가 직원용 VPN 앱 없음 · 도메인 구매 없음 · 카페24/라스토어.kr DNS 변경 없음**. 단, Cloudflare Quick Tunnel은 **인터넷에 공개되는 테스트용** 임시 주소입니다.
- 서버 업로드/다운로드/작업 API는 `server/.env`의 무작위 256비트 `SPINSHOT_API_TOKEN` 인증을 확인합니다. 토큰은 Android 앱의 Keystore에 암호화돼 보관되지만, **현재 직원별 독립 로그인이나 접근 폐기 기능은 아직 없습니다.**
- 임시 URL이 변경되면 앱 설정에서 주소를 다시 지정해야 합니다. 사진 원본과 작업은 단말 및 Windows 서버에 유지됩니다.

## 구현 범위와 한계

- Android: 작업(A01), 새 상품(A02), CameraX 일반촬영·연속촬영·초안(A03), 결과 요청(A04), 결과 검수·삭제(A05), 파일 저장(A06). Android Debug APK를 빌드했으며 휴대폰 촬영·전송·저장 검증은 남아 있습니다.
- Windows 서버: FastAPI / SQLite / 워커 / 원본 JPEG 무결성 검사 / JPG 추출 및 단계별 결과 관리. 서버 통합 테스트 실행 가능.
- Docker 워커가 COLMAP과 OpenMVS로 사진에서 텍스처를 내장한 GLB를 복원하고 Blender로 360° 회전 GIF를 만듭니다. 유효한 결과만 앱에 표시합니다.
- Linux Docker에서 API와 워커를 실행하고 로컬 HTTPS로 합성 사진의 업로드와 결과 저장을 검증했습니다. Windows Docker와 Cloudflare를 경유하는 휴대폰 연결은 현장 검증이 남아 있습니다. 세부 결과는 `docs/TEST_REPORT.md`에 기록했습니다.

## 실운영 주의

> **Quick Tunnel은 장기 직원 운영에 적합하지 않습니다.** 임시 URL이 바뀌고 누구나 주소를 알면 접속할 수 있습니다. 실제 재고/상품 원본으로 상시 운영하려면 별도 고정 HTTPS 주소, 직원별 인증·감사, 권한 철회, 요청 제한, 백업/복원 등 보안 기능을 구현해야 합니다. Cloudflare 공식 문서에서도 Quick Tunnel은 개발/테스트용으로 안내합니다.

**서버와 앱은 별개입니다.** Windows는 Docker 서버만 실행하고, Android APK는 Android Studio/개발 PC 또는 승인된 CI에서 빌드합니다. 기존 Docker 구축을 다시 할 필요가 없습니다.

- 서버 자세한 설치: [docs/QUICK_TUNNEL_SETUP_WINDOWS.md](docs/QUICK_TUNNEL_SETUP_WINDOWS.md)
- Android APK 빌드: [docs/ANDROID_BUILD_APK.md](docs/ANDROID_BUILD_APK.md)
- 코드 주석 안내: [docs/SOURCE_WALKTHROUGH.md](docs/SOURCE_WALKTHROUGH.md)
- 테스트 기록: [docs/TEST_REPORT.md](docs/TEST_REPORT.md)

공식 참고: https://developers.cloudflare.com/tunnel/get-started/quick-tunnels/
