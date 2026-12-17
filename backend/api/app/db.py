import time
from contextlib import contextmanager
from typing import Iterator

import psycopg
from psycopg.rows import dict_row

from .settings import settings

SCHEMA = """
CREATE TABLE IF NOT EXISTS scans (
    id TEXT PRIMARY KEY,
    title TEXT NOT NULL,
    preset TEXT NOT NULL DEFAULT 'standard',
    status TEXT NOT NULL DEFAULT 'created',
    progress INTEGER NOT NULL DEFAULT 0,
    error TEXT,
    artifact_key TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS scans_created_at_idx ON scans (created_at DESC);
"""


@contextmanager
def get_conn() -> Iterator[psycopg.Connection]:
    conn = psycopg.connect(settings.database_url, row_factory=dict_row, autocommit=True)
    try:
        yield conn
    finally:
        conn.close()


def init_db(attempts: int = 30, delay: float = 2.0) -> None:
    last_error: Exception | None = None
    for _ in range(attempts):
        try:
            with get_conn() as conn:
                conn.execute(SCHEMA)
            return
        except Exception as exc:  # noqa: BLE001 - startup retry loop
            last_error = exc
            time.sleep(delay)
    raise RuntimeError(f"database not ready: {last_error}")
