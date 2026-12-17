import json
import os
import re
import uuid
from contextlib import asynccontextmanager
from datetime import datetime, timezone

import redis
from fastapi import Depends, FastAPI, Header, HTTPException, status
from pydantic import BaseModel, Field

from .db import get_conn, init_db
from .settings import ACTIVE_STATUSES, PRESETS, TERMINAL_STATUSES, settings
from .storage import ensure_bucket, input_keys, presign_get, presign_put

ALLOWED_EXTENSIONS = {".jpg", ".jpeg", ".png", ".webp"}


@asynccontextmanager
async def lifespan(_: FastAPI):
    init_db()
    ensure_bucket()
    yield


app = FastAPI(title="AndroidScan API", version="0.1.0", lifespan=lifespan)


def require_auth(authorization: str | None = Header(default=None)) -> None:
    if settings.api_token and authorization != f"Bearer {settings.api_token}":
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="unauthorized")


def get_redis() -> redis.Redis:
    return redis.Redis.from_url(settings.redis_url, decode_responses=True)


def safe_filename(name: str) -> str:
    base = os.path.basename(name or "image.jpg")
    cleaned = re.sub(r"[^A-Za-z0-9._-]", "_", base)[:80] or "image.jpg"
    if os.path.splitext(cleaned)[1].lower() not in ALLOWED_EXTENSIONS:
        raise HTTPException(status_code=400, detail=f"unsupported file type: {base}")
    return cleaned


def row_to_scan(row: dict) -> dict:
    artifact_url = presign_get(row["artifact_key"]) if row.get("artifact_key") else None
    created = row.get("created_at")
    updated = row.get("updated_at")
    return {
        "id": row["id"],
        "title": row["title"],
        "preset": row["preset"],
        "status": row["status"],
        "progress": row["progress"],
        "error": row.get("error"),
        "artifact_url": artifact_url,
        "created_at": created.isoformat() if isinstance(created, datetime) else created,
        "updated_at": updated.isoformat() if isinstance(updated, datetime) else updated,
    }


class CreateScanRequest(BaseModel):
    title: str = Field(default="Untitled scan", max_length=120)
    preset: str = "standard"


class UploadRequest(BaseModel):
    files: list[str] = Field(min_length=1, max_length=100)


class UploadTarget(BaseModel):
    name: str
    key: str
    put_url: str


class UploadResponse(BaseModel):
    scan_id: str
    uploads: list[UploadTarget]


def fetch_scan(scan_id: str) -> dict:
    with get_conn() as conn:
        row = conn.execute("SELECT * FROM scans WHERE id = %s", (scan_id,)).fetchone()
    if row is None:
        raise HTTPException(status_code=404, detail="scan not found")
    return row


@app.get("/healthz")
def healthz() -> dict:
    with get_conn() as conn:
        conn.execute("SELECT 1")
    get_redis().ping()
    return {"status": "ok"}


@app.post("/api/scans", response_model=None, dependencies=[Depends(require_auth)])
def create_scan(req: CreateScanRequest) -> dict:
    if req.preset not in PRESETS:
        raise HTTPException(status_code=400, detail=f"unknown preset: {req.preset}")
    title = req.title.strip()[:120] or "Untitled scan"
    scan_id = str(uuid.uuid4())
    with get_conn() as conn:
        row = conn.execute(
            """
            INSERT INTO scans (id, title, preset, status, progress)
            VALUES (%s, %s, %s, 'created', 0)
            RETURNING *
            """,
            (scan_id, title, req.preset),
        ).fetchone()
    return row_to_scan(row)


@app.get("/api/scans", dependencies=[Depends(require_auth)])
def list_scans(limit: int = 50) -> list[dict]:
    limit = max(1, min(limit, 200))
    with get_conn() as conn:
        rows = conn.execute(
            "SELECT * FROM scans ORDER BY created_at DESC LIMIT %s", (limit,)
        ).fetchall()
    return [row_to_scan(row) for row in rows]


@app.get("/api/scans/{scan_id}", dependencies=[Depends(require_auth)])
def get_scan(scan_id: str) -> dict:
    return row_to_scan(fetch_scan(scan_id))


@app.post(
    "/api/scans/{scan_id}/uploads",
    response_model=UploadResponse,
    dependencies=[Depends(require_auth)],
)
def request_uploads(scan_id: str, req: UploadRequest) -> UploadResponse:
    scan = fetch_scan(scan_id)
    if scan["status"] in TERMINAL_STATUSES or scan["status"] not in {"created", "uploading"}:
        raise HTTPException(status_code=409, detail=f"scan is {scan['status']}")

    max_images = PRESETS[scan["preset"]]["max_images"]
    if len(req.files) > max_images:
        raise HTTPException(
            status_code=400,
            detail=f"preset {scan['preset']} allows at most {max_images} images",
        )

    targets: list[UploadTarget] = []
    for index, raw_name in enumerate(req.files):
        name = safe_filename(raw_name)
        key = f"scans/{scan_id}/input/{index:03d}_{name}"
        targets.append(
            UploadTarget(name=name, key=key, put_url=presign_put(key))
        )

    with get_conn() as conn:
        conn.execute(
            "UPDATE scans SET status = 'uploading', updated_at = now() WHERE id = %s",
            (scan_id,),
        )

    return UploadResponse(scan_id=scan_id, uploads=targets)


@app.post("/api/scans/{scan_id}/submit", dependencies=[Depends(require_auth)])
def submit_scan(scan_id: str) -> dict:
    scan = fetch_scan(scan_id)
    if scan["status"] in TERMINAL_STATUSES or scan["status"] not in {
        "created",
        "uploading",
        "failed",
    }:
        raise HTTPException(status_code=409, detail=f"scan is {scan['status']}")

    keys = input_keys(scan_id)
    if len(keys) < 3:
        raise HTTPException(
            status_code=400,
            detail=f"at least 3 uploaded images are required (found {len(keys)})",
        )
    max_images = PRESETS[scan["preset"]]["max_images"]
    if len(keys) > max_images:
        raise HTTPException(
            status_code=400,
            detail=f"preset {scan['preset']} allows at most {max_images} images",
        )

    with get_conn() as conn:
        row = conn.execute(
            """
            UPDATE scans
            SET status = 'queued', progress = 5, error = NULL, updated_at = now()
            WHERE id = %s
            RETURNING *
            """,
            (scan_id,),
        ).fetchone()

    get_redis().rpush(
        settings.job_queue,
        json.dumps({"scan_id": scan_id, "preset": scan["preset"]}),
    )
    return row_to_scan(row)


@app.delete("/api/scans/{scan_id}", dependencies=[Depends(require_auth)])
def delete_scan(scan_id: str) -> dict:
    scan = fetch_scan(scan_id)
    if scan["status"] in ACTIVE_STATUSES and scan["status"] not in {"created", "uploading"}:
        raise HTTPException(status_code=409, detail="cannot delete a running scan")
    with get_conn() as conn:
        conn.execute("DELETE FROM scans WHERE id = %s", (scan_id,))
    return {"ok": True}
