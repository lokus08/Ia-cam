# IA-Cam — Biometría Facial Anti-Spoofing + Estrés / rPPG & STT Español (100% Offline, \$0)

MVP en **Flutter** (Android optimizado para **Samsung Galaxy S25 Ultra `arm64-v8a`** + soporte iOS) ejecutado **100% on-device sin conexión a internet ni costos cloud (\$0)**.

> **AVISO ÉTICO:** El módulo de indicadores de estrés, carga cognitiva, rPPG y prosodia vocal es estrictamente **experimental y orientativo**. Nunca constituye un detector de mentiras, veredicto forense ni diagnóstico médico.

## Capacidades Implementadas
1. **100% Offline Puro y Verificable por SO:** Sin SDKs pagos, sin Firebase, sin API keys ni `<uses-permission android:name="android.permission.INTERNET"/>` en builds `release` (`android/app/src/release/AndroidManifest.xml` lo elimina explícitamente mediante Manifest Merger).
2. **Pipeline de Cámara de Baja Latencia (Galaxy S25 Ultra):**
   - Selector rápido **Frontal (12 MP)** / **Trasera (zoom óptico 1× / 2× / 3×)** + bloqueo **AE/AF Lock** para estabilizar la señal rPPG en Camera2/CameraX de Samsung.
   - Procesamiento de frames en `VisionWorkerIsolate` persistente con política *drop-frame* para mantener fluida la pantalla AMOLED 120 Hz.
3. **MediaPipe 468 3D Face Mesh + 76 Iris + 52 Blendshapes (Bundled):**
   - Ejecutado localmente con `face_detection_tflite` + `flutter_litert` (GPU Adreno 830 FP32 con fallback CPU XNNPACK).
4. **Módulo 1 — Anti-Spoofing Híbrido + Identificación Facial 1:N Offline:**
   - **MiniFASNetV2** (`[1, 3, 80, 80]` NCHW BGR 0–255, recorte 2.7× Minivision) con suavizado temporal + penalización de reflejos especulares OLED + desafío activo opcional (parpadeo / giro de cabeza) + **Quality Gate** (blur Laplaciano, luminancia, pose).
   - **MobileFaceNet** (`112×112` alineación afín de 5 puntos ArcFace → embedding L2 `192D`, soporte dinámico `512D`) con GPU Adreno FP32 + `GpuCompilationCache` + `verifyCompiledModel`.
   - Registro multi-muestra (centroide de 3 capturas) guardado en **SQLite local cifrado con AES-256-GCM** y clave maestra en **Android Keystore / iOS Keychain**. Similitud coseno con umbral configurable (por defecto `0.65`).
5. **Módulo 2 — Indicadores Experimentales de Estrés, Carga Cognitiva, rPPG POS y Voz/STT Español:**
   - **EAR geométrico + parpadeos/min**, **micro-tensión labial/entrecejo**, **desvíos reales de iris y cabeza**.
   - **rPPG POS (RGB en frente + ambas mejillas)** en ventana deslizante de **10 segundos** con *Head-Motion Gate* e índice de calidad **SQI/SNR**.
   - **Calibración personal de línea base (12 s)** + **DSP vocal local (PCM 16 kHz: dBFS, F0 YIN, pausas, latencia)** + **STT español offline (`sherpa_onnx` + Moonshine Base ES cuantizado)** para velocidad de habla (ppm) y vacilaciones.
   - **Marcadores de preguntas/eventos** sobre gráficos en vivo (`fl_chart`) y **exportación local JSON + CSV**.

## Inicio Rápido

### 1. Descargar todos los modelos 100% offline (\$0)
```bash
python3 scripts/download_models.py
```

### 2. Analizar y ejecutar pruebas unitarias
```bash
flutter pub get
flutter analyze
flutter test
```

### 3. Compilar APK optimizado para Samsung Galaxy S25 Ultra (`arm64-v8a` + R8 + auditoría sin INTERNET)
```bash
./scripts/build_s25_ultra_apk.sh
```
Instalar por USB en el Galaxy S25 Ultra:
```bash
adb install -r build/app/outputs/flutter-apk/app-release.apk
```
