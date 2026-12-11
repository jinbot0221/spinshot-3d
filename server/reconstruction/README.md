# v1.3.2 Windows Docker 3D 복원

## 기존 서버 업데이트

1. Docker Desktop에서 Linux 컨테이너를 사용합니다. 내장 OpenMVS 실행 파일은 x86-64용이며 AVX를 지원하는 CPU에서 동작합니다.
2. 서버 업데이트 ZIP을 기존 `START_ALL_QUICK.bat`이 있는 프로젝트 폴더에 풀어 같은 경로에 덮어씁니다. 기존 `server/.env`와 `server/runtime`은 그대로 사용합니다.
3. `START_ALL_QUICK.bat`을 실행합니다. 워커 이미지를 빌드할 때 COLMAP, OpenMVS, Blender와 JPG 배경 분리 모델을 내려받습니다. Windows에 표시된 Quick Tunnel 주소와 서버 토큰을 기존 앱 설정에서 사용합니다.
4. 앱에서 기존 작업을 열어 **최종 3D 생성 요청**을 다시 누릅니다. 기존 촬영 사진을 재사용할 수 있습니다. 생성 요청마다 별도 결과 폴더가 생깁니다.

`server/.env`의 `SPINSHOT_RECON_COMMAND`가 빈 값이면 새 Compose는 컨테이너 내장 CPU 엔진을 실행합니다. 값을 넣어 둔 환경은 지정한 실행 파일을 사용합니다.

## 처리 과정

- 소스 JPEG를 별도로 변환하고 EXIF 방향을 적용합니다. COLMAP CPU에서 각 사진의 특징점과 카메라 자세를 추정합니다.
- OpenMVS CPU에서 밀집 점군을 계산하고 표면 메시를 만든 뒤 여러 각도에서 촬영한 사진으로 텍스처를 입힙니다. 텍스처를 내장한 GLB 2.0 파일을 내보냅니다.
- Blender CPU 렌더러가 최종 GLB를 360° 돌려 촬영한 프레임을 500×500px GIF로 저장합니다. 회전 GIF 제한 용량은 1MB입니다.
- 상품을 고정하고 휴대폰을 이동하면서 인접 사진이 잘 겹치게 촬영하세요. 초안은 기본 20장, 최종은 기본 40장으로 설정되어 있습니다. 기존 손상·구성품 상세 사진은 메인 3D 복원 입력에서 제외합니다. 반사와 반복 무늬, 가려진 면에 따라 결과가 달라질 수 있습니다.
- U²-Net 소형 모델로 대표·각도 JPG와 일반 초안 JPG의 배경을 흰색으로 합성합니다. 피사체 분리가 불확실한 경우에는 원본 배경이 표시됩니다. 흠집·구성품 JPG는 원본 배경을 보존합니다. GLB 복원은 촬영 원본에서 진행하므로 배경 일부가 입체 표면에 포함될 수 있습니다.
- 도구 오류 또는 특징점 부족 시 생성된 JPG 및 유효한 GLB를 볼 수 있습니다. 작업 상태에 부분완료와 오류가 표시됩니다.

## 저장과 삭제

- 촬영 원본은 `server/runtime/tasks/<작업ID>/originals/`에 보관합니다.
- 결과 JPG, `<실물ID>_model.glb`, `<실물ID>_spin.gif`는 `server/runtime/tasks/<작업ID>/runs/<생성요청ID>/`에 보관합니다.
- 앱에서 **결과 검수 → 서버 결과 삭제**를 누르면 선택한 최종 결과의 서버 파일이 삭제됩니다. 촬영 원본, 다른 결과 버전, 휴대폰에 내려받은 파일은 보관됩니다.
- 앱에서 **사진 관리 → 선택 삭제 또는 전체 삭제**를 누르면 촬영 목록에서 빠지고 다음 생성에 반영됩니다. 이전 생성에 사용 중인 원본은 서버에 보관됩니다.
- **작업 목록 → 상품 삭제**는 해당 작업의 등록 정보, 촬영 원본 및 서버 결과를 삭제합니다. 워커가 처리 중이면 생성이 끝난 후 삭제를 재시도합니다.

## 배경 분리 모델

Docker 워커가 U²-Net 소형 모델 `u2netp.onnx`를 사용해 결과 JPG의 배경을 분리합니다. 모델의 SHA-256은 `309c8469258dda742793dce0ebea8e6dd393174f89934733ecc8b14c76f4ddd8`입니다. [U²-Net 원본 프로젝트](https://github.com/xuebinqin/U-2-Net) · [ONNX 모델 파일](https://github.com/danielgatis/rembg/releases/tag/v0.0.0) · [Apache 2.0 라이선스](https://github.com/xuebinqin/U-2-Net/blob/master/LICENSE)

## 사용자 지정 복원 프로그램

워커의 `SPINSHOT_RECON_COMMAND`가 가리키는 프로그램은 워커 Linux 컨테이너 안에서 실행되어야 합니다. 기존 `server/reconstruction` 마운트를 통해 프로그램을 제공할 수 있습니다.

```text
program --input <원본 복사본 폴더> --output <저장할 GLB 경로> --quality final
```

초안은 `--quality draft`를 사용합니다. 워커는 GLB 구조와 표면을 검사한 뒤 결과 목록에 올립니다.

- [COLMAP](https://colmap.github.io/)
- [OpenMVS v2.4.0](https://github.com/cdcseacave/openMVS/releases/tag/v2.4.0)
- [Blender](https://www.blender.org/)
