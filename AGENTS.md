# Codex / Android 개발 담당자 가이드 — LASTORE SpinShot 3D v1.3

**중요:** 이 패키지는 아직 Android 전체 빌드와 실기 검증이 되지 않은 **소스 프로젝트**입니다. 실제 빌드 로그를 얻기 전까지 APK가 완성됐다고 말하지 마세요. 다른 라스토어 앱의 APK를 복사하거나 이름만 바꿔 전달하는 행위는 금지합니다.

1. `README.md`, `docs/ANDROID_BUILD_APK.md`, `docs/SOURCE_WALKTHROUGH.md`, `docs/TEST_REPORT.md`, `server/reconstruction/README.md`를 순서대로 읽습니다.
2. Android 앱은 Kotlin + Compose + Material3 + CameraX + Room + WorkManager 구조를 유지합니다. `android/` 루트에서 `gradlew.bat :app:assembleDebug`를 실행하고 오류를 수정합니다. SDK37, AGP9.5/Gradle9.6/JDK17 호환성을 실제 Sync/컴파일로 검증합니다.
3. APK가 성공적으로 생성되면 `app/build/outputs/apk/debug/app-debug.apk`를 확인하고 디버그 서명 및 패키지명이 `kr.lastore.spinshot.debug`인지 검사합니다. 확인 후에만 `deliverables/LASTORE_SpinShot3D_v1.3-debug.apk`로 복사합니다.
4. 서버는 `server/compose.yaml`의 API+worker 구성을 보존합니다. `SPINSHOT_API_TOKEN`은 `.env`로만 관리하며 환경 템플릿 기본 값을 운영에 사용하지 않습니다.
5. 전체 처리 기능을 검수합니다: A01→A02→CameraX 사진 원본→20컷 초안→촬영 계속→40컷 최종 요청→A05 결과→A06 개별 다운로드. 서버 네트워크 단절과 사진 재전송 중복도 시험합니다.
6. **실제 3D 복원 엔진 미연결** 상태에서 GLB/GIF 생성 성공을 주장하지 않습니다. 실물 사진 40~60장으로 실제 텍스처 포함 GLB를 만드는 GPU/3D 엔진을 연결하려면 `server/reconstruction/README.md` 계약을 충족시키고 3종 실물 검증까지 수행합니다.
7. 카페24 자동 게시/기존 도메인 변경, 실무 Windows 서버 배포, 계정/토큰 공개, Git 커밋과 푸시는 사용자 승인 없이 진행하지 않습니다.
8. 테스트 결과는 **실제 실행한 로그와 불완전 항목을 분리해서** `docs/TEST_REPORT.md`에 갱신합니다. 실패는 감추지 않습니다.



## Cloudflare Quick Tunnel test packaging update (2026-12-10)

- `START_ALL_QUICK.bat` is the entrypoint on Windows. It starts the Docker API/worker via `server/START_EASY.bat` and optionally starts `server/compose.quick-tunnel.yaml` after an explicit public-access warning.
- Keep `compose.yaml` API port bound to `127.0.0.1:8006`. Tunnel accesses the API via `http://api:8000` inside the private Compose network; do not expose port 8006 globally.
- Use `https://...trycloudflare.com` as a **changeable temporary URL** in the Android settings screen. Do not append `/health` to the Android base URL; the test endpoint is `/health`.
- Cloudflare Quick Tunnel is **public and test-only**; do not claim access is private. An API token is necessary but not a substitute for employee accounts, authorization and audit logs. Never bake `.env`/token into an APK or ZIP.
- Cloudflare `--allowed-mail` is interactive-browser OTP and incompatible with the current non-interactive native Android API client; do not enable it without redesigning Android authentication.
- Do not modify `라스토어.kr` or Cafe24. Do not claim any real Windows Docker test or real Android APK exists unless verified.
- Validate Docker YAML, source syntax, and test suite. Write actual results and limitations to `docs/TEST_REPORT.md`.
