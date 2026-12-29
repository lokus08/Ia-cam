#!/usr/bin/env bash
set -euo pipefail

# Build APK Release optimizado exclusivamente para Samsung Galaxy S25 Ultra
# (Snapdragon 8 Elite SM8750 · arm64-v8a · Android 15/16 16KB page-size · R8 · 100% Offline sin permiso INTERNET)

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"

echo "=== [1/4] Verificando modelos 100% offline (\$0) ==="
python3 scripts/download_models.py

echo "=== [2/4] Resolviendo dependencias Flutter ==="
flutter pub get

echo "=== [3/4] Compilando APK Release arm64-v8a (Galaxy S25 Ultra) ==="
flutter build apk --release --target-platform android-arm64

APK_PATH="build/app/outputs/flutter-apk/app-release.apk"
if [[ ! -f "$APK_PATH" ]]; then
  echo "ERROR: No se encontró el APK generado en $APK_PATH" >&2
  exit 1
fi

SIZE_MB=$(du -m "$APK_PATH" | cut -f1)
echo "=== [4/4] Auditoría de privacidad del APK generado ==="
echo "APK listo: $APK_PATH (${SIZE_MB} MB)"

AAPT2=$(find "${ANDROID_HOME:-/opt/android-sdk}/build-tools" -name aapt2 2>/dev/null | sort -V | tail -n1 || true)
if [[ -n "$AAPT2" ]]; then
  echo "Permisos declarados en el APK release:"
  "$AAPT2" dump permissions "$APK_PATH" || true
  if "$AAPT2" dump permissions "$APK_PATH" | grep -q "android.permission.INTERNET"; then
    echo "ADVERTENCIA: Se detectó android.permission.INTERNET en el APK release." >&2
    exit 2
  else
    echo "[OK] Confirmado: el APK release NO solicita android.permission.INTERNET (100% offline puro)."
  fi
fi

echo ""
echo "Para instalar directamente en tu Samsung Galaxy S25 Ultra conectado por USB:"
echo "  adb install -r $APK_PATH"
