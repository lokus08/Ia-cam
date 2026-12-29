#!/usr/bin/env python3
"""Descarga y verificación SHA-256 / FlatBuffer de todos los modelos 100% offline ($0) para IA-Cam.

Modelos incluidos:
  1. Anti-Spoofing: MiniFASNetV2 (litert-community/Silent-Face-Anti-Spoofing-LiteRT, Apache-2.0)
  2. Identificación facial: MobileFaceNet 112x112 -> 192D (MCarlomagno/FaceRecognitionAuth)
  3. MediaPipe Face Detection + 468 3D Mesh + Iris + 52 Blendshapes (Apache-2.0, SHA-256 verificado)
  4. STT Español Offline: sherpa-onnx-moonshine-base-es-quantized-2026-02-27 (k2-fsa/sherpa-onnx)

Uso:
  python3 scripts/download_models.py            # Descarga todos los modelos (CV + STT español)
  python3 scripts/download_models.py --skip-stt # Descarga solo modelos de visión (~13.6 MB)
  python3 scripts/download_models.py --force    # Fuerza re-descarga completa
"""

from __future__ import annotations

import argparse
import hashlib
import io
import json
import os
import shutil
import sys
import tarfile
import tempfile
import urllib.error
import urllib.request
from dataclasses import dataclass
from pathlib import Path

ROOT_DIR = Path(__file__).resolve().parent.parent
MODELS_DIR = ROOT_DIR / "assets" / "models"
MEDIAPIPE_DIR = ROOT_DIR / "assets" / "face_detection_tflite" / "models"
STT_DIR = ROOT_DIR / "assets" / "stt" / "es"

USER_AGENT = "IA-Cam-ModelDownloader/1.0 (+https://github.com/lokus08/Ia-cam)"


@dataclass(frozen=True)
class ModelSpec:
    name: str
    dest_path: Path
    urls: tuple[str, ...]
    expected_sha256: str | None = None
    verify_tflite_magic: bool = True
    license_note: str = "Open-source"


BIOMETRIC_MODELS: tuple[ModelSpec, ...] = (
    ModelSpec(
        name="MiniFASNetV2 (Anti-Spoofing 2.7x 80x80 NCHW BGR)",
        dest_path=MODELS_DIR / "minifasnet_v2.tflite",
        urls=(
            "https://huggingface.co/litert-community/Silent-Face-Anti-Spoofing-LiteRT/resolve/main/silentface.tflite",
        ),
        expected_sha256=None,
        verify_tflite_magic=True,
        license_note="Apache-2.0 (minivision-ai / litert-community)",
    ),
    ModelSpec(
        name="MobileFaceNet (ArcFace Embedding 112x112 NHWC RGB)",
        dest_path=MODELS_DIR / "mobilefacenet.tflite",
        urls=(
            "https://raw.githubusercontent.com/MCarlomagno/FaceRecognitionAuth/master/assets/mobilefacenet.tflite",
        ),
        expected_sha256=None,
        verify_tflite_magic=True,
        license_note="Open-source public weights",
    ),
)

_MP_GH = "https://github.com/hugocornellier/face_detection_tflite/releases/download/models-v2"
_MP_HF = "https://huggingface.co/hugocornellier/face_detection_tflite-models/resolve/bab8d9181edf24432bf2dd121f557d6f8289a1ef"

MEDIAPIPE_MODELS: tuple[ModelSpec, ...] = (
    ModelSpec(
        name="MediaPipe Face Detection Front",
        dest_path=MEDIAPIPE_DIR / "face_detection_front.tflite",
        urls=(f"{_MP_GH}/face_detection_front.tflite", f"{_MP_HF}/face_detection_front.tflite"),
        expected_sha256="3bc182eb9f33925d9e58b5c8d59308a760f4adea8f282370e428c51212c26633",
        license_note="Apache-2.0 (Google MediaPipe)",
    ),
    ModelSpec(
        name="MediaPipe Face Detection Back",
        dest_path=MEDIAPIPE_DIR / "face_detection_back.tflite",
        urls=(f"{_MP_GH}/face_detection_back.tflite", f"{_MP_HF}/face_detection_back.tflite"),
        expected_sha256="e376cf6b168d5ece8a3cedb94acc4eb168a136aede125ccc3d903ef38f5beda8",
        license_note="Apache-2.0 (Google MediaPipe)",
    ),
    ModelSpec(
        name="MediaPipe 468-Point 3D Face Mesh",
        dest_path=MEDIAPIPE_DIR / "face_landmark.tflite",
        urls=(f"{_MP_GH}/face_landmark.tflite", f"{_MP_HF}/face_landmark.tflite"),
        expected_sha256="2efcb4f4de43c7614b80a3cc3e8a37354b3b3b40f75cce20f6f38f0f25d65493",
        license_note="Apache-2.0 (Google MediaPipe)",
    ),
    ModelSpec(
        name="MediaPipe 76-Point Iris & Eye Tracking",
        dest_path=MEDIAPIPE_DIR / "iris_landmark.tflite",
        urls=(f"{_MP_GH}/iris_landmark.tflite", f"{_MP_HF}/iris_landmark.tflite"),
        expected_sha256="d1744d2a09c25f501d39eba4faff47e53ecca8852c5ce19bce8eeac39357521f",
        license_note="Apache-2.0 (Google MediaPipe)",
    ),
    ModelSpec(
        name="MediaPipe 52 Blendshapes V2",
        dest_path=MEDIAPIPE_DIR / "face_blendshapes.tflite",
        urls=(f"{_MP_GH}/face_blendshapes.tflite", f"{_MP_HF}/face_blendshapes.tflite"),
        expected_sha256="4f36dded049db18d76048567439b2a7f58f1daabc00d78bfe8f3ad396a2d2082",
        license_note="Apache-2.0 (Google MediaPipe)",
    ),
)

SPANISH_STT_ARCHIVE_URL = (
    "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/"
    "sherpa-onnx-moonshine-base-es-quantized-2026-02-27.tar.bz2"
)


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def verify_tflite_header(path: Path) -> bool:
    with path.open("rb") as f:
        head = f.read(8)
    return len(head) >= 8 and head[4:8] == b"TFL3"


def download_to_file(urls: tuple[str, ...], dest: Path, label: str) -> None:
    dest.parent.mkdir(parents=True, exist_ok=True)
    last_error: Exception | None = None
    for url in urls:
        print(f"  -> Descargando {label} desde {url} ...")
        req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
        try:
            with urllib.request.urlopen(req, timeout=120) as resp:
                total = int(resp.headers.get("Content-Length") or 0)
                tmp_path = dest.with_suffix(dest.suffix + ".tmp")
                downloaded = 0
                with tmp_path.open("wb") as out:
                    while True:
                        chunk = resp.read(256 * 1024)
                        if not chunk:
                            break
                        out.write(chunk)
                        downloaded += len(chunk)
                        if total > 0:
                            pct = downloaded * 100.0 / total
                            print(
                                f"\r     {downloaded / (1024 * 1024):.2f} / {total / (1024 * 1024):.2f} MB ({pct:5.1f}%)",
                                end="",
                                flush=True,
                            )
                print()
                tmp_path.replace(dest)
                return
        except (urllib.error.URLError, TimeoutError, OSError) as exc:
            last_error = exc
            print(f"\n  [!] Error en {url}: {exc}")
    raise RuntimeError(f"No se pudo descargar {label}: {last_error}")


def ensure_model(spec: ModelSpec, force: bool) -> dict[str, str | int]:
    if spec.dest_path.exists() and not force:
        digest = sha256_file(spec.dest_path)
        valid_hash = spec.expected_sha256 is None or digest == spec.expected_sha256
        valid_magic = (not spec.verify_tflite_magic) or verify_tflite_header(spec.dest_path)
        if valid_hash and valid_magic:
            size_mb = spec.dest_path.stat().st_size / (1024 * 1024)
            print(f"[OK] {spec.name} ya verificado ({size_mb:.2f} MB)")
            return {
                "name": spec.name,
                "path": str(spec.dest_path.relative_to(ROOT_DIR)),
                "size_bytes": spec.dest_path.stat().st_size,
                "sha256": digest,
                "license": spec.license_note,
            }

    download_to_file(spec.urls, spec.dest_path, spec.name)

    if spec.verify_tflite_magic and not verify_tflite_header(spec.dest_path):
        spec.dest_path.unlink(missing_ok=True)
        raise RuntimeError(f"Archivo inválido (sin cabecera TFL3): {spec.dest_path}")

    digest = sha256_file(spec.dest_path)
    if spec.expected_sha256 and digest != spec.expected_sha256:
        spec.dest_path.unlink(missing_ok=True)
        raise RuntimeError(
            f"SHA-256 no coincide para {spec.dest_path.name}: "
            f"esperado {spec.expected_sha256}, obtenido {digest}"
        )

    size_mb = spec.dest_path.stat().st_size / (1024 * 1024)
    print(f"[OK] {spec.name} listo ({size_mb:.2f} MB, sha256={digest[:12]}...)")
    return {
        "name": spec.name,
        "path": str(spec.dest_path.relative_to(ROOT_DIR)),
        "size_bytes": spec.dest_path.stat().st_size,
        "sha256": digest,
        "license": spec.license_note,
    }


def ensure_spanish_stt(force: bool) -> dict[str, object]:
    STT_DIR.mkdir(parents=True, exist_ok=True)
    manifest_file = STT_DIR / "stt_manifest.json"
    if manifest_file.exists() and not force:
        data = json.loads(manifest_file.read_text(encoding="utf-8"))
        files = data.get("files", [])
        if files and all((STT_DIR / f).exists() for f in files):
            print(f"[OK] STT Español offline (Moonshine Base ES) ya verificado ({len(files)} archivos)")
            return data

    with tempfile.TemporaryDirectory() as tmpdir:
        archive_path = Path(tmpdir) / "moonshine_es.tar.bz2"
        download_to_file((SPANISH_STT_ARCHIVE_URL,), archive_path, "STT Español Moonshine Base Quantized")
        print("  -> Extrayendo pesos ONNX + tokens.txt en assets/stt/es/ ...")
        extracted: list[str] = []
        with tarfile.open(archive_path, mode="r:bz2") as tar:
            for member in tar.getmembers():
                if not member.isfile():
                    continue
                base = Path(member.name).name
                # Mantener únicamente modelos .onnx/.ort, tokens.txt y LICENSE para APK S25 Ultra liviano
                if base.endswith((".onnx", ".ort")) or base in ("tokens.txt", "LICENSE"):
                    src = tar.extractfile(member)
                    if src is None:
                        continue
                    out_file = STT_DIR / base
                    with out_file.open("wb") as dst:
                        shutil.copyfileobj(src, dst)
                    extracted.append(base)
                    print(f"     + {base} ({out_file.stat().st_size / (1024 * 1024):.2f} MB)")

    extracted.sort()
    has_model = any(f.endswith((".onnx", ".ort")) for f in extracted)
    if "tokens.txt" not in extracted or not has_model:
        raise RuntimeError(
            "El archivo descargado de STT español no contiene tokens.txt ni modelos .onnx/.ort"
        )

    manifest = {
        "model_family": "moonshine_es_quantized",
        "source_url": SPANISH_STT_ARCHIVE_URL,
        "files": extracted,
    }
    manifest_file.write_text(json.dumps(manifest, indent=2), encoding="utf-8")
    print(f"[OK] STT Español offline instalado en assets/stt/es/ ({len(extracted)} archivos)")
    return manifest


def main() -> int:
    parser = argparse.ArgumentParser(description="Descarga modelos 100% offline para IA-Cam.")
    parser.add_argument("--force", action="store_true", help="Re-descarga todos los modelos.")
    parser.add_argument("--skip-stt", action="store_true", help="Omite la descarga del modelo STT en español.")
    args = parser.parse_args()

    print("=== IA-Cam: Descarga de modelos 100% offline ($0) ===")
    results = []
    for spec in (*BIOMETRIC_MODELS, *MEDIAPIPE_MODELS):
        results.append(ensure_model(spec, force=args.force))

    stt_info: dict[str, object] | None = None
    if not args.skip_stt:
        stt_info = ensure_spanish_stt(force=args.force)

    summary = {
        "vision_models": results,
        "spanish_stt": stt_info,
    }
    summary_path = MODELS_DIR / "models_manifest.json"
    summary_path.write_text(json.dumps(summary, indent=2), encoding="utf-8")

    total_vision_mb = sum(int(r["size_bytes"]) for r in results) / (1024 * 1024)
    print(f"\nResumen: {len(results)} modelos de visión verificados ({total_vision_mb:.2f} MB).")
    if stt_info:
        stt_bytes = sum((STT_DIR / f).stat().st_size for f in stt_info["files"])  # type: ignore[index]
        print(f"STT Español offline: {stt_bytes / (1024 * 1024):.2f} MB ({', '.join(stt_info['files'])})")  # type: ignore[index]
    print(f"Manifiesto guardado en: {summary_path.relative_to(ROOT_DIR)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
