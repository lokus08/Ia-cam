#!/usr/bin/env python3
"""
Descarga y verifica los modelos LiteRT 100% gratuitos ($0, Apache-2.0) para AcopioScan 3D:
1. Google DeepLabV3+ MobileNetEdgeTPUv2-XS ADE20K (32 clases: wall, floor, sky, earth, person, car) - 3.93 MB INT8
2. Depth-Anything-V2-Small (Dynamic INT8 weights, FP32 I/O) - 27.73 MB

Ambos modelos se embeben en app/src/main/assets/models/ para ejecucion 100% offline
tanto en Samsung Galaxy A31 como en Samsung Galaxy S25 Ultra.
"""

import hashlib
import io
import os
import sys
import tarfile
import urllib.request
from pathlib import Path

ASSETS_DIR = Path(__file__).resolve().parent.parent / "app" / "src" / "main" / "assets" / "models"

MODELS = [
    {
        "filename": "deeplab_ade20k_xs_int8.tflite",
        "url": "https://www.kaggle.com/api/v1/models/google/deeplab-edgetpu/tfLite/default-argmax-xs/1/download",
        "archive": "tar.gz",
        "min_bytes": 3_500_000,
        "description": "Google DeepLabV3+ EdgeTPU-XS ADE20K (32 clases, INT8)",
    },
    {
        "filename": "depth_anything_v2_small_wi8_afp32.tflite",
        "url": "https://huggingface.co/litert-community/depth-anything-v2-small/resolve/main/tflite/depth_anything_v2_small_wi8_afp32.tflite",
        "archive": None,
        "min_bytes": 25_000_000,
        "description": "Depth-Anything-V2-Small (LiteRT INT8 weights, Apache-2.0)",
    },
]


def download_bytes(url: str) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": "AcopioScan3D-ModelSetup/1.0"})
    with urllib.request.urlopen(req, timeout=180) as resp:
        if resp.status != 200:
            raise RuntimeError(f"HTTP {resp.status} downloading {url}")
        return resp.read()


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def ensure_models() -> None:
    ASSETS_DIR.mkdir(parents=True, exist_ok=True)

    for m in MODELS:
        dest = ASSETS_DIR / m["filename"]
        if dest.exists() and dest.stat().st_size >= m["min_bytes"]:
            magic = dest.read_bytes()[4:8]
            if magic == b"TFL3":
                print(f"[OK] {dest.name} ya existe ({dest.stat().st_size / 1e6:.2f} MB, sha256={sha256_file(dest)[:12]}...)")
                continue

        print(f"[DL] Descargando {m['description']}...")
        raw = download_bytes(m["url"])

        if m["archive"] == "tar.gz":
            extracted = None
            with tarfile.open(fileobj=io.BytesIO(raw), mode="r:gz") as tf:
                for member in tf.getmembers():
                    if member.name.endswith(".tflite"):
                        extracted = tf.extractfile(member).read()
                        break
            if extracted is None:
                raise RuntimeError(f"No se encontro archivo .tflite dentro de {m['url']}")
            model_bytes = extracted
        else:
            model_bytes = raw

        if len(model_bytes) < m["min_bytes"] or model_bytes[4:8] != b"TFL3":
            raise RuntimeError(
                f"Modelo invalido {m['filename']}: len={len(model_bytes)}, magic={model_bytes[4:8]!r}"
            )

        dest.write_bytes(model_bytes)
        print(f"[OK] Guardado {dest.name} ({len(model_bytes) / 1e6:.2f} MB, sha256={sha256_file(dest)[:12]}...)")


if __name__ == "__main__":
    try:
        ensure_models()
    except Exception as exc:
        print(f"[ERROR] {exc}", file=sys.stderr)
        sys.exit(1)
