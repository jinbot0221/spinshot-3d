"""실제로 FastAPI/SQLite/이미지 파일을 사용해 API를 검증하는 통합 테스트."""
import hashlib
import io
import json
from pathlib import Path
from uuid import uuid4

from fastapi.testclient import TestClient
from PIL import Image
import pytest

from spinshot.api import create_app
from spinshot.config import Settings
from spinshot.processor import claim_next, process_one
from spinshot.db import connect

TOKEN = "spinshot-test-token-must-be-random-and-long"


@pytest.fixture
def client(tmp_path):
    settings = Settings(data_dir=tmp_path, api_token=TOKEN, min_draft_photos=2,
                        min_final_photos=3)
    with TestClient(create_app(settings)) as app:
        yield app, settings


def auth():
    return {"Authorization": f"Bearer {TOKEN}"}


def jpg(rgb=(150, 75, 20), size=(600, 800)):
    stream = io.BytesIO()
    Image.new("RGB", size, rgb).save(stream, "JPEG", quality=89)
    return stream.getvalue()


def make_task(app, object_id="LK025"):
    body = {"id": str(uuid4()), "object_id": object_id, "name": "에어프라이어", "sku": "AF-5L"}
    r = app.post("/v1/tasks", headers=auth(), json=body)
    assert r.status_code == 200, r.text
    return body


def add_photo(app, task, kind="base", image=None, photo_id=None, sha=None):
    image = image if image is not None else jpg()
    photo_id = photo_id or str(uuid4())
    sha = sha or hashlib.sha256(image).hexdigest()
    r = app.post(f"/v1/tasks/{task['id']}/photos", headers=auth(),
                 data={"photo_id": photo_id, "sha256": sha, "kind": kind},
                 files={"image": ("photo.jpg", image, "image/jpeg")})
    return r, photo_id, image


def run(app, task, kind, version, request_id=None):
    body = {"id": request_id or str(uuid4()), "kind": kind, "source_version": version}
    return app.post(f"/v1/tasks/{task['id']}/runs", headers=auth(), json=body), body


def test_health_and_auth(client):
    app, s = client
    assert app.get("/health").json() == {"status": "ok"}
    assert app.get("/v1/tasks").status_code == 401
    assert app.get("/v1/tasks", headers={"Authorization": "Bearer WRONG"}).status_code == 401
    assert app.get("/v1/tasks", headers=auth()).status_code == 200


def test_create_task_idempotent_and_object_conflict(client):
    app, _ = client
    t = make_task(app)
    assert app.post("/v1/tasks", json=t, headers=auth()).status_code == 200
    t2 = {**t, "id": str(uuid4())}
    assert app.post("/v1/tasks", json=t2, headers=auth()).status_code == 409
    assert app.get(f"/v1/tasks/{t['id']}", headers=auth()).json()["version"] == 0
    assert len(app.get("/v1/tasks", headers=auth()).json()) == 1


@pytest.mark.parametrize("bad", ["../target", "A/B", "", "C:\\test", ".hidden"])
def test_reject_unsafe_object_id(client, bad):
    app, _ = client
    r = app.post("/v1/tasks", json={"id": str(uuid4()), "name": "x", "object_id": bad}, headers=auth())
    assert r.status_code == 422


def test_photo_sha_format_and_idempotency(client):
    app, settings = client
    t = make_task(app)
    x, pid, b = add_photo(app, t, "base")
    assert x.status_code == 200 and x.json()["status"] == "uploaded"
    assert app.get(f"/v1/tasks/{t['id']}", headers=auth()).json()["version"] == 1
    z, _, _ = add_photo(app, t, "base", photo_id=pid, image=b)
    assert z.json()["status"] == "already_uploaded"
    assert app.get(f"/v1/tasks/{t['id']}", headers=auth()).json()["version"] == 1
    z, _, _ = add_photo(app, t, "upper", photo_id=pid, image=b)
    assert z.status_code == 409
    z, _, _ = add_photo(app, t, "base", image=b"NOT-JPEG")
    assert z.status_code == 422
    z, _, _ = add_photo(app, t, "base", image=b, sha="0" * 64)
    assert z.status_code == 422
    z, _, _ = add_photo(app, t, "FAKE", image=b)
    assert z.status_code == 422
    dest = settings.data_dir / "tasks" / t["id"] / "originals" / f"{pid}.jpg"
    assert dest.read_bytes() == b


def test_too_large_and_image_too_small(client):
    app, s = client
    t = make_task(app)
    too_large = b"\xff\xd8\xff" + b"0" * (s.max_photo_bytes + 1)
    res, _, _ = add_photo(app, t, image=too_large)
    assert res.status_code == 413
    res, _, _ = add_photo(app, t, image=jpg(size=(100, 100)))
    assert res.status_code == 422


def test_draft_version_snapshot_continue_and_partial(client):
    app, settings = client
    t = make_task(app)
    add_photo(app, t, kind="main")
    assert run(app, t, "draft", 1)[0].status_code == 422
    add_photo(app, t, kind="upper")
    res, body = run(app, t, "draft", 2)
    assert res.status_code == 200 and res.json()["status"] == "queued"
    # 초안 생성 중에도 원본 사진 추가 가능. 기존 초안 스냅샷은 2장으로 고정.
    add_photo(app, t, kind="damage")
    older = app.post(f"/v1/tasks/{t['id']}/runs", headers=auth(), json={**body, "source_version": 3})
    assert older.status_code == 409
    assert process_one(settings) is True
    assert process_one(settings) is False
    reports = app.get(f"/v1/tasks/{t['id']}/runs", headers=auth()).json()
    assert reports[0]["source_version"] == 2
    assert reports[0]["status"] == "partial"
    assert reports[0]["artifacts"] == ["photo_preview.jpg"]
    assert "3D 복원 엔진 미설정" in reports[0]["error"]
    path = f"/v1/tasks/{t['id']}/runs/{body['id']}/files/photo_preview.jpg"
    assert app.get(path).status_code == 401
    file = app.get(path, headers=auth())
    assert file.status_code == 200
    with Image.open(io.BytesIO(file.content)) as im:
        assert im.size == (500, 500)
    assert app.get(path.replace("photo_preview.jpg", "../../originals/test.jpg"), headers=auth()).status_code in (404, 422)


def test_final_images_preserve_original_and_no_fake_3d(client):
    app, settings = client
    t = make_task(app)
    photo_original = jpg((22, 77, 129))
    add_photo(app, t, kind="main", image=photo_original)
    add_photo(app, t, kind="front")
    add_photo(app, t, kind="damage")
    res, body = run(app, t, "final", 3)
    assert res.status_code == 200
    assert process_one(settings) is True
    reports = app.get(f"/v1/tasks/{t['id']}/runs", headers=auth()).json()
    result = reports[0]
    assert result["status"] == "partial"
    assert any("main.jpg" in f for f in result["artifacts"])
    assert any("front.jpg" in f for f in result["artifacts"])
    assert any("damage" in f for f in result["artifacts"])
    assert all(not f.endswith((".glb", ".gif")) for f in result["artifacts"])
    for fname in result["artifacts"]:
        response = app.get(f"/v1/tasks/{t['id']}/runs/{body['id']}/files/{fname}", headers=auth())
        assert response.status_code == 200
        with Image.open(io.BytesIO(response.content)) as im:
            assert im.size == (500, 500)
        assert len(response.content) <= 1_000_000
    # 원본 픽셀 바뀌지 않고 bytes 자체 보존
    assert (settings.data_dir / "tasks" / t["id"] / "originals").is_dir()
    assert photo_original in [p.read_bytes() for p in (settings.data_dir/"tasks"/t["id"]/"originals").iterdir()]


def test_run_stale_version_and_auth_download(client):
    app, settings = client
    t = make_task(app)
    for i in range(3):
        add_photo(app, t, kind="base")
    assert run(app, t, "final", 2)[0].status_code == 409
    r, body = run(app, t, "final", 3)
    assert r.status_code == 200
    assert app.post(f"/v1/tasks/{t['id']}/runs", json=body, headers=auth()).status_code == 200
    assert app.get(f"/v1/tasks/{t['id']}/runs/{uuid4()}/files/a.jpg", headers=auth()).status_code == 404


def test_photo_duplicate_blob_rejection_missing_file(client):
    app, settings = client
    t = make_task(app)
    r, photoid, content = add_photo(app, t)
    (settings.data_dir / "tasks" / t["id"] / "originals" / f"{photoid}.jpg").unlink()
    rr, _, _ = add_photo(app, t, image=content, photo_id=photoid)
    assert rr.status_code == 409


def test_photo_exclusion_keeps_old_original_for_snapshots(client):
    app, s = client
    t = make_task(app)
    p1, pid, b = add_photo(app, t)
    _, other, _ = add_photo(app, t, image=jpg((55, 10, 80)))
    assert run(app, t, "draft", 2)[0].status_code == 200
    r = app.delete(f"/v1/tasks/{t['id']}/photos/{pid}", headers=auth())
    assert r.status_code == 200
    assert app.delete(f"/v1/tasks/{t['id']}/photos/{pid}", headers=auth()).status_code == 200
    details = app.get(f"/v1/tasks/{t['id']}", headers=auth()).json()
    assert details["version"] == 3
    assert [p["id"] for p in details["photos"]] == [other]
    assert (s.data_dir / "tasks" / t["id"] / "originals" / f"{pid}.jpg").read_bytes() == b


def test_delete_unreferenced_photo_and_block_late_upload(client):
    app, s = client
    task = make_task(app)
    other = make_task(app, "LK026")
    _, pid, original = add_photo(app, task)
    _, other_pid, other_original = add_photo(app, other)
    future_id = str(uuid4())
    path = f"/v1/tasks/{task['id']}"

    assert app.delete(f"{path}/photos/{future_id}", headers=auth()).status_code == 200
    assert add_photo(app, task, photo_id=future_id)[0].status_code == 410
    for _ in range(2):
        assert app.delete(f"{path}/photos/{pid}", headers=auth()).status_code == 200

    assert add_photo(app, task, photo_id=pid, image=original)[0].status_code == 409
    deleted = app.get(path, headers=auth()).json()
    assert deleted["version"] == 2 and deleted["photos"] == []
    assert not (s.data_dir / "tasks" / task["id"] / "originals" / f"{pid}.jpg").exists()
    assert (s.data_dir / "tasks" / other["id"] / "originals" / f"{other_pid}.jpg").read_bytes() == other_original


def test_delete_completed_result_preserves_originals_and_other_runs(client, monkeypatch):
    from spinshot import api

    app, settings = client
    task = make_task(app)
    _, photo_id, original = add_photo(app, task)
    add_photo(app, task, kind="front")
    add_photo(app, task, kind="top")
    _, previous = run(app, task, "draft", 3)
    assert process_one(settings)
    _, result = run(app, task, "final", 3)
    path = f"/v1/tasks/{task['id']}/runs"
    result_path = f"{path}/{result['id']}"
    file_path = f"{result_path}/files/{task['object_id']}_01_main.jpg"
    task_dir = settings.data_dir / "tasks" / task["id"]
    result_dir = task_dir / "runs" / result["id"]

    assert app.delete(result_path).status_code == 401
    assert app.delete(result_path, headers=auth()).status_code == 409
    assert process_one(settings)
    assert app.get(file_path, headers=auth()).status_code == 200

    def deny_cleanup(_directory):
        raise PermissionError("test filesystem failure")

    with monkeypatch.context() as patch:
        patch.setattr(api.shutil, "rmtree", deny_cleanup)
        assert app.delete(result_path, headers=auth()).status_code == 503
    assert app.get(file_path, headers=auth()).status_code == 404
    assert result_dir.is_dir()

    for _ in range(2):
        assert app.delete(result_path, headers=auth()).json() == {"id": result["id"], "status": "deleted"}
    assert not result_dir.exists()
    assert (task_dir / "originals" / f"{photo_id}.jpg").read_bytes() == original
    listed = app.get(path, headers=auth()).json()
    assert [entry["id"] for entry in listed] == [previous["id"]]
    assert app.post(path, headers=auth(), json=result).json()["status"] == "deleted"
    assert process_one(settings) is False


def test_delete_product_removes_its_data_and_allows_reregistering_object_id(client):
    app, settings = client
    task = make_task(app)
    other = make_task(app, object_id="OTHER")
    _, other_photo_id, other_bytes = add_photo(app, other)
    for kind in ("base", "front", "top"):
        add_photo(app, task, kind=kind)

    res, completed = run(app, task, "final", 3)
    assert res.status_code == 200
    assert process_one(settings)
    res, active = run(app, task, "final", 3)
    assert res.status_code == 200
    assert claim_next(settings)[0]["id"] == active["id"]

    path = f"/v1/tasks/{task['id']}"
    output = settings.data_dir / "tasks" / task["id"]
    assert (output / "runs" / completed["id"]).is_dir()
    assert app.delete(path).status_code == 401
    assert app.delete(path, headers=auth()).status_code == 409
    assert output.is_dir()
    with connect(settings.data_dir) as db:
        db.execute("UPDATE runs SET status='queued' WHERE id=?", (active["id"],))

    for _ in range(2):
        assert app.delete(path, headers=auth()).json()["status"] == "deleted"
    assert not output.exists()
    assert claim_next(settings) is None
    assert app.get(path, headers=auth()).status_code == 404
    assert app.get(f"{path}/runs", headers=auth()).status_code == 404
    assert app.post("/v1/tasks", headers=auth(), json=task).status_code == 410
    assert make_task(app, object_id=task["object_id"])["id"] != task["id"]
    other_path = settings.data_dir / "tasks" / other["id"] / "originals" / f"{other_photo_id}.jpg"
    assert other_path.read_bytes() == other_bytes


def test_delete_product_retries_cleanup_and_stops_late_registration(client, monkeypatch):
    from spinshot import api

    app, settings = client
    task = make_task(app)
    add_photo(app, task)
    path = f"/v1/tasks/{task['id']}"
    output = settings.data_dir / "tasks" / task["id"]

    def deny_cleanup(_directory):
        raise PermissionError("test filesystem failure")

    with monkeypatch.context() as patch:
        patch.setattr(api.shutil, "rmtree", deny_cleanup)
        assert app.delete(path, headers=auth()).status_code == 503
    assert output.is_dir()
    assert app.get(path, headers=auth()).status_code == 404
    assert app.post("/v1/tasks", headers=auth(), json=task).status_code == 410
    assert app.delete(path, headers=auth()).status_code == 200
    assert not output.exists()

    never_synced = {**task, "id": str(uuid4())}
    assert app.delete(f"/v1/tasks/{never_synced['id']}", headers=auth()).status_code == 200
    assert app.post("/v1/tasks", headers=auth(), json=never_synced).status_code == 410
