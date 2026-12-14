"""Docker 백그라운드 워커와 3D/이미지 출력 파이프라인.

* 초안/최종 작업은 서버에서 촬영 집합 스냅샷을 고정한 별도의 run 디렉터리를 사용합니다.
* 원본 JPG를 수정하지 않습니다. 대표/각도 JPG는 복사본으로만 만듭니다.
* **실제 3D 복원 엔진을 연결하지 않았다면 GLB·회전 GIF는 절대로 만들지 않습니다.**
  복원 실패 후 사진 JPG만 보존된 결과는 `partial` 상태로 저장합니다.
* 외부 복원 엔진은 명령행으로 전달되는 input/output/quality를 명시적으로 받아야 합니다.
  쉘을 통과하지 않아 문자열 명령 주입을 차단합니다.
"""
from __future__ import annotations
import json
import math
import shlex
import shutil
import subprocess
import tempfile
import time
from pathlib import Path
from PIL import Image, ImageDraw, ImageOps
from .background import white_background
from .config import Settings, from_env
from .db import connect, init_db

PHOTO_LABELS = ["main", "front", "left", "right", "back", "top"]
TURNTABLE_SCRIPT = Path("/opt/spinshot/render_turntable.py")


def jpg_square(source: Path, destination: Path, size: int = 500, max_bytes: int = 1_000_000, *, isolate=True):
    """원본 비율을 유지한 결과 JPG를 만들고 상품 사진에 흰 배경을 적용합니다."""
    with Image.open(source) as img:
        img = ImageOps.exif_transpose(img).convert("RGB")
        img.thumbnail((size, size), Image.Resampling.LANCZOS)
        if isolate:
            img = white_background(img)
        canvas = Image.new("RGB", (size, size), (255, 255, 255))
        canvas.paste(img, ((size - img.width)//2, (size - img.height)//2))
        destination.parent.mkdir(parents=True, exist_ok=True)
        for quality in (90, 83, 75, 65, 50, 36):
            canvas.save(destination, "JPEG", quality=quality, optimize=True)
            if destination.stat().st_size <= max_bytes:
                return
        raise RuntimeError(f"JPG 1MB 목표를 만족하지 못했습니다: {destination.name}")


def prepare_jpgs(items: list[dict], root: Path, output: Path, object_id: str, is_draft: bool) -> list[str]:
    """기존 photos 안의 명시된 각도만 이름을 붙여 내보냅니다. 각도를 추측하지 않습니다."""
    generated = []
    if not items:
        return generated
    if is_draft:
        # 실제 3D가 없는 경우 미리보기는 원본 사진임을 파일명으로 드러냅니다.
        name = "photo_preview.jpg"
        jpg_square(root / items[0]["relative_path"], output / name, isolate=items[0]["kind"] not in {"damage", "parts"})
        return [name]
    ordered = list(items)
    for i, tag in enumerate(PHOTO_LABELS):
        if tag == "main":
            item = next((x for x in ordered if x["kind"] == "main"), ordered[0])
        else:
            item = next((x for x in ordered if x["kind"] == tag), None)
        if item is None:
            continue
        filename = f"{object_id}_{i+1:02d}_{tag}.jpg"
        jpg_square(root / item["relative_path"], output / filename)
        generated.append(filename)
    # 손상/구성품은 미화하거나 지우지 않고, 별도 대표 500px 사본으로 제공합니다.
    for tag in ("damage", "parts"):
        for index, item in enumerate((x for x in ordered if x["kind"] == tag), start=1):
            name = f"{object_id}_{tag}_{index:02d}.jpg"
            jpg_square(root / item["relative_path"], output / name, isolate=False)
            generated.append(name)
    return generated


def validate_glb(path: Path):
    """GLB 시그니처·trimesh 지오메트리와 실제 입체면 존재 여부 검증."""
    if not path.is_file() or path.stat().st_size < 32:
        raise RuntimeError("복원 엔진이 GLB를 만들지 않았습니다")
    if path.open("rb").read(4) != b"glTF":
        raise RuntimeError("생성 파일이 유효한 GLB가 아닙니다")
    import trimesh
    scene = trimesh.load(path, force="scene")
    meshes = [m for m in scene.geometry.values() if isinstance(m, trimesh.Trimesh)]
    if not meshes or sum(len(m.faces) for m in meshes) == 0:
        raise RuntimeError("입체 메시가 없는 GLB입니다")
    # CPU 렌더러는 정점 색/재질 일부를 단순화합니다. 정확한 색상/흠집 확인은 원본 기준입니다.
    return scene


def gif_from_glb(path: Path, output: Path, width: int = 500, frames: int = 18):
    """3D 메시로부터 GIF 프레임을 생성합니다. 단순 이미지 회전으로 속이지 않습니다.

    GPU가 없는 Docker에서도 동작하는 삼각형 투영 방식이며 미세 텍스처의
    충실한 렌더러는 아닙니다. 실제 이미지의 품질 검수는 반드시 별도로 진행합니다.
    """
    import numpy as np
    import trimesh
    scene = validate_glb(path)
    # scene.dump()는 각 노드의 변환 행렬을 반영합니다.
    meshes = [m for m in scene.dump() if isinstance(m, trimesh.Trimesh) and len(m.faces)]
    mesh = trimesh.util.concatenate(meshes)
    vertices = mesh.vertices.astype("float64")
    faces = mesh.faces
    if len(faces) > 18000:
        # 렌더 성능을 위해 미리보기에만 면 일부를 사용. GLB 원본은 그대로입니다.
        pick = np.linspace(0, len(faces)-1, 18000, dtype=int)
        faces = faces[pick]
    if len(faces) == 0 or len(vertices) < 3:
        raise RuntimeError("렌더링할 메시가 없습니다")
    mid = (vertices.max(axis=0) + vertices.min(axis=0)) / 2
    vertices -= mid
    radius = np.max(np.ptp(vertices, axis=0)) or 1.0
    vertices /= radius
    try:
        colors = mesh.visual.to_color().face_colors[:, :3]
        if len(colors) != len(mesh.faces):
            raise ValueError("색상 갯수 불일치")
        if len(mesh.faces) != len(faces):
            colors = colors[pick]
    except Exception:
        colors = np.tile(np.array([185, 187, 189]), (len(faces), 1))
    renders = []
    for n in range(frames):
        theta = 2 * math.pi * n / frames
        rot = np.array([[math.cos(theta), 0, -math.sin(theta)], [0, 1, 0], [math.sin(theta), 0, math.cos(theta)]])
        v = vertices @ rot.T
        # 백페이스 제거 없이 painter's depth-sort; 표면에 투명도는 미적용.
        projected = v[:, :2] * (width * 0.73) + np.array([width/2, width/2])
        dep = v[faces, 2].mean(axis=1)
        frame = Image.new("RGB", (width, width), "white")
        draw = ImageDraw.Draw(frame)
        for idx in np.argsort(dep):
            face = faces[idx]
            pts = [(int(projected[j, 0]), int(width - projected[j, 1])) for j in face]
            color = tuple(int(v) for v in colors[idx])
            draw.polygon(pts, fill=color)
        renders.append(frame)
    save_spin_gif(renders, output)


def save_spin_gif(renders: list[Image.Image], output: Path):
    output.parent.mkdir(parents=True, exist_ok=True)
    temporary = output.with_suffix(".tmp.gif")
    try:
        for requested_count, colors in ((18, 96), (12, 64), (8, 48), (6, 32)):
            count = min(len(renders), requested_count)
            subset = [renders[i * len(renders) // count].quantize(colors=colors, dither=Image.Dither.NONE)
                      for i in range(count)]
            subset[0].save(temporary, save_all=True, append_images=subset[1:],
                           duration=round(2100 / count), loop=0, optimize=True, disposal=2)
            if temporary.stat().st_size <= 1_000_000:
                temporary.replace(output)
                return
    finally:
        temporary.unlink(missing_ok=True)
    raise RuntimeError("GIF를 1MB 이하로 만들지 못했습니다")


def render_final_gif(model: Path, output: Path):
    if not TURNTABLE_SCRIPT.is_file():
        gif_from_glb(model, output)
        return
    with tempfile.TemporaryDirectory(prefix="spinshot-rotation-") as temp:
        result = subprocess.run(
            ["blender", "--background", "--factory-startup", "--threads", "4", "--python-exit-code", "1",
             "--python", str(TURNTABLE_SCRIPT), "--", str(model), temp],
            capture_output=True, text=True, timeout=900,
        )
        files = sorted(Path(temp).glob("*.png"))
        if result.returncode or len(files) != 18:
            detail = (result.stderr or result.stdout).strip()[-500:]
            raise RuntimeError(f"GLB 회전 렌더링 실패: {detail}")
        renders = []
        for file in files:
            with Image.open(file) as rgba:
                image = rgba.convert("RGBA")
                white = Image.new("RGB", image.size, "white")
                white.paste(image, mask=image.getchannel("A"))
                renders.append(white)
        save_spin_gif(renders, output)


def reconstruct(settings: Settings, kind: str, inputs: list[dict], run_dir: Path,
                object_id: str) -> tuple[str, str]:
    """독립 3D 복원 도구를 호출. 설정이 없다면 성공했다고 가장하지 않습니다."""
    if not settings.reconstruct_command:
        raise RuntimeError("3D 복원 엔진 미설정: SPINSHOT_RECON_COMMAND 필요 (실물 JPG만 생성됨)")
    angles = [item for item in inputs if item["kind"] not in ("damage", "parts")]
    if len(angles) < 3:
        raise RuntimeError("복원 가능한 각도 사진이 부족합니다")
    name = f"{object_id}_{'draft' if kind == 'draft' else 'model'}.glb"
    target = run_dir / name
    temporary = run_dir / f".{target.stem}.tmp.glb"
    args = shlex.split(settings.reconstruct_command)
    if not args:
        raise RuntimeError("유효하지 않은 복원 명령")
    temporary.unlink(missing_ok=True)
    try:
        with tempfile.TemporaryDirectory(prefix="spinshot-angles-") as temp:
            for i, item in enumerate(angles):
                shutil.copyfile(settings.data_dir / item["relative_path"], Path(temp) / f"{i:04d}.jpg")
            result = subprocess.run(args + ["--input", temp, "--output", str(temporary),
                                            "--quality", kind], capture_output=True, text=True, timeout=2400)
        if result.returncode:
            detail = result.stderr.strip()
            if len(detail) > 750:
                detail = detail[:220] + "\n…\n" + detail[-500:]
            raise RuntimeError(f"3D 복원 실패(code {result.returncode}): {detail}")
        validate_glb(temporary)
        temporary.replace(target)
    finally:
        temporary.unlink(missing_ok=True)
    notice = ""
    if "SPINSHOT_FOREGROUND_UNCERTAIN" in result.stdout.splitlines():
        notice = "상품과 배경을 구분하기 어려워 복원된 표면을 그대로 사용했습니다. 바닥과 주변을 확인해 주세요."
    return name, notice


def claim_next(settings: Settings):
    """한 워커가 결과물 버전을 한 번만 처리하도록 DB 작업을 선점합니다."""
    with connect(settings.data_dir) as c:
        row = c.execute("""SELECT * FROM runs WHERE status='queued'
                           ORDER BY CASE WHEN kind='final' THEN 0 ELSE 1 END, created_at,id LIMIT 1""").fetchone()
        if not row:
            return None
        c.execute("UPDATE runs SET status='processing' WHERE id=? AND status='queued'", (row["id"],))
        task = c.execute("SELECT * FROM tasks WHERE id=?", (row["task_id"],)).fetchone()
        return dict(row), dict(task)


def process_one(settings: Settings) -> bool:
    claimed = claim_next(settings)
    if claimed is None:
        return False
    run, task = claimed
    tid, rid = run["task_id"], run["id"]
    out = settings.data_dir / "tasks" / tid / "runs" / rid
    out.mkdir(parents=True, exist_ok=True)
    names = []
    error = ""
    notice = ""
    try:
        photos = json.loads(run["photo_snapshot"])
        names = prepare_jpgs(photos, settings.data_dir, out, task["object_id"], run["kind"] == "draft")
        try:
            glb, notice = reconstruct(settings, run["kind"], photos, out, task["object_id"])
            names.append(glb)
            # 최종 결과에만 실제 모델에서 유도한 회전 GIF를 생성합니다.
            if run["kind"] == "final":
                gif_name = f"{task['object_id']}_spin.gif"
                render_final_gif(out / glb, out / gif_name)
                names.append(gif_name)
        except Exception as ex:
            # 사진만 존재하면 partial. GLB 성공 후 GIF만 실패한 경우도 partial.
            error = str(ex)[:1000]
    except Exception as ex:
        error = f"이미지 처리 실패: {str(ex)}"[:1000]
    status = "ready" if not error else "partial" if names else "failed"
    # 별도의 결과 디렉터리 사용: 이전/이후 작업의 산출물이 섞이지 않습니다.
    with connect(settings.data_dir) as c:
        c.execute("UPDATE runs SET status=?,error=?,artifacts_json=?,finished_at=CURRENT_TIMESTAMP WHERE id=?",
                  (status, (error or notice), json.dumps(names, ensure_ascii=False), rid))
    return True


def worker_loop(settings: Settings | None = None, poll_seconds: int = 3):
    settings = settings or from_env()
    init_db(settings.data_dir)
    # 워커가 재시작되면 전원 차단으로 중단된 처리 요청을 재시도합니다.
    with connect(settings.data_dir) as c:
        c.execute("UPDATE runs SET status='queued' WHERE status='processing'")
    print("SpinShot worker ready.", flush=True)
    while True:
        if not process_one(settings):
            time.sleep(poll_seconds)


if __name__ == "__main__":
    worker_loop()
