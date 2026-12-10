"""SpinShot Android 전용 FastAPI: 인증·작업·사진·3D 요청·아티팩트 다운로드.

보안/무결성 원칙:
  1. 클라이언트 UUID는 서버에서 형식 검사하고 파일 시스템 경로로 직접 사용하지 않습니다.
  2. 업로드는 크기, SHA-256, 실제 JPEG 디코딩 모두 검증합니다.
  3. 동일 사진 ID의 재전송은 멱등 처리, 내용 변경은 HTTP 409.
  4. 초안/최종 실행마다 '촬영 버전의 스냅샷'을 고정하여 과거 작업이 최신 작업을 덮지 않습니다.
  5. 원본 이미지·산출물 다운로드는 모두 같은 토큰 인증 필요. 임시 외부 테스트는 강력한 비밀값 사용, 운영용 공개는 추가 보안 검수 필요.
"""
from __future__ import annotations
from contextlib import asynccontextmanager
import hashlib
import hmac
import io
import json
import re
import shutil
from pathlib import Path
from typing import Literal
from uuid import UUID

from fastapi import Depends, FastAPI, File, Form, Header, HTTPException, UploadFile
from fastapi.responses import FileResponse
from PIL import Image, UnidentifiedImageError
from pydantic import BaseModel, Field

from .config import Settings, from_env
from .db import connect, init_db


class TaskCreate(BaseModel):
    id: UUID
    object_id: str = Field(min_length=1, max_length=90, pattern=r"^[A-Za-z0-9][A-Za-z0-9_-]{0,89}$")
    name: str = Field(min_length=1, max_length=180)
    sku: str = Field(default="", max_length=100)


class RunCreate(BaseModel):
    id: UUID
    kind: Literal["draft", "final"]
    source_version: int = Field(ge=1)


def create_app(settings: Settings | None = None) -> FastAPI:
    settings = settings or from_env()

    @asynccontextmanager
    async def lifespan(app: FastAPI):
        init_db(settings.data_dir)
        yield

    app = FastAPI(title="LASTORE SpinShot 3D Private API", version="1.3.2", lifespan=lifespan,
                  docs_url=None, redoc_url=None, openapi_url=None)

    def require_staff(authorization: str = Header(default="")):
        # Android Keystore에 저장한 토큰을 Authorization Bearer로 전달합니다.
        prefix = "Bearer "
        if not authorization.startswith(prefix) or not hmac.compare_digest(
                authorization[len(prefix):], settings.api_token):
            raise HTTPException(401, "직원 서버 인증이 필요합니다")

    @app.get("/health")
    def health():
        # 네트워크 진단용. 작업 정보/버전/비밀값은 제공하지 않습니다.
        return {"status": "ok"}

    @app.post("/v1/tasks", dependencies=[Depends(require_staff)])
    def create_task(body: TaskCreate):
        task_id = str(body.id)
        with connect(settings.data_dir) as c:
            if c.execute("SELECT 1 FROM deleted_tasks WHERE id=?", (task_id,)).fetchone():
                raise HTTPException(410, "이미 삭제된 상품 작업입니다")
            existing = c.execute("SELECT * FROM tasks WHERE id=? OR object_id=?", (
                task_id, body.object_id.strip())).fetchone()
            if existing:
                if (existing["id"] != task_id or existing["object_id"] != body.object_id.strip()
                        or existing["name"] != body.name.strip() or existing["sku"] != body.sku.strip()):
                    raise HTTPException(409, "같은 실물 ID 또는 작업 ID가 이미 사용 중입니다")
                return dict(existing)
            c.execute("INSERT INTO tasks(id,object_id,name,sku) VALUES (?,?,?,?)", (
                task_id, body.object_id.strip(), body.name.strip(), body.sku.strip()))
            return dict(c.execute("SELECT * FROM tasks WHERE id=?", (task_id,)).fetchone())

    @app.get("/v1/tasks", dependencies=[Depends(require_staff)])
    def tasks():
        with connect(settings.data_dir) as c:
            return [dict(r) for r in c.execute("SELECT * FROM tasks ORDER BY created_at DESC").fetchall()]

    @app.get("/v1/tasks/{task_id}", dependencies=[Depends(require_staff)])
    def task_detail(task_id: UUID):
        with connect(settings.data_dir) as c:
            task = c.execute("SELECT * FROM tasks WHERE id=?", (str(task_id),)).fetchone()
            if task is None:
                raise HTTPException(404, "작업을 찾을 수 없습니다")
            photos = c.execute("SELECT id,kind,sha256,size,created_at FROM photos WHERE task_id=? AND deleted=0 ORDER BY created_at,id", (str(task_id),)).fetchall()
            return {**dict(task), "photos": [dict(p) for p in photos]}

    @app.delete("/v1/tasks/{task_id}", dependencies=[Depends(require_staff)])
    def delete_task(task_id: UUID):
        tid = str(task_id)
        with connect(settings.data_dir) as c:
            if c.execute("SELECT 1 FROM runs WHERE task_id=? AND status='processing'", (tid,)).fetchone():
                raise HTTPException(409, "3D 생성 중입니다. 생성 완료 후 상품을 삭제할 수 있습니다")
            # Retain only the UUID so a delayed upload or registration retry cannot recreate the job.
            c.execute("INSERT OR IGNORE INTO deleted_tasks(id) VALUES (?)", (tid,))
            c.execute("DELETE FROM runs WHERE task_id=?", (tid,))
            c.execute("DELETE FROM photos WHERE task_id=?", (tid,))
            c.execute("DELETE FROM photo_exclusions WHERE task_id=?", (tid,))
            c.execute("DELETE FROM tasks WHERE id=?", (tid,))

        # Keep the tombstone if the filesystem step fails. A repeated DELETE can finish cleanup.
        directory = settings.data_dir / "tasks" / tid
        with connect(settings.data_dir):
            try:
                if directory.exists():
                    shutil.rmtree(directory)
            except OSError as exc:
                raise HTTPException(503, "상품 파일을 삭제하지 못했습니다. 다시 시도해 주세요") from exc
        return {"id": tid, "status": "deleted"}

    @app.post("/v1/tasks/{task_id}/photos", dependencies=[Depends(require_staff)])
    async def upload_photo(task_id: UUID, photo_id: UUID = Form(...), kind: str = Form(...),
                           sha256: str = Form(...), image: UploadFile = File(...)):
        task_s, photo_s = str(task_id), str(photo_id)
        if kind not in {"base", "upper", "main", "front", "left", "right", "back", "top", "damage", "parts"}:
            raise HTTPException(422, "사진 분류가 올바르지 않습니다")
        # 스트림을 제한량 + 1바이트만 읽어 메모리 고갈을 방지합니다.
        content = await image.read(settings.max_photo_bytes + 1)
        if len(content) > settings.max_photo_bytes:
            raise HTTPException(413, "사진이 12MB를 초과합니다")
        digest = hashlib.sha256(content).hexdigest()
        if len(sha256) != 64 or not hmac.compare_digest(digest, sha256.lower()):
            raise HTTPException(422, "사진 해시가 일치하지 않습니다")
        if not content.startswith(b"\xff\xd8\xff"):
            raise HTTPException(422, "JPEG 파일만 지원합니다")
        try:
            with Image.open(io.BytesIO(content)) as photo:
                if photo.format != "JPEG" or photo.width < 200 or photo.height < 200:
                    raise ValueError("지원하지 않는 이미지 해상도")
                if photo.width * photo.height > settings.max_image_pixels:
                    raise ValueError("픽셀 제한 초과")
                photo.verify()
        except (UnidentifiedImageError, ValueError, OSError, Image.DecompressionBombError) as e:
            raise HTTPException(422, "손상되었거나 너무 큰 JPEG 이미지입니다") from e

        relative = f"tasks/{task_s}/originals/{photo_s}.jpg"
        dest = settings.data_dir / relative
        with connect(settings.data_dir) as c:
            task = c.execute("SELECT 1 FROM tasks WHERE id=?", (task_s,)).fetchone()
            if not task:
                raise HTTPException(404, "상품 작업이 없습니다")
            if c.execute("SELECT 1 FROM photo_exclusions WHERE task_id=? AND photo_id=?", (task_s, photo_s)).fetchone():
                raise HTTPException(410, "촬영 목록에서 제외된 사진입니다")
            previous = c.execute("SELECT * FROM photos WHERE id=?", (photo_s,)).fetchone()
            if previous:
                if previous["task_id"] != task_s or previous["sha256"] != digest or previous["kind"] != kind or previous["deleted"]:
                    raise HTTPException(409, "사진 ID가 다른 내용으로 다시 사용됐습니다")
                if not dest.is_file() or hashlib.sha256(dest.read_bytes()).hexdigest() != digest:
                    raise HTTPException(409, "서버 보관 사진이 손상되었습니다. 관리자 확인 필요")
                return {"id": photo_s, "status": "already_uploaded", "sha256": digest}
            # DB 트랜잭션 내에서 원본을 임시파일에 기록·원자적 교체합니다.
            dest.parent.mkdir(parents=True, exist_ok=True)
            tmp = dest.with_suffix(".uploading")
            tmp.write_bytes(content)
            tmp.replace(dest)
            c.execute("INSERT INTO photos(id,task_id,sha256,kind,relative_path,size) VALUES (?,?,?,?,?,?)",
                      (photo_s, task_s, digest, kind, relative, len(content)))
            c.execute("UPDATE tasks SET version=version+1 WHERE id=?", (task_s,))
        return {"id": photo_s, "status": "uploaded", "sha256": digest}

    @app.delete("/v1/tasks/{task_id}/photos/{photo_id}", dependencies=[Depends(require_staff)])
    def remove_photo(task_id: UUID, photo_id: UUID):
        """촬영 목록에서 제외하되 생성 작업에 참조된 원본은 보존합니다."""
        tid, pid = str(task_id), str(photo_id)
        with connect(settings.data_dir) as c:
            row = c.execute("SELECT deleted,relative_path FROM photos WHERE task_id=? AND id=?", (tid, pid)).fetchone()
            if not row:
                if not c.execute("SELECT 1 FROM tasks WHERE id=?", (tid,)).fetchone():
                    raise HTTPException(404, "상품 작업이 없습니다")
                # A delayed multipart retry might arrive after the user removed the shot.
                c.execute("INSERT OR IGNORE INTO photo_exclusions(task_id,photo_id) VALUES (?,?)", (tid, pid))
            elif not row["deleted"]:
                c.execute("UPDATE photos SET deleted=1 WHERE id=?", (pid,))
                c.execute("UPDATE tasks SET version=version+1 WHERE id=?", (tid,))
        if row:
            # The photo is already excluded from new snapshots. Retry file cleanup on a failed DELETE.
            with connect(settings.data_dir) as c:
                referenced = c.execute("""SELECT 1 FROM runs, json_each(runs.photo_snapshot) AS shot
                    WHERE runs.task_id=? AND runs.status!='deleted' AND json_extract(shot.value,'$.id')=?
                    LIMIT 1""", (tid, pid)).fetchone()
                if not referenced:
                    try:
                        (settings.data_dir / row["relative_path"]).unlink(missing_ok=True)
                    except OSError as exc:
                        raise HTTPException(503, "사진 파일을 삭제하지 못했습니다. 다시 시도해 주세요") from exc
        return {"id": pid, "status": "excluded"}

    @app.post("/v1/tasks/{task_id}/runs", dependencies=[Depends(require_staff)])
    def request_run(task_id: UUID, body: RunCreate):
        tid, rid = str(task_id), str(body.id)
        with connect(settings.data_dir) as c:
            task = c.execute("SELECT * FROM tasks WHERE id=?", (tid,)).fetchone()
            if not task:
                raise HTTPException(404, "해당 실물 작업을 찾을 수 없습니다")
            prev = c.execute("SELECT * FROM runs WHERE id=?", (rid,)).fetchone()
            if prev:
                if prev["task_id"] != tid or prev["kind"] != body.kind or prev["source_version"] != body.source_version:
                    raise HTTPException(409, "생성 요청 ID 재사용 충돌")
                return render_run(prev)
            if task["version"] != body.source_version:
                raise HTTPException(409, "촬영 사진이 변경됐습니다. 사진 목록을 새로 가져오세요")
            photos = c.execute("SELECT id,kind,relative_path,sha256 FROM photos WHERE task_id=? AND deleted=0 ORDER BY created_at,id", (tid,)).fetchall()
            minimum = settings.min_draft_photos if body.kind == "draft" else settings.min_final_photos
            if len(photos) < minimum:
                raise HTTPException(422, f"{body.kind} 생성에 사진 {minimum}장 이상 필요합니다 (현재 {len(photos)}장)")
            # 파일 경로는 서버가 생성한 안전한 상대경로만 스냅샷에 기록합니다.
            snap = json.dumps([dict(p) for p in photos], ensure_ascii=False)
            c.execute("INSERT INTO runs(id,task_id,kind,source_version,photo_snapshot) VALUES (?,?,?,?,?)",
                      (rid, tid, body.kind, body.source_version, snap))
            return render_run(c.execute("SELECT * FROM runs WHERE id=?", (rid,)).fetchone())

    def render_run(row):
        data = dict(row)
        data.pop("photo_snapshot", None)
        data["artifacts"] = json.loads(data.pop("artifacts_json"))
        return data

    @app.get("/v1/tasks/{task_id}/runs", dependencies=[Depends(require_staff)])
    def list_runs(task_id: UUID):
        with connect(settings.data_dir) as c:
            if not c.execute("SELECT 1 FROM tasks WHERE id=?", (str(task_id),)).fetchone():
                raise HTTPException(404, "작업을 찾을 수 없습니다")
            rs = c.execute("""SELECT * FROM runs WHERE task_id=? AND status<>'deleted'
                              ORDER BY created_at DESC,id DESC""", (str(task_id),)).fetchall()
            return [render_run(row) for row in rs]

    @app.delete("/v1/tasks/{task_id}/runs/{run_id}", dependencies=[Depends(require_staff)])
    def delete_run(task_id: UUID, run_id: UUID):
        tid, rid = str(task_id), str(run_id)
        with connect(settings.data_dir) as c:
            row = c.execute("SELECT status FROM runs WHERE task_id=? AND id=?", (tid, rid)).fetchone()
            if row is None:
                raise HTTPException(404, "삭제할 결과를 찾을 수 없습니다")
            if row["status"] == "deleted":
                return {"id": rid, "status": "deleted"}
            if row["status"] not in {"ready", "partial", "deleting"}:
                raise HTTPException(409, "처리가 끝난 결과만 삭제할 수 있습니다")
            # 로컬 파일 삭제가 중단되어도 결과가 다시 공개되지 않고 재시도할 수 있습니다.
            c.execute("UPDATE runs SET status='deleting' WHERE id=?", (rid,))

        directory = settings.data_dir / "tasks" / tid / "runs" / rid
        with connect(settings.data_dir) as c:
            try:
                if directory.exists():
                    shutil.rmtree(directory)
            except OSError as exc:
                raise HTTPException(503, "결과 파일을 지우지 못했습니다. 삭제를 다시 시도하세요") from exc
            # 같은 요청 UUID가 재전송되어도 삭제된 결과를 다시 생성하지 않습니다.
            c.execute("UPDATE runs SET status='deleted',artifacts_json='[]',error='' WHERE id=?", (rid,))
        return {"id": rid, "status": "deleted"}

    @app.get("/v1/tasks/{task_id}/runs/{run_id}/files/{filename}", dependencies=[Depends(require_staff)])
    def get_artifact(task_id: UUID, run_id: UUID, filename: str):
        with connect(settings.data_dir) as c:
            row = c.execute("SELECT * FROM runs WHERE task_id=? AND id=?", (str(task_id), str(run_id))).fetchone()
            if not row or row["status"] not in {"ready", "partial"}:
                raise HTTPException(404, "아직 결과가 없습니다")
            artifacts = json.loads(row["artifacts_json"])
            if filename not in artifacts:
                raise HTTPException(404, "승인된 결과 파일이 아닙니다")
        path = settings.data_dir / "tasks" / str(task_id) / "runs" / str(run_id) / filename
        if not path.is_file():
            raise HTTPException(404, "파일이 없습니다")
        media = "model/gltf-binary" if filename.endswith(".glb") else "image/gif" if filename.endswith(".gif") else "image/jpeg"
        return FileResponse(path, filename=filename, media_type=media)

    return app


# uvicorn spinshot.api:app에 쓰이는 기본 객체. 실제 토큰은 실행 시 반드시 환경에서 공급합니다.
# 테스트에서는 create_app(test_settings)를 직접 호출하므로 실제 환경 비밀이 필요하지 않습니다.
