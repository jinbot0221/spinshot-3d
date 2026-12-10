"""SQLite 영구 저장소. API/워커가 같은 볼륨과 DB를 공유합니다.

각 트랜잭션마다 독립 연결을 열어 프로세스 간의 안전한 사용을 보장합니다.
"""
from __future__ import annotations
from contextlib import contextmanager
import sqlite3
from pathlib import Path

SCHEMA = """
PRAGMA journal_mode=WAL;
PRAGMA foreign_keys=ON;
CREATE TABLE IF NOT EXISTS tasks (
    id TEXT PRIMARY KEY, object_id TEXT UNIQUE NOT NULL, name TEXT NOT NULL,
    sku TEXT NOT NULL DEFAULT '', version INTEGER NOT NULL DEFAULT 0,
    created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE IF NOT EXISTS deleted_tasks (
    id TEXT PRIMARY KEY
);
CREATE TABLE IF NOT EXISTS photos (
    id TEXT PRIMARY KEY, task_id TEXT NOT NULL REFERENCES tasks(id),
    sha256 TEXT NOT NULL, kind TEXT NOT NULL, relative_path TEXT NOT NULL,
    size INTEGER NOT NULL, deleted INTEGER NOT NULL DEFAULT 0,
    created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS ix_photos_task ON photos(task_id);
CREATE TABLE IF NOT EXISTS photo_exclusions (
    task_id TEXT NOT NULL REFERENCES tasks(id),
    photo_id TEXT NOT NULL,
    PRIMARY KEY(task_id,photo_id)
);
CREATE TABLE IF NOT EXISTS runs (
    id TEXT PRIMARY KEY, task_id TEXT NOT NULL REFERENCES tasks(id),
    kind TEXT NOT NULL CHECK(kind IN ('draft','final')),
    source_version INTEGER NOT NULL, photo_snapshot TEXT NOT NULL,
    status TEXT NOT NULL DEFAULT 'queued', error TEXT NOT NULL DEFAULT '',
    artifacts_json TEXT NOT NULL DEFAULT '[]',
    created_at TEXT NOT NULL DEFAULT CURRENT_TIMESTAMP,
    finished_at TEXT
);
CREATE INDEX IF NOT EXISTS ix_runs_queue ON runs(status,kind,created_at);
"""


def db_path(data_dir: Path) -> Path:
    return data_dir / "db" / "spinshot.sqlite3"


def init_db(data_dir: Path):
    (data_dir / "db").mkdir(parents=True, exist_ok=True)
    (data_dir / "tasks").mkdir(parents=True, exist_ok=True)
    connection = sqlite3.connect(db_path(data_dir), timeout=15)
    try:
        connection.executescript(SCHEMA)
        connection.commit()
    finally:
        connection.close()


@contextmanager
def connect(data_dir: Path):
    c = sqlite3.connect(db_path(data_dir), timeout=15, isolation_level=None)
    c.row_factory = sqlite3.Row
    c.execute("PRAGMA foreign_keys=ON")
    c.execute("PRAGMA busy_timeout=15000")
    try:
        c.execute("BEGIN IMMEDIATE")
        yield c
        c.commit()
    except Exception:
        c.rollback()
        raise
    finally:
        c.close()
