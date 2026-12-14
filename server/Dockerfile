# 1) 초경량 Linux Python 컨테이너 (Windows Docker Desktop의 WSL2 엔진에서 실행)
FROM python:3.12-slim-trixie AS base

# 2) 불필요한 .pyc 생성과 표준 출력 버퍼링 비활성화
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1
WORKDIR /app

# 3) 서버 라이브러리 설치. 네트워크 연결은 첫 Docker 빌드에만 필요
COPY requirements.txt /app/requirements.txt
RUN python -m pip install --no-cache-dir -r requirements.txt

# 4) API/워커 기본 실행은 compose.yaml에서 각각 분리해 설정
EXPOSE 8000
CMD ["python", "-m", "uvicorn", "spinshot.main:factory", "--factory", "--host", "0.0.0.0", "--port", "8000"]

# 복원 도구는 worker 이미지에만 설치합니다.
FROM base AS reconstruction
RUN sed -i 's|http://deb.debian.org|https://deb.debian.org|g' /etc/apt/sources.list.d/debian.sources \
    && apt-get update \
    && apt-get install -y --no-install-recommends colmap blender libgomp1 python3-numpy \
    && rm -rf /var/lib/apt/lists/*

FROM base AS openmvs
ADD --checksum=sha256:7104ae1ddd6ca38fbca9e0e4a70b20af59e21e0b497eb7181c864fbf38ca8d00 \
    https://github.com/cdcseacave/openMVS/releases/download/v2.4.0/OpenMVS_Ubuntu_x64.zip /tmp/openmvs.zip
RUN python -m zipfile -e /tmp/openmvs.zip /tmp/openmvs \
    && install -D -m 755 /tmp/openmvs/InterfaceCOLMAP /opt/openmvs/bin/InterfaceCOLMAP \
    && install -m 755 /tmp/openmvs/DensifyPointCloud /tmp/openmvs/ReconstructMesh /tmp/openmvs/TextureMesh /opt/openmvs/bin/

FROM scratch AS worker_sources
COPY --chmod=0755 reconstruction/reconstruct.py reconstruction/render_turntable.py /opt/spinshot/
COPY spinshot /app/spinshot

FROM reconstruction AS worker
COPY --from=openmvs /opt/openmvs/bin/ /usr/local/bin/
RUN python -m pip install --no-cache-dir onnxruntime==1.23.2
RUN install -d -m 0755 /opt/spinshot
ADD --chmod=0644 --checksum=sha256:309c8469258dda742793dce0ebea8e6dd393174f89934733ecc8b14c76f4ddd8 \
    https://github.com/danielgatis/rembg/releases/download/v0.0.0/u2netp.onnx /opt/spinshot/u2netp.onnx
COPY --from=worker_sources / /
ENV PYTHONPATH=/app

FROM base AS api
COPY spinshot /app/spinshot
