from dataclasses import replace
from pathlib import Path
import sys
import io
import subprocess
from uuid import uuid4
import pytest
from PIL import Image
from spinshot.config import Settings
from spinshot.processor import gif_from_glb, validate_glb, jpg_square, process_one
from test_api import TOKEN, auth, add_photo, make_task, run, jpg, client


def test_jpg_output_white_margins(tmp_path):
    source = tmp_path / "orig.jpg"
    source.write_bytes(jpg(size=(600,800)))
    target = tmp_path / "output.jpg"
    jpg_square(source, target)
    with Image.open(target) as im:
        assert im.size == (500,500)
        assert im.getpixel((0,0)) == (255,255,255)
    assert target.stat().st_size < 1_000_000


def test_fake_glb_rejected(tmp_path):
    file = tmp_path / "invalid.glb"
    file.write_bytes(b"FAKE_GLTF"*40)
    try: validate_glb(file)
    except RuntimeError: pass
    else: raise AssertionError("유효하지 않은 GLB accepted")


def test_real_mesh_glb_gif_generated(tmp_path):
    import trimesh
    mesh = trimesh.creation.box(extents=(1.0, 1.7, 0.5))
    mesh.visual.vertex_colors = [230, 140, 60, 255]
    file = tmp_path / "test_mesh.glb"
    mesh.export(file)
    validate_glb(file)
    output = tmp_path / "spin.gif"
    gif_from_glb(file, output)
    with Image.open(output) as im:
        assert im.format == "GIF"
        assert im.size == (500,500)
        assert getattr(im, "n_frames", 1) > 1
    assert output.stat().st_size <= 1_000_000


@pytest.mark.parametrize("uncertain", [False, True])
def test_reconstruction_adapter_end_to_end(client, tmp_path, uncertain):
    """테스트 전용 기하학 GLB 출력기를 사용해, 외부 엔진 연결 계약의 동작만 검증."""
    app, config = client
    task = make_task(app)
    for k in ("base", "upper", "front"):
        add_photo(app, task, kind=k)
    result, body = run(app, task, "final", 3)
    assert result.status_code == 200
    script = tmp_path / "test_recon.py"
    script.write_text('''import argparse
import trimesh
p=argparse.ArgumentParser();p.add_argument('--input');p.add_argument('--output');p.add_argument('--quality');a=p.parse_args()
m=trimesh.creation.box(extents=(1,1,1));m.visual.vertex_colors=[50,120,220,255];m.export(a.output)
''',encoding="utf8")
    if uncertain:
        with script.open("a", encoding="utf8") as fixture:
            fixture.write('print("SPINSHOT_FOREGROUND_UNCERTAIN")\n')
    configured = replace(config, reconstruct_command=f"{sys.executable} {script}")
    assert process_one(configured)
    runs = app.get(f"/v1/tasks/{task['id']}/runs", headers=auth()).json()
    assert runs[0]["status"] == "ready"
    if uncertain:
        assert "상품과 배경을 구분하기 어려워" in runs[0]["error"]
    else:
        assert not runs[0]["error"]
    assert any(x.endswith(".glb") for x in runs[0]["artifacts"])
    assert any(x.endswith(".gif") for x in runs[0]["artifacts"])
    for filename in runs[0]["artifacts"]:
        out = app.get(f"/v1/tasks/{task['id']}/runs/{body['id']}/files/{filename}",headers=auth())
        assert out.status_code == 200
