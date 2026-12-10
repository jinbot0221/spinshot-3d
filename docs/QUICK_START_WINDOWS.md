# SpinShot 3D — Windows에서 가장 간단하게 시작하기

**Docker Desktop 실행 → `START_ALL_QUICK.bat` 더블클릭 → `Y` 선택 → HTTPS 주소 복사.**

그 뒤 직원 Android 앱 **설정**에서 발급된 `https://...trycloudflare.com` 주소와 `SHOW_TOKEN_LOCAL.bat`로 확인한 서버 토큰을 등록합니다. 직원 스마트폰에 Tailscale/VPN은 필요하지 않습니다.

## 더블클릭 파일

1. **START_ALL_QUICK.bat**: 무작위 토큰 자동 생성 + Docker API·워커 실행 + Quick Tunnel 시작.
2. **SHOW_QUICK_URL.bat**: 서버에서 발급된 실제 HTTPS 주소 확인.
3. **CHECK_QUICK.bat**: 서버/터널 상태 확인.
4. **STOP_QUICK.bat**: 공개 임시 주소만 중지.
5. **STOP_SERVER.bat**: 서버까지 중지. 사진/DB 보존.

**Quick Tunnel은 운영 서비스용이 아닌 공개 시험 주소**입니다. 사용 중 터널을 재시작하면 주소가 바뀌고 Android 앱의 설정을 갱신해야 합니다. 현재 시스템은 직원별 계정/철회 기능과 실제 GLB 복원 엔진이 미완성입니다.

세부 단계 및 오류 해결은 **`docs/QUICK_TUNNEL_SETUP_WINDOWS.md`**와 최상단 **`Windows_Cloudflare_간편설치가이드.html`**을 읽으세요.
