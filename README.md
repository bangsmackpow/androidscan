# AndroidScan

Self-hosted photogrammetry scanner: an Android app captures overlapping photos,
a Dockerized backend reconstructs them into a textured 3D model (GLB) on CPU
using COLMAP + OpenMVS.

## Repository layout

```
android/                 Android app (Kotlin, Compose, CameraX, Room, WorkManager)
backend/api/             FastAPI service: scans, presigned uploads, job queue
backend/worker/          CPU reconstruction worker (COLMAP -> OpenMVS -> GLB)
deploy/                  Portainer-ready Docker Compose stack
.github/workflows/       GitHub Actions: GHCR images + Android APK builds
```

## How it works

1. The app captures photos into app-private storage (no storage permission needed).
2. `UploadScanWorker` creates a scan via the API, asks for presigned PUT URLs,
   uploads each JPEG directly to S3/MinIO, then submits the scan.
3. The API pushes `{scan_id, preset}` onto Redis.
4. The worker downloads the images into `/scratch`, runs:
   - `colmap feature_extractor` / `sequential_matcher` / `mapper` (CPU)
   - `colmap image_undistorter`
   - `InterfaceCOLMAP` -> `DensifyPointCloud` -> `ReconstructMesh` -> `TextureMesh --export-type glb`
   and uploads `scans/<id>/output/model.glb` back to S3.
5. The app polls scan status and exposes a presigned GLB download link when done.

Presets (`draft` / `standard`) cap images and resolutions for the 4-core /
16 GB target host. Only one reconstruction job should run at a time; Redis
absorbs bursts.

## Prerequisites

- Docker host (Portainer) with about 4 cores / 16 GB; worker is limited to
  3 CPUs / 10 GB so Postgres, Redis, MinIO and the API keep headroom.
- A TLS reverse proxy (e.g. Nginx Proxy Manager) in front of the API and MinIO.
- GitHub repository with Actions enabled. GHCR packages must be public or the
  host must be logged in to `ghcr.io`.

## Deploy the backend (Portainer)

1. Push to `main`; GitHub Actions builds and pushes:
   - `ghcr.io/bangsmackpow/androidscan-api`
   - `ghcr.io/bangsmackpow/androidscan-worker`
2. In Portainer, create a stack from `deploy/docker-compose.yml` (or a Git
   repository stack pointing at that file).
3. Copy `deploy/.env.example` to `deploy/.env` and set:
   - `POSTGRES_PASSWORD`, `MINIO_ROOT_PASSWORD`
   - `S3_PUBLIC_ENDPOINT`: the URL the phone can reach for uploads/downloads
     (for example `https://minio.example.com`). Presigned URLs are signed for
     this exact host.
   - `API_TOKEN` if you want bearer-token auth on the API.
4. Deploy the stack. The API creates the S3 bucket on startup.

Local test with both compose files:

```bash
docker compose -f deploy/docker-compose.yml -f deploy/docker-compose.build.yml up --build
```

### MinIO exposure

The app uploads directly to MinIO via presigned URLs. In production, publish
MinIO port 9000 through your proxy at the host used in `S3_PUBLIC_ENDPOINT`
(with HTTPS). Keep the MinIO console port private.

## Build the Android app

The app defaults to `http://10.0.2.2:8000/` (Android emulator -> host) and
allows cleartext HTTP for local development.

```bash
cd android
./gradlew assembleDebug
```

Override the backend for a build:

```bash
./gradlew assembleDebug \
  -PANDROIDSCAN_API_BASE_URL=https://scan-api.example.com/ \
  -PANDROIDSCAN_API_TOKEN=optional-token
```

### GitHub Actions / releases

- `.github/workflows/android.yml` builds a debug APK on pushes/PRs and uploads
  it as an artifact.
- If the `ANDROID_KEYSTORE_BASE64` secret is present, it builds a signed release
  APK instead (secrets: `ANDROID_STORE_PASSWORD`, `ANDROID_KEY_ALIAS`,
  `ANDROID_KEY_PASSWORD`).
- Tags starting with `v` attach the signed APK to a GitHub Release.
- Optional repo variable `ANDROIDSCAN_API_BASE_URL` and secret
  `ANDROIDSCAN_API_TOKEN` bake the production backend into release builds.

Generate a keystore and base64-encode it:

```bash
keytool -genkeypair -v -keystore release.keystore -alias androidscan \
  -keyalg RSA -keysize 2048 -validity 10000
base64 -w0 release.keystore
```

## API

All `/api/*` routes accept `Authorization: Bearer <API_TOKEN>` when
`API_TOKEN` is configured.

| Method | Path | Description |
|---|---|---|
| GET | `/healthz` | Postgres + Redis health |
| POST | `/api/scans` | Create scan `{title, preset}` |
| POST | `/api/scans/{id}/uploads` | Get presigned PUT targets `{files:[names]}` |
| POST | `/api/scans/{id}/submit` | Validate uploads and enqueue reconstruction |
| GET | `/api/scans` | List scans |
| GET | `/api/scans/{id}` | Scan status, progress, error, artifact URL |
| DELETE | `/api/scans/{id}` | Delete a non-running scan |

Statuses: `created`, `uploading`, `queued`, `preprocessing`,
`structure_from_motion`, `meshing`, `texturing`, `done`, `failed`.

## Current limitations / next steps

- The app downloads/opens the GLB externally; an in-app viewer (Filament) is
  not wired yet.
- Capture is manual: no ARCore pose tracking, blur detection, or coverage
  feedback yet.
- CPU reconstruction is slow (tens of minutes per scan). Job timeouts,
  checkpoints/resume, and per-stage artifact retention are not implemented.
- API/worker failures are retried at the upload layer only; queue jobs are not
  requeued automatically.
- Delete endpoint removes the DB row but not S3 objects or queued jobs.
- Android app does not yet list/import arbitrary gallery photos; it captures
  sequentially in-app.
