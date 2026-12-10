"""Recover a textured mesh from overlapping JPEGs with CPU COLMAP and OpenMVS."""
from __future__ import annotations

import argparse
import os
from pathlib import Path
import subprocess
import tempfile
import time

import numpy as np
from PIL import Image, ImageOps
import trimesh


def prepare_images(source: Path, target: Path, max_size: int) -> tuple[int, bool]:
    target.mkdir()
    files = sorted(source.glob("*.jpg"))
    if len(files) < 6:
        raise RuntimeError("겹치는 각도 사진이 6장 이상 필요합니다.")
    sizes = set()
    for index, path in enumerate(files):
        with Image.open(path) as original:
            photo = ImageOps.exif_transpose(original).convert("RGB")
            photo.thumbnail((max_size, max_size), Image.Resampling.LANCZOS)
            sizes.add(photo.size)
            photo.save(target / f"{index:04d}.jpg", quality=93)
    return len(files), len(sizes) == 1


def camera_frames(images_txt: Path) -> list[tuple[str, np.ndarray, np.ndarray]]:
    # COLMAP stores alternating image-pose and 2D observation lines.
    lines = [line for line in images_txt.read_text().splitlines() if not line.startswith("#")]
    result = []
    for line in lines[::2]:
        _, qw, qx, qy, qz, tx, ty, tz, _, name = line.split(maxsplit=9)
        rotation = trimesh.transformations.quaternion_matrix(
            [float(qw), float(qx), float(qy), float(qz)]
        )[:3, :3]
        result.append((name, -rotation.T @ np.array([float(tx), float(ty), float(tz)]), -rotation[1]))
    return sorted(result, key=lambda frame: frame[0])


def export_model(mesh_file: Path, frames: list, output: Path) -> None:
    scene = trimesh.load(mesh_file, force="scene", process=False)
    meshes = []
    for node in scene.graph.nodes_geometry:
        transform, geometry = scene.graph[node]
        mesh = scene.geometry[geometry].copy().apply_transform(transform)
        if mesh.faces.size:
            if getattr(getattr(mesh.visual, "material", None), "image", None) is None:
                raise RuntimeError("복원 메시의 사진 텍스처를 읽지 못했습니다.")
            meshes.append(mesh)
    if not meshes:
        raise RuntimeError("복원된 표면 메시가 없습니다.")

    center = scene.bounds.mean(axis=0)
    up = np.sum([frame[2] for frame in frames], axis=0)
    if np.linalg.norm(up) < 1e-6:
        up = frames[0][2]
    up = up / np.linalg.norm(up)
    front = frames[0][1] - center
    front = front - np.dot(front, up) * up
    if np.linalg.norm(front) < 1e-6:
        front = np.cross(np.eye(3)[np.argmin(np.abs(up))], up)
    front = front / np.linalg.norm(front)
    axes = np.stack([np.cross(up, front), up, front])

    transform = np.eye(4)
    transform[:3, :3] = axes
    transform[:3, 3] = -axes @ center
    oriented = trimesh.Scene([mesh.apply_transform(transform) for mesh in meshes])
    bounds = np.ptp(oriented.bounds, axis=0)
    if not np.isfinite(bounds).all() or bounds.min() <= bounds.max() * 0.001:
        raise RuntimeError("복원 결과에 충분한 입체 깊이가 없습니다.")
    model = trimesh.exchange.gltf.export_glb(oriented)
    if len(model) > 70_000_000:
        raise RuntimeError("복원 모델이 앱의 70MB 표시 한도를 초과합니다.")
    output.write_bytes(model)


def reconstruct(source: Path, output: Path, quality: str) -> None:
    draft = quality == "draft"
    threads = str(max(1, min(4, os.cpu_count() or 1)))
    max_size = 1000 if draft else 1600
    deadline = time.monotonic() + 39 * 60
    environ = dict(os.environ, QT_QPA_PLATFORM="offscreen", OMP_NUM_THREADS=threads,
                   OPENBLAS_NUM_THREADS=threads)

    with tempfile.TemporaryDirectory(prefix="spinshot-mvs-") as temp:
        root = Path(temp)

        def run(stage: str, *argv: str) -> None:
            log = root / "stage.log"
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                raise RuntimeError(f"{stage}에서 복원 시간 제한을 초과했습니다.")
            try:
                with log.open("wb") as stream:
                    subprocess.run(argv, cwd=root, env=environ, stdout=stream,
                                   stderr=subprocess.STDOUT, check=True, timeout=remaining)
            except (OSError, subprocess.SubprocessError) as exc:
                with log.open("rb") as stream:
                    stream.seek(max(0, log.stat().st_size - 2500))
                    tail = stream.read().decode(errors="replace").strip()
                detail = "\n".join(tail.splitlines()[-8:])
                raise RuntimeError(f"{stage} 실패 ({exc.__class__.__name__}): {detail}") from exc

        total, same_size = prepare_images(source, root / "images", max_size)
        (root / "sparse").mkdir()
        (root / "poses").mkdir()
        run("사진 특징 추출", "colmap", "feature_extractor",
            "--database_path", "features.db", "--image_path", "images",
            "--ImageReader.camera_model", "SIMPLE_RADIAL", "--ImageReader.single_camera", str(int(same_size)),
            "--SiftExtraction.use_gpu", "0", "--SiftExtraction.num_threads", threads,
            "--SiftExtraction.max_num_features", "6000")
        run("사진 겹침 정합", "colmap", "exhaustive_matcher", "--database_path", "features.db",
            "--SiftMatching.use_gpu", "0", "--SiftMatching.num_threads", threads)
        run("카메라 자세 추정", "colmap", "mapper", "--database_path", "features.db",
            "--image_path", "images", "--output_path", "sparse",
            "--Mapper.num_threads", threads, "--Mapper.multiple_models", "0")
        if not (root / "sparse/0/images.bin").is_file():
            raise RuntimeError("사진 사이의 공통 특징을 찾지 못했습니다. 상품을 고정하고 사진이 겹치도록 다시 촬영하세요.")
        run("카메라 자세 변환", "colmap", "model_converter", "--input_path", "sparse/0",
            "--output_path", "poses", "--output_type", "TXT")
        frames = camera_frames(root / "poses/images.txt")
        if len(frames) < max(6, (total + 1) // 2):
            raise RuntimeError(f"각도가 충분히 연결되지 않았습니다 ({len(frames)}/{total}장).")
        run("사진 왜곡 보정", "colmap", "image_undistorter", "--image_path", "images",
            "--input_path", "sparse/0", "--output_path", "dense", "--output_type", "COLMAP",
            "--max_image_size", str(max_size))
        run("밀집 복원 준비", "InterfaceCOLMAP", "-i", "dense", "--image-folder", str(root / "dense/images"),
            "-o", "scene.mvs", "--max-threads", threads)
        run("밀집 표면 점 계산", "DensifyPointCloud", "-i", "scene.mvs", "-o", "points.mvs",
            "--max-threads", threads, "--resolution-level", "1", "--max-resolution", str(max_size),
            "--min-resolution", "400", "--number-views", "4", "--sub-resolution-levels", "1",
            "--geometric-iters", "1", "--tower-mode", "0", "--remove-dmaps", "1")
        run("입체 표면 생성", "ReconstructMesh", "-i", "points.mvs", "-o", "surface.mvs",
            "--max-threads", threads, "--target-face-num", "16000" if draft else "60000")
        run("원본 사진 텍스처 입히기", "TextureMesh", "-i", "points.mvs", "-m", "surface.ply", "-o", "textured.mvs",
            "--max-threads", threads, "--export-type", "obj", "--max-texture-size", "2048",
            "--global-seam-leveling", "0", "--local-seam-leveling", "0",
            "--empty-color", "10526880")
        export_model(root / "textured.obj", frames, output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--quality", choices=("draft", "final"), required=True)
    args = parser.parse_args()
    try:
        reconstruct(args.input, args.output, args.quality)
    except RuntimeError as error:
        raise SystemExit(str(error)) from error
