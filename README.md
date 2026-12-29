# AcopioScan 3D — Cubicación Topográfica de Acopios y Boxes (100% Offline, $0)

Aplicación Android nativa (**Kotlin + Jetpack Compose + C++20 NDK + OpenGL ES + ARCore + LiteRT 2.5**) para medir volumen (`m³`) y peso (`tn`) de acopios libres de áridos y materiales confinados en boxes/celdas (1, 2 o 3 paredes), diseñada específicamente para **Samsung Galaxy A31** (`minSdk 29`, Android 10–12) y **Samsung Galaxy S25 Ultra** (`compileSdk 36`, Android 15/16).

## Garantías Técnicas
- **Costo $0 y 100% Offline:** El APK final declara explícitamente `tools:node="remove"` sobre `android.permission.INTERNET` y `ACCESS_NETWORK_STATE`. Todos los modelos de IA y motores topográficos viven dentro del dispositivo.
- **Arquitectura Adaptativa A31 / S25 Ultra (`arm64-v8a`):**
  - **Samsung Galaxy S25 Ultra:** ARCore 6DoF + **Raw Depth API** (`0.4–4.0 m`, confianza `>= 180/255`) + `Depth-Anything-V2-Small` más allá de 4 m.
  - **Samsung Galaxy A31:** ARCore 6DoF + captura automática de keyframes multi-vista cada `0.85 m` reconstruidos a escala métrica por **`Depth-Anything-V2-Small` + RANSAC C++20**.
  - **Fallback Universal (sol extremo / sin ARCore):** Modo **Geométrico + Inclinómetro Óptico** (Cámara + sensores) y **Boxes / Celdas 1–3 Paredes**.

## Módulos Principales
1. **Escáner Inteligente Único (`SmartScannerScreen`):** Pre-escaneo IA de 3 s fusionando `DeepLabV3+ EdgeTPU-XS ADE20K` (32 clases INT8) + planos verticales ARCore + clasificador cromático CIELAB/Laplaciano de áridos para detectar el tipo de acopio y seleccionar la herramienta óptima en 1 toque. Incluye disparo físico con **Volumen + / -** (apto guantes) y **Modo Sol Directo**.
2. **Núcleo Topográfico C++20 (`app/src/main/cpp/geometry/`):**
   - Triangulación Delaunay Restringida (**CDT / TIN**) con prismas triangulares truncados exactos.
   - **Cierre topográfico Bowditch** para corregir deriva al rodear pilas grandes.
   - **Plano base inclinado RANSAC + OLS** para terrenos en pendiente.
   - Fusión multi-vista ponderada $1/d^2$ + filtro de outliers **SOR** + tope por ángulo de reposo y rango honesto `[V_min, V_max]` (`±%`).
   - Enmascaramiento automático ADE20K que excluye operarios, camiones y cielo de la nube 3D.
3. **Boxes y Celdas Reutilizables (`BunkerCellsScreen`):** Plantillas guardadas (1, 2 o 3 paredes) con medición rápida en 20 s y seguimiento histórico automático `Δ m³ / Δ tn`.
4. **Revisión 3D Interactiva + Exportación Offline (`ResultReviewScreen`, `ReportExporter`):** Malla 3D TIN rotable, mapa topográfico de elevaciones, perfil transversal, ajuste de humedad/esponjamiento, **Certificado PDF A4** y **CSV Excel (LATAM `;`)** listos para compartir por WhatsApp.
5. **Calibración "Modo Referencia Patrón":** Permite ajustar el factor métrico lineal del equipo contra un volumen conocido (ej. caja de camión o contenedor).

## Compilación Local
```bash
# 1. Descargar modelos open-source Apache-2.0 (.tflite)
python3 scripts/download_models.py

# 2. Correr tests unitarios del núcleo geométrico C++20
cmake -S app/src/main/cpp -B build_cpp_tests -DBUILD_HOST_TESTS=ON -DCMAKE_BUILD_TYPE=Release
cmake --build build_cpp_tests -j$(nproc)
ctest --test-dir build_cpp_tests --output-on-failure

# 3. Correr tests Kotlin y compilar APK arm64-v8a release
./gradlew testDebugUnitTest assembleRelease
```
