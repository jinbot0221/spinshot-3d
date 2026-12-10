# 라스토어 SpinShot 3D · Windows Docker + Cloudflare Quick Tunnel 간편 설치 가이드

**대상:** Windows 11 PC 한 대를 서버로 사용하고, 직원은 Android SpinShot APK **한 개만 설치**하여 집·외부에서 모바일 데이터/집 Wi-Fi로 접속하는 시험 환경.

**기존 `라스토어.kr`·카페24 설정은 변경하지 않습니다.** 별도 도메인 구매도 필요 없습니다. 다만 Cloudflare **Quick Tunnel은 임시 공개 URL**이며, 장기 운영 또는 실제 고객·상품 기밀 데이터를 보관하는 용도로는 아직 적합하지 않습니다.

## 0. 먼저 알아둘 점 — 필독

- Docker는 Windows PC 안에서 SpinShot API·사진 워커를 실행합니다. `cloudflared` 역시 **Docker 컨테이너로만** 실행되므로 직원 휴대폰에 Tailscale/VPN 앱을 설치할 필요가 없습니다.
- Cloudflare가 `https://<랜덤문구>.trycloudflare.com` 주소를 부여합니다. 이는 **임시 주소**이며 Quick Tunnel이 재시작되면 **변경**됩니다. 기존 Android 앱의 서버 설정에서 새 주소를 입력해야 합니다.
- 이 임시 URL을 아는 사람은 서버 `/health`에 접근하거나 로그인 API를 시도할 수 있습니다. 현재 FastAPI는 업로드·다운로드·작업 정보에 **256비트 무작위 API 토큰**을 요구하지만 **직원별 계정·로그인·로그아웃·요청 제한은 완성되지 않았습니다.** 실제 직원 운영 전 추가 개발 및 보안 검수가 필요합니다.
- 2026년 Cloudflare Quick Tunnel에는 `--allowed-mail` 이메일 PIN 인증 옵션도 있으나 **일반 브라우저 대화형 인증용으로, 현재 네이티브 Android의 비대화형 JSON API에는 적합하지 않습니다.** 따라서 이 프로젝트는 사용하지 않습니다.
- 회사 Windows PC가 **켜져 있고, 절전 상태가 아니며, Docker Desktop 엔진이 실행 중**이어야 외부 접속이 가능합니다.
- Windows PC에 포트포워딩, 인바운드 방화벽 8006 포트 개방, 추가 DNS 또는 Windows용 별도 `cloudflared.exe` 설치가 **필요하지 않습니다.**

## 1. 준비물

1. 지원되는 Windows 11에 Docker Desktop 및 Linux 컨테이너/WSL 2 엔진이 설치돼 있어야 합니다.
2. 프로젝트를 `C:\LASTORE\SpinShot3D` 폴더에 압축 해제합니다. **최상단 폴더에 `START_ALL_QUICK.bat`가 보여야 합니다.**
3. Windows PC가 인터넷에 연결되어 있어야 하고, Docker 이미지 최초 다운로드를 위해 인터넷 접근이 가능해야 합니다.
4. 직원 Android에는 나중에 빌드된 **SpinShot APK**만 설치합니다. (현재 압축 파일에는 **빌드된 APK가 없음**.)
5. 테스트 목적의 실물 사진 또는 모의 이미지로만 먼저 연결을 확인합니다.

## 2. 서버 처음 실행하기 — 더블클릭만 사용

1. Windows에서 **Docker Desktop을 실행**하고 `Engine running`을 확인합니다.
2. `C:\LASTORE\SpinShot3D\START_ALL_QUICK.bat`를 **더블클릭**합니다.
3. 첫 실행에서는 서버 인증을 위한 `.env`와 무작위 토큰이 `server\.env`에 자동으로 만들어집니다. Docker API·워커 컨테이너 빌드와 실행이 진행됩니다.
4. **Quick Tunnel은 공개 인터넷 주소를 만듭니다.** 경고를 읽고 시험 데이터로만 사용할 것에 동의하면 `Y`를 눌러 임시 연결을 활성화합니다.
5. 창에 다음 형태의 **실제 HTTPS URL**이 표시됩니다. 예시와 다른 주소가 나옵니다.

   `https://example-random-words.trycloudflare.com`

6. 이 주소는 `server\runtime\quick-tunnel-url.txt`에도 기록합니다. 이는 공개 주소이며 비밀번호는 담지 않습니다.
7. 창에 아직 주소가 안 나오면 `SHOW_QUICK_URL.bat`를 더블클릭하여 다시 확인합니다. `CHECK_QUICK.bat`에서 서버 및 터널 상태도 볼 수 있습니다.

### CMD로 직접 상태 확인하려면

```cmd
cd /d C:\LASTORE\SpinShot3D\server
docker compose --env-file .env -f compose.yaml -f compose.quick-tunnel.yaml ps
docker compose --env-file .env -f compose.yaml -f compose.quick-tunnel.yaml logs --no-color --tail 60 cloudflared
curl.exe http://127.0.0.1:8006/health
```

정상 API 응답 예시: `{"status":"ok"}`. `curl.exe`의 JSON 결과만으로 직원 인증 성공까지 확인되지는 않습니다.

## 3. 회사 Wi-Fi를 끄고 외부 접속 시험

1. Windows에 표시된 **실제** `https://...trycloudflare.com` 주소를 직원 휴대폰에 전달합니다.
2. 직원 휴대폰은 **회사 Wi-Fi를 끄고 모바일 데이터를 켭니다.** 기존에 Tailscale 앱을 설치한 경우에도 **필요하지 않습니다.**
3. 휴대폰 Chrome 주소창에 **실제 URL 뒤에 `/health`를 붙여** 입력합니다.
4. `{"status":"ok"}` 응답이 보이면 외부에서 Windows Docker API로 통신한 것입니다.
5. `/health` 응답은 인증 없이 제공됩니다. API 인증까지 검증하려면 APK 설정 화면의 **‘서버 연결/인증 테스트’**가 필요합니다.

### 앱 설정: 서버 주소와 인증 토큰

1. 실제로 빌드된 SpinShot APK를 휴대폰에 설치·실행합니다. 현재 프로젝트 ZIP에는 설치 가능한 APK가 포함돼 있지 않습니다.
2. **설정 → HTTPS 서버 주소**에 `https://...trycloudflare.com`를 붙여 넣습니다. `/health` 또는 `/v1/...` 경로를 붙이지 마세요.
3. 회사 Windows에서 `SHOW_TOKEN_LOCAL.bat`를 **서버 관리자만** 실행하면 메모장으로 `server\.env`를 볼 수 있습니다.
4. `SPINSHOT_API_TOKEN=` 오른쪽 **토큰 값만** APK의 **API 토큰** 입력란에 넣습니다. `.env` 파일 자체나 토큰을 공개 채팅/저장소에 올리지 마세요.
5. **서버 설정 저장 → 서버 연결/인증 테스트**를 눌러 확인합니다. 정상인 경우 `HTTPS 서버 및 직원 인증 확인 완료` 메시지를 확인합니다.
6. 테스트 상품 생성 → 상품 촬영 → 수동 동기화 → 결과 조회 순서로 시험합니다. 초안 요청은 최소 20장, 최종 요청은 최소 40장 촬영 이후 활성화됩니다.

## 4. 중지·재시작·주소 변경

| 파일 | 기능 | 서버 DB/사진 |
|---|---|---|
| `START_ALL_QUICK.bat` | API·워커 + 공개 Quick Tunnel 시작 | 보존 |
| `SHOW_QUICK_URL.bat` | 현재 랜덤 HTTPS URL 표시 | 변경 없음 |
| `CHECK_QUICK.bat` | 컨테이너·API·터널 로그 확인 | 변경 없음 |
| `STOP_QUICK.bat` | **외부 접속만 중지**; Docker API·워커 계속 실행 | 보존 |
| `STOP_SERVER.bat` | **모든 컨테이너 중지**; DB·원본 사진 삭제 안 함 | 보존 |
| `SHOW_TOKEN_LOCAL.bat` | 관리자 PC에서 로컬 토큰 확인 | 변경 없음 |

- Quick Tunnel이 재시작되면 랜덤 HTTPS 주소가 달라집니다. 다시 `SHOW_QUICK_URL.bat` → APK 설정에서 주소 저장 → 재동기화하세요.
- Docker Desktop의 **'Start Docker Desktop when you sign in'**은 Windows 로그인 시 시작 기능입니다. 재부팅 후 Windows 로그인 없이 Docker가 무조건 시작되는 서버 서비스 기능은 아닙니다.
- 서버 데이터·실제 원본 사진·SQLite DB는 `server\runtime`에 영구 보관합니다. 폴더 자체를 삭제하거나 `.env`를 공유하지 말고, **별도 디스크에 정기 백업**하세요.
- `compose.quick-tunnel.yaml`은 일반 `compose.yaml`을 덮어쓰지 않는 **추가 설정**입니다. 외부로 Windows `8006` 포트를 열지 않으며 `http://api:8000`은 **Docker 내부 DNS** 주소입니다.

## 5. 자주 발생하는 문제

| 증상 | 확인·조치 |
|---|---|
| `Docker command not found` | Docker Desktop 설치 후 새 CMD/실행 파일 다시 실행 |
| `Docker engine not running` | Docker Desktop 실행 및 `Engine running` 상태 확인 |
| 첫 시작 후 Docker 빌드 실패 | 인터넷, 이미지 다운로드, Windows 메모리·디스크 여유, `CHECK_QUICK.bat` 로그 확인 |
| 임시 HTTPS 주소가 출력되지 않음 | `SHOW_QUICK_URL.bat` 또는 `CHECK_QUICK.bat` 실행; Cloudflare로의 서버 **아웃바운드** 연결 확인 |
| Chrome `/health`는 되는데 앱 테스트 실패 | 앱 주소에 `/health` 붙이지 않았는지 확인; 서버 `.env`와 APK API 토큰 일치 확인 |
| `401` | 앱 인증 토큰이 일치하지 않음 |
| `502/503/530` | 터널 미연결·기존 API 종료·Cloudflare 연결 오류 확인 |
| 휴대폰 데이터에서 접속 실패 | 회사 Windows 인터넷, 컨테이너, VPN/프록시/회사 방화벽의 외부 연결 정책 확인 |
| 사진 업로드가 실패 | 네트워크, 12MB JPEG 제한, 토큰, 해시, 원본 파일 보존 확인 |
| 재시작 후 기존 URL만 작동 안 함 | 정상적인 Quick Tunnel 특성. **새 주소를 APK 설정에 다시 입력** |
| GLB/GIF가 없음 | **실물 3D 복원 엔진이 아직 연결되지 않음.** 서버는 JPEG 원본과 JPG를 보존하고 부분 완료 상태 표시 |

## 6. 운영으로 전환하기 전에

- Cloudflare 공식 문서: Quick Tunnel은 **테스트/개발용**, 랜덤 주소, 가동 보장 없음, **동시 진행 요청 200개** 제한. 상용 직원 운영에는 고정 도메인을 사용하는 정식 Tunnel을 권장합니다.
- 사용자별 로그인·접근 철회·감사로그·업로드 제한·반복 요청 제한·백업/복원 검증 필요. 현재는 **전체 직원이 같은 공유 토큰**을 사용하므로 실무 운영 보안이 완성된 상태가 아닙니다.
- Cloudflare Quick Tunnel `--allowed-mail`은 웹브라우저의 PIN 인증을 요구하므로 **현재 APK와 API 통신에는 직접 적용하지 않았습니다.** 직원이 별도 VPN 앱을 설치하지 않는 대신 API 인증을 확실히 구현해야 합니다.
- 현재 서버는 실제 실물 사진 → 텍스처 GLB 복원 및 GLB 기반 GIF 생성 엔진이 미연결입니다. Docker 설치와 터널 연결만으로 해당 기능이 자동 완성되지는 않습니다.

## 관련 파일

- `README.md`: 설치 절차와 구현/미구현 요약
- `AGENTS.md`: Codex 작업 지침, APK 빌드·테스트 완료 조건
- `docs/ANDROID_BUILD_APK.md`: Android SDK 설치 및 실제 APK 빌드
- `docs/TEST_REPORT.md`: 자동 테스트와 미검증 항목
- `server/compose.yaml` + `server/compose.quick-tunnel.yaml`: Docker 내부·외부 연결 구성

**공식 참고:** https://developers.cloudflare.com/tunnel/get-started/quick-tunnels/ · https://developers.cloudflare.com/tunnel/get-started/ · https://developers.cloudflare.com/support/troubleshooting/http-status-codes/4xx-client-error/error-413/
