import os
from dataclasses import dataclass


@dataclass(frozen=True)
class Settings:
    database_url: str = os.getenv(
        "DATABASE_URL",
        "postgresql://androidscan:androidscan@localhost:5432/androidscan",
    )
    redis_url: str = os.getenv("REDIS_URL", "redis://localhost:6379/0")
    job_queue: str = os.getenv("JOB_QUEUE", "androidscan:jobs")

    s3_endpoint: str = os.getenv("S3_ENDPOINT", "http://localhost:9000")
    s3_public_endpoint: str = os.getenv("S3_PUBLIC_ENDPOINT", "http://localhost:9000")
    s3_bucket: str = os.getenv("S3_BUCKET", "androidscan")
    s3_access_key: str = os.getenv("S3_ACCESS_KEY", "androidscan")
    s3_secret_key: str = os.getenv("S3_SECRET_KEY", "androidscan-secret")
    s3_region: str = os.getenv("S3_REGION", "us-east-1")

    api_token: str = os.getenv("API_TOKEN", "")
    upload_url_ttl: int = int(os.getenv("UPLOAD_URL_TTL", "3600"))
    artifact_url_ttl: int = int(os.getenv("ARTIFACT_URL_TTL", "3600"))


settings = Settings()

# Keep these in sync with backend/worker/pipeline.py
PRESETS: dict[str, dict[str, int]] = {
    "draft": {"max_images": 30, "sift_max_image_size": 1280, "max_resolution": 1280},
    "standard": {"max_images": 50, "sift_max_image_size": 1600, "max_resolution": 1600},
}

TERMINAL_STATUSES = {"done", "failed"}
ACTIVE_STATUSES = {
    "created",
    "uploading",
    "queued",
    "preprocessing",
    "structure_from_motion",
    "meshing",
    "texturing",
}
