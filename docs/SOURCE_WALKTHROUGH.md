# 소스 코드 파일별 자세한 설명과 유지보수 가이드

이 문서와 각 코드의 **한국어 블록 주석/라인 주석**을 함께 확인하세요. 단순한 화면 시연과 실제 작동하는 서버의 차이를 구분했습니다.

## 1. 디렉터리 지도

| 위치 | 책임 | 중요한 주석·수정 위치 |
|---|---|---|
| `android/app/src/main/java/kr/lastore/spinshot/MainActivity.kt` | A01~A06 Compose 화면/CameraX 셔터/선택 저장/오류 메시지 | `CaptureScreen`에서 촬영 모드, `SettingsScreen`에서 서버 연결 |
| `android/.../Rules.kt` | 명칭·ID·사진 종류·초안/최종 촬영 수·저장 확장자 검증 | 20장/40장 기준은 **시범 초기값** |
| `android/.../LocalStore.kt` | Room 작업/원본 사진 목록/전송 상태 DB | `TaskEntity.objectId`의 중복방지, `PhotoEntity.discarded`로 원본 유지 |
| `android/.../PhotoUtils.kt` | JPEG 원본 파일, 갤러리 변환, SHA256, EXIF 썸네일 | 원본 손상을 피하고 큰 이미지 메모리 폭증 방지 |
| `android/.../ServerConfig.kt` | HTTPS URL 입력 검증, Android Keystore 토큰 암호화 | 토큰은 APK에 하드코딩하지 않음 |
| `android/.../ApiClient.kt` | JSON API, multipart 사진 업로드, GLB/GIF/JPG 다운로드 | Authorization Bearer; 파일은 서버 생성 목록 중에만 저장 |
| `android/.../SyncWorker.kt` | WorkManager 백그라운드 재전송/사진 중복 방지/요청 스냅샷 | 실패 시 retry; 후속 촬영과 이전 요청 컷 경계 유지 |
| `android/.../SpinViewModel.kt` | 화면 상태(StateFlow), DB/API 연결, 파일 공유 저장(MediaStore) | UI 스레드에서 느린 HTTP 작업 방지 |
| `android/.../GlbPreview.kt` | 실제 GLB 2.0 표준 파일의 기본 메시·텍스처 OpenGL ES 3 뷰어 | 일부 GLB 확장/노드 변환/PBR 미지원 |
| `server/spinshot/api.py` | FastAPI 인증, 고유 ID·사진 형식/해시 검증, 요청 큐 등록/다운로드 | 업로드 멱등성과 409 충돌 처리 |
| `server/spinshot/db.py` | SQLite 모델·스냅샷/인덱스, WAL, 트랜잭션 | 데이터 마이그레이션은 향후 설계 필요 |
| `server/spinshot/processor.py` | 촬영 원본→500 JPG, 생성 큐, GLB 유효성 확인 및 모델 기반 GIF | COLMAP·OpenMVS CPU 복원 및 Blender 회전 렌더링 연동 |
| `server/compose.yaml` | API와 worker 별도 컨테이너, 데이터 bind volume | 8006을 127.0.0.1에만 바인딩 |
| `server/Dockerfile` | API 및 복원 워커 컨테이너 빌드 | 3D 도구는 워커 이미지에 설치 |
| `server/.env.example` | API 토큰/컷 수/3D 복원 명령 템플릿 | 랜덤 토큰 입력 후 `.env`로 복사, Git 커밋 금지 |
| `.github/workflows/android-debug-apk.yml` | Android SDK 환경의 클라우드 디버그 APK 빌드 예시 | 자동 실행은 저장소 연결 후에만 가능 |

## 2. 사진 원본 → 서버 전송 순서

1. 직원이 A02에서 상품명과 **실물 ID**를 등록합니다. `TaskEntity`가 단말 Room에 저장됩니다.
2. A03 CameraX가 원본 사진을 먼저 앱 전용 파일 저장소에 완성한 후 `PhotoEntity`에 해시·유형을 기록합니다.
3. `SyncWorker`가 **서버에 작업 ID 등록** → 사진 업로드 → `uploaded=true` 저장. 연결이 끊어지면 원본은 삭제하지 않고 재시도합니다.
4. 같은 사진 ID+해시로 다시 올리면 서버가 재전송으로 판단해 중복 계수하지 않습니다. 동일 ID에 다른 파일이 들어오면 409 충돌을 반환합니다.
5. **최근 컷 제외** 버튼은 원본을 삭제하지 않고 `discarded` 플래그를 설정하고 서버에 제외 요청을 전송합니다. 과거 run의 원본은 유지합니다.

## 3. 3D 초안 → 최종 생성 순서

1. 촬영 약 20장(현재 코드의 시범 최소 20장)에서 `draft` 요청을 저장합니다.
2. 업로드/수정이 진행되는 중에도 촬영은 계속 가능합니다.
3. `SyncWorker`는 요청 당시의 사진만 먼저 전송하고, `source_version`과 요청 UUID를 고정해 서버 큐에 등록합니다.
4. Worker는 `final` 요청을 우선 처리합니다. 각 run은 불변 작업 ID·촬영 버전·사진 스냅샷을 별도로 보관합니다.
5. 서버에 검증된 복원 도구가 없으면 **사진 JPG만 생성하고 `partial`과 원인을 기록**합니다. 앱도 GLB·GIF를 표시하지 않습니다.
6. 복원 도구가 실제 GLB를 만들면 메시 검증 후 Blender CPU 렌더러로 그 모델의 360° GIF를 생성합니다.
7. Android A05에서는 실제 GLB 파일을 내려받아 기본 OpenGL 메시 뷰어로 회전·확대합니다. 외부 URI/GLB 고급 확장 형식은 기본 구현에서 미지원입니다.
8. A06에서는 서버가 생성했다고 확정한 JPG/GLB/GIF 파일만 Android 공유 다운로드 폴더로 저장합니다. A05에서 선택한 결과 버전의 서버 파일을 삭제할 수 있습니다.

## 4. 사진/출력 제한과 유의점

- 촬영 원본: 서버 업로드는 JPEG, 해시 검사와 크기/픽셀 제한. 갤러리 PNG/HEIC은 휴대폰에서 JPEG 사본으로 변환됩니다. 원본 갤러리 파일 자체를 변경하지 않습니다.
- JPG 내보내기: 500×500px, 1MB 이하 *목표*. 원본을 비율 유지해 흰 여백으로 채웁니다. `spinshot/background.py`가 상품 영역을 추정하여 대표·각도 및 초안 이미지에 흰 배경을 합성합니다.
- 3D 배경 분리는 `spinshot/foreground.py`에서 처리합니다. 여러 카메라의 상품 윤곽과 바닥 평면을 이용해 초안 및 최종 표면을 정리한 뒤 `reconstruction/reconstruct.py`가 텍스처를 입힙니다.
- GIF: 500×500px/1MB 이하 목표, *실제 GLB가 생성된 경우에만* 출력.
- GLB: 여러 각도 사진에서 얻은 입체 표면과 내장 이미지 텍스처를 포함합니다. Android 기본 뷰어의 용량 한도는 70MB입니다.
- 파일 저장: Android 10(API29)+ MediaStore.Downloads, 파일 단위 저장 실패는 개별 재시도 가능.
- 비밀: API 토큰은 서버 `.env`, Android Keystore에 저장. **단일 공유 토큰은 최소 MVP용**이며 직원별 계정·토큰 회전·감사로그는 실제 운영 전 추가 필요합니다.

## 5. 자주 수정할 설정

- Orange 색상: `MainActivity.kt`의 `Orange = Color(0xFFF26413)`.
- 3D 촬영 수: `Rules.kt`, 서버 `.env`의 `SPINSHOT_MIN_DRAFT_PHOTOS`, `SPINSHOT_MIN_FINAL_PHOTOS`를 **같이** 수정합니다.
- 서버 포트: `server/compose.yaml`의 `127.0.0.1:8006:8000`, Tailscale Serve 8006도 같이 수정합니다.
- 앱 화면: `MainActivity.kt`에서 `HomeScreen/CreateScreen/CaptureScreen/DraftScreen/ProcessingScreen/ResultScreen/SaveScreen`을 변경합니다.
- 3D 엔진과 Windows Docker 업데이트는 [서버 복원 안내](../server/reconstruction/README.md)를 참고하세요.

## 6. 지금 소스에서 구현하지 않은 부분

- 서버 재구성 사진을 3D 렌더된 각도 JPG로 변경하는 고급 렌더 파이프라인.
- Flutter/Unity 등 대체 UI 사용(이 프로젝트는 Native Compose 앱).
- 사용자별 직원 계정 발급/권한 변경/휴대폰 분실 시 토큰 폐기.
- 카페24 자동 상품 업로드·결제·게시.
- Android CameraX 실기 촬영 및 GPU Docker 통합 테스트.


## Cloudflare Quick Tunnel 추가 파일 (2026-12-10)

- `server/compose.quick-tunnel.yaml`: 일반 Compose 설정을 수정하지 않고 cloudflared 서비스 1개만 추가합니다. Cloudflared는 Docker 내부의 `api:8000`만 바라보고 Windows 외부 포트를 열지 않습니다.
- `START_ALL_QUICK.bat`: Windows Docker API·worker 실행 후 공개 경고와 명시적 `Y` 확인을 받아 Quick Tunnel 실행.
- `scripts/Get-QuickTunnelUrl.ps1`: Docker 로그에서 발급된 임시 `https://*.trycloudflare.com` URL을 추출해 화면에 표시하고 로컬 파일에 기록합니다. 비밀 토큰을 출력하지 않습니다.
- `SHOW_QUICK_URL.bat`, `CHECK_QUICK.bat`, `STOP_QUICK.bat`: 임시 URL 확인, 상태 검사, 외부 연결만 중지.
- `STOP_SERVER.bat`: 외부 Tunnel과 내부 API·worker를 함께 중지하되 SQLite DB·사진이 저장된 `server/runtime`은 삭제하지 않습니다.
- `android/.../MainActivity.kt`: 서버 설정 도움말에 Quick Tunnel 임시 HTTPS URL을 안내합니다.
- `android/.../ServerConfig.kt`: HTTPS 주소 검증, 경로(`/health`)·포트 오입력 차단, Android Keystore 토큰 암호화 유지.

Debug APK 및 Linux Docker 검증 결과는 [테스트 보고서](TEST_REPORT.md)에 기록했습니다.
