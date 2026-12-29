# AcopioScan 3D v1.1.0 — Cubicación Topográfica de Acopios y Boxes (100% Offline, $0)

Aplicación Android nativa (**Kotlin + Jetpack Compose + C++20 NDK + OpenGL ES + ARCore + LiteRT 2.5**) para medir volumen suelto (`m³`), volumen equivalente en banco (`m³`), camiones/bateas y peso (`tn`) de acopios libres de áridos y materiales confinados en boxes/celdas (1, 2 o 3 paredes), diseñada específicamente para **Samsung Galaxy A31** (`minSdk 29`, Android 10–12) y **Samsung Galaxy S25 Ultra** (`compileSdk 36`, Android 15/16).

## Garantías Técnicas
- **Costo $0 y 100% Offline:** El APK final declara explícitamente `tools:node="remove"` sobre `android.permission.INTERNET` y `ACCESS_NETWORK_STATE`. Todos los modelos de IA y motores topográficos viven dentro del dispositivo.
- **Arquitectura Adaptativa A31 / S25 Ultra (`arm64-v8a`):**
  - **Samsung Galaxy S25 Ultra:** ARCore 6DoF + **Raw Depth API** (`0.4–4.0 m`, confianza `>= 180/255`) + keyframes verticales `Depth-Anything-V2-Small` más allá de 4 m.
  - **Samsung Galaxy A31:** ARCore 6DoF + buffer rodante de anclas 3D + keyframes verticales multi-vista cada `0.80 m` reconstruidos a escala métrica por **`Depth-Anything-V2-Small` + RANSAC C++20**.
  - **Fallback Universal (sol extremo / sin ARCore):** Modo **Geométrico + Inclinómetro Óptico 3D** (invariante al roll, unificado entre `RotationVector` y `Accelerometer`) y **Boxes / Celdas 1–3 Paredes**.

## Módulos Principales
1. **Escáner Inteligente Único (`SmartScannerScreen`):**
   - Pre-escaneo IA de 3 s fusionando `DeepLabV3+ EdgeTPU-XS ADE20K` (32 clases INT8) + planos verticales ARCore + **PCA 2D invariante a rotación y detector de concavidad (mordidas de pala)** + clasificador cromático CIELAB/Laplaciano de áridos.
   - Calibración rápida en obra **Escala Cinta (`V1–V2`)** en 1 toque, disparo físico con **Volumen + / -** (apto guantes) y **Modo Sol Directo**.
2. **Núcleo Topográfico C++20 (`app/src/main/cpp/geometry/`):**
   - Conversión ortonormal canónica de **ARCore World (`Y-up`)** a **Topográfico (`Z-up`)**.
   - Triangulación Delaunay Restringida (**CDT / TIN**) acelerada por AABB, desenredado automático **2-opt** ante toques cruzados accidentales, **Cierre topográfico Bowditch** y **Plano base inclinado RANSAC + OLS**.
   - Fusión multi-vista ponderada $1/d^2$ + filtro de outliers **SOR** + enmascaramiento automático ADE20K de operarios, camiones y cielo.
3. **Boxes y Celdas Reutilizables (`BunkerCellsScreen`):**
   - **Modo A — Perfil Rápido (20 s):** Sliders con desborde frontal realista y vista previa 3D TIN en vivo.
   - **Modo B — Escaneo AR Frente 3D (2 Esquinas):** Marcando las 2 esquinas frontales del Box auto-calibra la escala métrica con el ancho real del muro y reconstruye el interior en 3D con extrapolación de muros ocultos.
4. **Revisión 3D Rigurosa + Exportación Offline (`ResultReviewScreen`, `ReportExporter`):**
   - Separación física entre **Densidad Aparente Suelta + Factor de Humedad** (para peso real en `tn`) y **Factor de Esponjamiento** (para **Volumen en Banco** `V_suelto ÷ esponjamiento`), más equivalencia en **bateas (`22 m³`) y volcadores (`8 m³`)**.
   - **Certificado PDF A4** (con mapa topográfico persistido) y **CSV Excel nativo Argentina/LATAM** (UTF-8 BOM + `;` + decimales con `,` para `=SUMA(...)` directo sin corrupción de fechas).

## Compilación Local
```bash
# 1. Descargar modelos open-source Apache-2.0 (.tflite)
python3 scripts/download_models.py

# 2. Correr tests unitarios del núcleo geométrico C++20
cmake -S app/src/main/cpp -B build_cpp_tests -DCMAKE_BUILD_TYPE=Release
cmake --build build_cpp_tests -j$(nproc)
ctest --test-dir build_cpp_tests --output-on-failure

# 3. Correr tests Kotlin y compilar APK arm64-v8a release
./gradlew testDebugUnitTest assembleRelease
```
