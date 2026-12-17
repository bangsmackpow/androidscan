"""Background reconstruction worker.

Consumes jobs from a Redis list, downloads input images from S3, runs the CPU
COLMAP + OpenMVS pipeline, uploads the resulting GLB and updates Postgres.
"""

from __future__ import annotations

import json
import os
import shutil
import time
import traceback
from pathlib import Path

import boto3
import psycopg
import redis
from botocore.config import Config
from psycopg.rows import dict_row

from pipeline import PRESETS, run_pipeline

DATABASE_URL = os.getenv(
    "DATABASE_URL", "postgresql://androidscan:androidscan@localhost:5432/androidscan"
)
REDIS_URL = os.getenv("REDIS_URL", "redis://localhost:6379/0")
JOB_QUEUE = os.getenv("JOB_QUEUE", "androidscan:jobs")

S3_ENDPOINT = os.getenv("S3_ENDPOINT", "http://localhost:9000")
S3_BUCKET = os.getenv("S3_BUCKET", "androidscan")
S3_ACCESS_KEY = os.getenv("S3_ACCESS_KEY", "androidscan")
S3_SECRET_KEY = os.getenv("S3_SECRET_KEY", "androidscan-secret")
S3_REGION = os.getenv("S3_REGION", "us-east-1")

SCRATCH_DIR = Path(os.getenv("SCRATCH_DIR", "/scratch"))
WORKER_THREADS = int(os.getenv("WORKER_THREADS", "3"))

s3 = boto3.client(
    "s3",
    endpoint_url=S3_ENDPOINT,
    aws_access_key_id=S3_ACCESS_KEY,
    aws_secret_access_key=S3_SECRET_KEY,
    region_name=S3_REGION,
    config=Config(signature_version="s3v4", s3={"addressing_style": "path"}),
)


def db_conn() -> psycopg.Connection:
    return psycopg.connect(DATABASE_URL, autocommit=True)


def update_scan(scan_id: str, **fields) -> None:
    if not fields:
        return
    columns = ", ".join(f"{key} = %s" for key in fields)
    values = list(fields.values()) + [scan_id]
    with db_conn() as conn:
        conn.execute(
            f"UPDATE scans SET {columns}, updated_at = now() WHERE id = %s",
            values,
        )


def fetch_scan(scan_id: str) -> dict | None:
    with db_conn() as conn:
        with conn.cursor(row_factory=dict_row) as cur:
            cur.execute("SELECT * FROM scans WHERE id = %s", (scan_id,))
            return cur.fetchone()


def download_inputs(scan_id: str, images_dir: Path) -> int:
    images_dir.mkdir(parents=True, exist_ok=True)
    prefix = f"scans/{scan_id}/input/"
    paginator = s3.get_paginator("list_objects_v2")
    count = 0
    for page in paginator.paginate(Bucket=S3_BUCKET, Prefix=prefix):
        for obj in page.get("Contents", []):
            key = obj["Key"]
            if key.endswith("/"):
                continue
            target = images_dir / Path(key).name
            s3.download_file(S3_BUCKET, key, str(target))
            count += 1
    return count


def upload_artifact(scan_id: str, model_path: Path) -> str:
    key = f"scans/{scan_id}/output/model.glb"
    s3.upload_file(
        str(model_path),
        S3_BUCKET,
        key,
        ExtraArgs={"ContentType": "model/gltf-binary"},
    )
    return key


def process_job(job: dict) -> None:
    scan_id = job["scan_id"]
    preset = job.get("preset", "standard")
    if preset not in PRESETS:
        preset = "standard"

    scan = fetch_scan(scan_id)
    if scan is None:
        print(f"[worker] scan {scan_id} not found, skipping", flush=True)
        return

    workspace = SCRATCH_DIR / scan_id
    if workspace.exists():
        shutil.rmtree(workspace)
    images_dir = workspace / "images"
    workspace.mkdir(parents=True, exist_ok=True)

    def on_progress(status: str, progress: int) -> None:
        update_scan(scan_id, status=status, progress=progress)

    try:
        on_progress("preprocessing", 8)
        count = download_inputs(scan_id, images_dir)
        print(f"[worker] scan {scan_id}: downloaded {count} images", flush=True)
        if count < 3:
            raise RuntimeError(f"expected at least 3 images, found {count}")

        on_progress("preprocessing", 12)
        model = run_pipeline(
            workspace=workspace,
            images_dir=images_dir,
            preset_name=preset,
            on_progress=on_progress,
            threads=WORKER_THREADS,
        )
        key = upload_artifact(scan_id, model)
        update_scan(
            scan_id,
            status="done",
            progress=100,
            error=None,
            artifact_key=key,
        )
        print(f"[worker] scan {scan_id}: done -> {key}", flush=True)
    except Exception as exc:  # noqa: BLE001 - job-level failure handling
        traceback.print_exc()
        update_scan(scan_id, status="failed", error=str(exc)[:2000])
        print(f"[worker] scan {scan_id}: failed: {exc}", flush=True)
    finally:
        shutil.rmtree(workspace, ignore_errors=True)


def wait_for_services() -> redis.Redis:
    while True:
        try:
            with db_conn() as conn:
                conn.execute("SELECT 1")
            client = redis.Redis.from_url(REDIS_URL, decode_responses=True)
            client.ping()
            return client
        except Exception as exc:  # noqa: BLE001 - startup retry loop
            print(f"[worker] waiting for dependencies: {exc}", flush=True)
            time.sleep(2)


def main() -> None:
    client = wait_for_services()
    print(f"[worker] listening on {JOB_QUEUE}", flush=True)
    while True:
        try:
            item = client.blpop(JOB_QUEUE, timeout=5)
        except Exception as exc:  # noqa: BLE001 - redis reconnect
            print(f"[worker] redis error: {exc}", flush=True)
            time.sleep(2)
            continue
        if not item:
            continue
        _, raw = item
        try:
            job = json.loads(raw)
        except json.JSONDecodeError:
            print(f"[worker] bad job payload: {raw!r}", flush=True)
            continue
        print(f"[worker] picked up job {job}", flush=True)
        process_job(job)


if __name__ == "__main__":
    main()
