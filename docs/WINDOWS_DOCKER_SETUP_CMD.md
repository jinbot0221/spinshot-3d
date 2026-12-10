# Windows CMD로 Docker 서버·외부 URL 실행하기

**Docker Desktop을 이미 설치하셨다면, CMD를 사용할 필요 없이 `START_ALL_QUICK.bat`를 더블클릭하는 것을 추천합니다.** 기존 Tailscale 서버 연결 방식 대신 Cloudflare Quick Tunnel을 사용합니다. 아래는 문제 해결/수동 실행용입니다.

## CMD 수동 실행 명령

압축을 `C:\LASTORE\SpinShot3D`에 푼 뒤:

```cmd
cd /d C:\LASTORE\SpinShot3D
START_ALL_QUICK.bat
```

이후 별도로 외부 HTTPS 주소만 확인:

```cmd
SHOW_QUICK_URL.bat
```

또는:

```cmd
cd /d C:\LASTORE\SpinShot3D\server
docker compose --env-file .env -f compose.yaml -f compose.quick-tunnel.yaml ps
docker compose --env-file .env -f compose.yaml -f compose.quick-tunnel.yaml logs --no-color --tail 50 cloudflared
curl.exe http://127.0.0.1:8006/health
```

`server\.env`는 처음 실행할 때 자동으로 생성되며, API 토큰은 `SHOW_TOKEN_LOCAL.bat`로 관리자만 확인합니다. **`docker compose -f compose.yaml`만 실행하면 외부 Tunnel이 시작되지 않습니다.**

## 흔한 문제

- `docker version`에 `Server`가 나타나지 않으면 Docker Desktop의 Engine Running 상태를 확인합니다.
- `[ERROR] No such file` 오류가 나면 압축 해제 위치와 `server` 폴더 구조를 다시 확인하세요.
- 임시 URL이 바뀌면 직원 APK 설정에서 URL을 갱신합니다.
- 외부 연결을 중단하려면 최상단 `STOP_QUICK.bat` 또는 서버 전체 종료 `STOP_SERVER.bat`를 사용합니다.

**자세한 단계/안전 주의/사진 전송 시험:** [QUICK_TUNNEL_SETUP_WINDOWS.md](QUICK_TUNNEL_SETUP_WINDOWS.md)
