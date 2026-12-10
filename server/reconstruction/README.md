# 실제 3D 재구성 엔진 연결 계약 (실증/추가 구현 필요)

`server/spinshot/processor.py`는 촬영 사진, JPG 결과 보관, 초안·최종 작업 큐를 구현하지만 **COLMAP 등 다중 시점 3D 복원 도구는 현재 설치·연결되어 있지 않습니다**. 이 디렉터리는 실제 복원 도구를 연결하기 위한 인터페이스를 문서화합니다.

## 실행 계약

Docker worker의 `SPINSHOT_RECON_COMMAND`에 지정한 승인된 명령행 프로그램을 쉘 없이 직접 호출합니다.

```text
프로그램 --input /data/tasks/<id>/runs/<runId>/reconstruction_inputs \
          --output /data/tasks/<id>/runs/<runId>/<objectId>_model.glb \
          --quality final
```

초안에서는 `--quality draft`와 `<objectId>_draft.glb`를 사용합니다.

## 구현해야 할 작업

1. 각 이미지의 촬영 위치 추정(SfM; 예: COLMAP).
2. Dense reconstruction 또는 Gaussian Splatting 등으로 실제 입체 형상을 생성.
3. GLB 2.0로 내보낼 수 있는 메시/텍스처 생성 후 모델 기준 방향 정렬.
4. GLB를 다시 열어 본체 면·색·질감·실물 흠집 일치 여부 검수.
5. 모델로부터 360 회전 GIF/각도 JPG 렌더. 현재 서버 JPG는 원본 사진을 정렬·리사이즈한 값이며 **3D 렌더 JPG가 아닙니다.**
6. CUDA/NVIDIA GPU, WSL2, 사용 라이선스, 컨테이너 이미지, 처리 시간, VRAM, 실패 복구 검증.

Dockerfile은 CPU 기반 FastAPI/사진 처리만 설치합니다. 무거운 GPU 복원 엔진은 별도 승인·GPU 실증 이후 추가해야 합니다. 아직 `.env`의 `SPINSHOT_RECON_COMMAND`를 빈 값으로 두고 사용하세요. 이 경우 모델·GIF가 없는 것은 **오작동이 아니라 '엔진 미연결' 상태**입니다.

## 중요한 보안 기준

- 파일 출력 경로가 `/data` 아래 서버 생성 작업 디렉터리인지 확인합니다.
- 사용자의 파일명·명령을 쉘 입력으로 결합하지 않습니다.
- 원본 리퍼브 흠집·구성품 상태를 왜곡하거나 삭제하지 않습니다.
- 복원 실패 시 가짜 GLB, GIF 또는 3D 성공 상태를 등록하지 않습니다.
