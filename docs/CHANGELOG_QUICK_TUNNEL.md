# SpinShot 3D v1.3 · Cloudflare Quick Tunnel 변경 사항

## 추가된 파일

- `server/compose.quick-tunnel.yaml`: Docker 내부 `api:8000`에 연결되는 `cloudflared` 서비스. 외부 포트를 공개하지 않습니다.
- `START_ALL_QUICK.bat`: Docker API·워커 시작 후 공개 접근 경고 확인을 받고 Quick Tunnel 실행.
- `SHOW_QUICK_URL.bat`: Docker 로그에서 임시 HTTPS URL 표시.
- `CHECK_QUICK.bat`: Docker 컨테이너·health·Tunnel 로그 확인.
- `STOP_QUICK.bat`: 외부 Tunnel만 중지.
- `scripts/Get-QuickTunnelUrl.ps1`: Windows PowerShell 5.1로 URL 추출, 서버 로컬 `runtime` 폴더에 주소 저장(토큰 제외).
- `docs/QUICK_TUNNEL_SETUP_WINDOWS.md`: 더블클릭 설치·외부 모바일 접속·앱 인증·오류 해결·보안 설명.
- `Windows_Cloudflare_간편설치가이드.html`: 오프라인 브라우저 열람용 Windows 설치 가이드.
- `server/tests/test_quick_tunnel_config.py`: 공개 포트 미노출, 컨테이너 내부 주소, 주석·실행 스크립트 검증.

## 수정된 파일

- `STOP_SERVER.bat`: Tunnel/API/Worker 함께 중지, 데이터 보존.
- `android/MainActivity.kt`: 서버 설정 화면에서 Quick Tunnel 주소와 변경 시 재설정 안내.
- `android/ServerConfig.kt`: HTTPS 루트 URL만 허용; `/health` 경로 실수 예방, 디버그 에뮬레이터 HTTP 포트 예외 유지.
- `android/ApiClient.kt`: HTTPS 연결 설명 수정, API 동작 유지.
- `README.md`, `AGENTS.md`, 기존 빌드/테스트/코드 가이드, `server/compose.yaml` 설명 변경.

## 그대로 유지한 것

- Android A01~A06 화면 코드, CameraX/Room/WorkManager, API 버전 `v1` 계약.
- 업로드 12MB JPEG 제한, SHA-256 검증, 서버 인증 토큰, 사진 버전과 작업 요청 멱등성.
- GLB·GIF **실물 자동 생성은 미구현**: 외부 복원 엔진 추가 필요.
- **APK 미생성**: Android 빌드 도구가 현재 환경에 없음.

## 테스트 결과

- Python 통합 및 정적 검사 **23개 통과**
- Kotlin 핵심 규칙 **35개 통과**
- 전체 **58개 통과**, 실제 Windows Docker/외부 인터넷·Android 실기 검사는 미완료
