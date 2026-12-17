"""CPU photogrammetry pipeline: COLMAP SfM -> OpenMVS dense/mesh/texture -> GLB."""

from __future__ import annotations

import os
import subprocess
from dataclasses import dataclass
from pathlib import Path
from typing import Callable

# Keep these in sync with backend/api/app/settings.py
@dataclass(frozen=True)
class Preset:
    max_images: int
    sift_max_image_size: int
    dense_resolution_level: int
    max_resolution: int
    texture_resolution_level: int
    max_texture_size: int


PRESETS: dict[str, Preset] = {
    "draft": Preset(
        max_images=30,
        sift_max_image_size=1280,
        dense_resolution_level=2,
        max_resolution=1280,
        texture_resolution_level=2,
        max_texture_size=2048,
    ),
    "standard": Preset(
        max_images=50,
        sift_max_image_size=1600,
        dense_resolution_level=1,
        max_resolution=1600,
        texture_resolution_level=1,
        max_texture_size=2048,
    ),
}

ProgressCallback = Callable[[str, int], None]


def _run(cmd: list[str], cwd: Path, label: str) -> None:
    env = os.environ.copy()
    # The worker container is limited to 3 CPUs on the 4-core / 16 GB host.
    env.setdefault("OMP_NUM_THREADS", "3")
    print(f"[pipeline] {label}: {' '.join(cmd)}", flush=True)
    proc = subprocess.run(
        cmd,
        cwd=str(cwd),
        env=env,
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
    )
    if proc.returncode != 0:
        tail = "\n".join(proc.stdout.splitlines()[-40:])
        raise RuntimeError(f"{label} failed (exit {proc.returncode}):\n{tail}")
    print(f"[pipeline] {label}: ok", flush=True)


def _find_output(workspace: Path, patterns: list[str]) -> Path | None:
    candidates: list[Path] = []
    for pattern in patterns:
        candidates.extend(workspace.rglob(pattern))
    if not candidates:
        return None
    candidates = [p for p in candidates if p.is_file()]
    if not candidates:
        return None
    return max(candidates, key=lambda p: p.stat().st_mtime)


def run_pipeline(
    workspace: Path,
    images_dir: Path,
    preset_name: str,
    on_progress: ProgressCallback,
    threads: int = 3,
) -> Path:
    """Run reconstruction and return the path to the output GLB.

    `images_dir` must contain 3..max_images JPEG/PNG images.
    """
    preset = PRESETS.get(preset_name, PRESETS["standard"])
    work = workspace / "recon"
    work.mkdir(parents=True, exist_ok=True)

    images = sorted(
        p for p in images_dir.iterdir()
        if p.is_file() and p.suffix.lower() in {".jpg", ".jpeg", ".png", ".webp"}
    )[: preset.max_images]
    if len(images) < 3:
        raise RuntimeError(f"need at least 3 images, found {len(images)}")

    db_path = work / "database.db"
    sparse_dir = work / "sparse"
    dense_dir = work / "dense"
    sparse_dir.mkdir(exist_ok=True)

    # 1. Structure from Motion (CPU)
    on_progress("structure_from_motion", 15)
    _run(
        [
            "colmap", "feature_extractor",
            "--database_path", str(db_path),
            "--image_path", str(images_dir),
            "--ImageReader.single_camera", "1",
            "--SiftExtraction.use_gpu", "0",
            "--SiftExtraction.max_image_size", str(preset.sift_max_image_size),
        ],
        work,
        "COLMAP feature extraction",
    )
    on_progress("structure_from_motion", 25)
    _run(
        [
            "colmap", "sequential_matcher",
            "--database_path", str(db_path),
            "--SiftMatching.use_gpu", "0",
            "--SequentialMatching.overlap", "10",
        ],
        work,
        "COLMAP sequential matching",
    )
    on_progress("structure_from_motion", 35)
    _run(
        [
            "colmap", "mapper",
            "--database_path", str(db_path),
            "--image_path", str(images_dir),
            "--output_path", str(sparse_dir),
        ],
        work,
        "COLMAP mapping",
    )

    sparse_model = sparse_dir / "0"
    if not sparse_model.is_dir():
        raise RuntimeError("COLMAP could not reconstruct a camera model from these images")

    on_progress("preprocessing", 45)
    _run(
        [
            "colmap", "image_undistorter",
            "--image_path", str(images_dir),
            "--input_path", str(sparse_model),
            "--output_path", str(dense_dir),
            "--output_type", "COLMAP",
        ],
        work,
        "COLMAP image undistortion",
    )

    # 2. OpenMVS dense reconstruction, meshing and texturing (CPU).
    # Limit thread count through the generic --max-threads option.
    on_progress("meshing", 55)
    _run(
        [
            "InterfaceCOLMAP",
            "-i", str(dense_dir),
            "-o", "scene.mvs",
            "--image-folder", str(dense_dir / "images"),
        ],
        work,
        "OpenMVS COLMAP import",
    )
    on_progress("meshing", 60)
    _run(
        [
            "DensifyPointCloud",
            "scene.mvs",
            "--resolution-level", str(preset.dense_resolution_level),
            "--max-resolution", str(preset.max_resolution),
            "--max-threads", str(threads),
        ],
        work,
        "OpenMVS densify",
    )
    on_progress("meshing", 72)
    _run(
        [
            "ReconstructMesh",
            "scene_dense.mvs",
            "--max-threads", str(threads),
        ],
        work,
        "OpenMVS mesh",
    )
    on_progress("texturing", 82)
    _run(
        [
            "TextureMesh",
            "scene_dense.mvs",
            "-m", "scene_dense_mesh.ply",
            "-o", "scene_dense_mesh_texture.mvs",
            "--export-type", "glb",
            "--resolution-level", str(preset.texture_resolution_level),
            "--max-texture-size", str(preset.max_texture_size),
            "--max-threads", str(threads),
        ],
        work,
        "OpenMVS texture + GLB export",
    )

    model = _find_output(
        work,
        ["scene_dense_mesh_texture*.glb", "*.glb"],
    )
    if model is None:
        raise RuntimeError("pipeline finished without producing a GLB file")

    on_progress("packaging", 95)
    return model
