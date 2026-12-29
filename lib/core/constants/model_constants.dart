/// Constantes de modelos on-device, parámetros biométricos y procesamiento rPPG/audio.
/// Toda la ejecución es 100% offline sin endpoints externos.
abstract final class ModelConstants {
  // Rutas de activos empaquetados (zero-copy mmap en APK arm64-v8a)
  static const String miniFasNetAsset = 'assets/models/minifasnet_v2.tflite';
  static const String mobileFaceNetAsset = 'assets/models/mobilefacenet.tflite';
  static const String faceDetectionModelsDir =
      'assets/face_detection_tflite/models';
  static const String spanishSttDir = 'assets/stt/es';

  // Especificación verificada de MiniFASNetV2 (Silent-Face-Anti-Spoofing-LiteRT)
  // Input: [1, 3, 80, 80] float32 NCHW, BGR, rango crudo 0..255, recorte escala 2.7x
  // Output: [1, 3] softmax -> clase 1 = rostro vivo (real), clases 0 y 2 = spoof
  static const int antiSpoofInputSize = 80;
  static const double antiSpoofCropScale = 2.7;
  static const int antiSpoofLiveClassIndex = 1;
  static const double defaultLivenessThreshold = 0.72;

  // Especificación verificada de MobileFaceNet (ArcFace)
  // Input: [1, 112, 112, 3] float32 NHWC, RGB normalizado (v - 127.5) / 128.0
  // Output: [1, 192] o [1, 512] float32 (inspeccionado dinámicamente al cargar)
  static const int faceEmbedInputSize = 112;
  static const double defaultCosineThreshold = 0.65;
  static const int enrollmentSamplesRequired = 3;

  // Coordenadas canónicas de 5 puntos ArcFace para alineación afín a 112x112:
  // [ojoIzq, ojoDer, puntaNariz, comisuraIzq, comisuraDer]
  static const List<List<double>> arcFaceReference5Points = [
    [38.2946, 51.6963],
    [73.5318, 51.5014],
    [56.0252, 71.7366],
    [41.5493, 92.3655],
    [70.7299, 92.2041],
  ];

  // Quality Gate previo a biometría
  static const double minFaceWidthPx = 80.0;
  static const double maxEnrollmentYawDeg = 18.0;
  static const double maxEnrollmentPitchDeg = 15.0;
  static const double minBlurLaplacianVariance = 35.0;
  static const double minMeanLuminance = 40.0;
  static const double maxMeanLuminance = 225.0;

  // Parámetros rPPG POS (RGB) en ventana deslizante de 10 segundos
  static const double rppgWindowSeconds = 10.0;
  static const double rppgResampleHz = 30.0;
  static const double rppgMinFreqHz = 0.75; // 45 BPM
  static const double rppgMaxFreqHz = 3.0; // 180 BPM
  static const double rppgMinSecondsForEstimate = 5.0;
  static const double rppgMotionGateDegPerSec = 28.0;
  static const double rppgMinSqi = 0.22;

  // Calibración personal de línea base (segundos)
  static const double defaultCalibrationSeconds = 12.0;

  // Audio local PCM 16 kHz mono (array de 3 mics del Galaxy S25 Ultra)
  static const int audioSampleRate = 16000;
  static const double vadSilenceDbfs = -42.0;
  static const double minPitchHz = 75.0;
  static const double maxPitchHz = 360.0;

  // Clave GPU kernel cache (flutter_litert CompiledModel en Adreno 830)
  static const String gpuCacheDirName = 'litert_gpu_cache';
  static const String miniFasNetCacheKey = 'minifasnet_v2_80_fp32_v1';
  static const String mobileFaceNetCacheKey = 'mobilefacenet_112_fp32_v1';
}
