import time

import boto3
from botocore.config import Config
from botocore.exceptions import ClientError

from .settings import settings


def _client(endpoint_url: str):
    return boto3.client(
        "s3",
        endpoint_url=endpoint_url,
        aws_access_key_id=settings.s3_access_key,
        aws_secret_access_key=settings.s3_secret_key,
        region_name=settings.s3_region,
        config=Config(
            signature_version="s3v4",
            s3={"addressing_style": "path"},
            connect_timeout=10,
            read_timeout=60,
        ),
    )


def internal_client():
    return _client(settings.s3_endpoint)


def public_client():
    return _client(settings.s3_public_endpoint)


def ensure_bucket(attempts: int = 30, delay: float = 2.0) -> None:
    last_error: Exception | None = None
    for _ in range(attempts):
        try:
            client = internal_client()
            try:
                client.head_bucket(Bucket=settings.s3_bucket)
            except ClientError:
                client.create_bucket(Bucket=settings.s3_bucket)
            return
        except Exception as exc:  # noqa: BLE001 - startup retry loop
            last_error = exc
            time.sleep(delay)
    raise RuntimeError(f"object storage not ready: {last_error}")


def presign_put(key: str) -> str:
    return public_client().generate_presigned_url(
        "put_object",
        Params={"Bucket": settings.s3_bucket, "Key": key},
        ExpiresIn=settings.upload_url_ttl,
    )


def presign_get(key: str) -> str:
    return public_client().generate_presigned_url(
        "get_object",
        Params={"Bucket": settings.s3_bucket, "Key": key},
        ExpiresIn=settings.artifact_url_ttl,
    )


def input_keys(scan_id: str) -> list[str]:
    prefix = f"scans/{scan_id}/input/"
    client = internal_client()
    keys: list[str] = []
    paginator = client.get_paginator("list_objects_v2")
    for page in paginator.paginate(Bucket=settings.s3_bucket, Prefix=prefix):
        for obj in page.get("Contents", []):
            if obj["Key"] != prefix:
                keys.append(obj["Key"])
    return sorted(keys)
