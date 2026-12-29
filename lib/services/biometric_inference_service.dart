import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:flutter_litert/native.dart';
import 'package:path/path.dart' as p;
import 'package:path_provider/path_provider.dart';

import '../core/constants/model_constants.dart';
import '../core/math/vector_math.dart';

/// Resultado crudo de inferencia de MiniFASNetV2.
class RawLivenessOutput {
  const RawLivenessOutput({
    required this.classProbabilities,
    required this.inferenceTimeMs,
  });

  /// Probabilidades softmax [clase0_spoof, clase1_live, clase2_spoof].
  final List<double> classProbabilities;
  final double inferenceTimeMs;

  double get liveScore =>
      classProbabilities.length > 1 ? classProbabilities[1] : 0.0;
  double get spoof0Score =>
      classProbabilities.isNotEmpty ? classProbabilities[0] : 0.0;
  double get spoof2Score =>
      classProbabilities.length > 2 ? classProbabilities[2] : 0.0;

  int get predictedClass {
    var bestIdx = 0;
    var bestVal = -1.0;
    for (var i = 0; i < classProbabilities.length; i++) {
      if (classProbabilities[i] > bestVal) {
        bestVal = classProbabilities[i];
        bestIdx = i;
      }
    }
    return bestIdx;
  }
}

/// Resultado crudo de extracción de embedding de MobileFaceNet.
class RawEmbeddingOutput {
  const RawEmbeddingOutput({
    required this.embedding,
    required this.inferenceTimeMs,
  });

  /// Embedding facial normalizado L2 (192D o 512D según el modelo cargado).
  final Float32List embedding;
  final double inferenceTimeMs;
}

/// Interfaz desacoplada para motor de inferencia biométrica (facilita pruebas unitarias).
abstract interface class BiometricInferenceEngine {
  bool get isReady;
  int get embeddingDimension;
  String get miniFasNetBackend;
  String get mobileFaceNetBackend;
  String? get lastError;

  Future<void> initialize();
  Future<RawLivenessOutput> runAntiSpoofing(Float32List nchwBgr80x80);
  Future<RawEmbeddingOutput> extractEmbedding(Float32List nhwcRgb112x112);
  Future<void> dispose();
}

/// Implementación LiteRT (flutter_litert 4.5) optimizada para Samsung Galaxy S25 Ultra:
/// - Aceleración GPU Adreno 830 en FP32 con caché persistente de shaders en disco
/// - Validación numérica automática `verifyCompiledModel` contra CPU XNNPACK
/// - Fallback transparente a CPU Oryon (4 hilos) si GPU no concuerda o no está disponible
class LiteRtBiometricInferenceService implements BiometricInferenceEngine {
  CompiledModel? _antiSpoofModel;
  CompiledModel? _faceEmbedModel;

  int _embeddingDim = 192;
  String _miniFasNetBackend = 'No cargado';
  String _mobileFaceNetBackend = 'No cargado';
  String? _lastError;
  bool _ready = false;

  @override
  bool get isReady => _ready && _antiSpoofModel != null && _faceEmbedModel != null;

  @override
  int get embeddingDimension => _embeddingDim;

  @override
  String get miniFasNetBackend => _miniFasNetBackend;

  @override
  String get mobileFaceNetBackend => _mobileFaceNetBackend;

  @override
  String? get lastError => _lastError;

  @override
  Future<void> initialize() async {
    if (isReady) return;
    _lastError = null;

    try {
      final cacheBase = await getApplicationCacheDirectory();
      final gpuCacheDir = Directory(
        p.join(cacheBase.path, ModelConstants.gpuCacheDirName),
      );
      if (!gpuCacheDir.existsSync()) {
        gpuCacheDir.createSync(recursive: true);
      }

      final fasBytes = await _loadAssetBytes(ModelConstants.miniFasNetAsset);
      final fasLoaded = _compileAndVerify(
        bytes: fasBytes,
        cacheDir: gpuCacheDir.path,
        cacheKey: ModelConstants.miniFasNetCacheKey,
        label: 'MiniFASNetV2',
      );
      _antiSpoofModel = fasLoaded.$1;
      _miniFasNetBackend = fasLoaded.$2;

      final mfnBytes = await _loadAssetBytes(ModelConstants.mobileFaceNetAsset);
      final mfnLoaded = _compileAndVerify(
        bytes: mfnBytes,
        cacheDir: gpuCacheDir.path,
        cacheKey: ModelConstants.mobileFaceNetCacheKey,
        label: 'MobileFaceNet',
      );
      _faceEmbedModel = mfnLoaded.$1;
      _mobileFaceNetBackend = mfnLoaded.$2;

      // Inspección dinámica de la dimensión del embedding (192D o 512D)
      final outShapes = _faceEmbedModel!.outputShapes;
      if (outShapes.isNotEmpty && outShapes.first.isNotEmpty) {
        _embeddingDim = outShapes.first.last;
      }

      _ready = true;
      debugPrint(
        '[LiteRtBiometric] Listo | MiniFASNetV2: $_miniFasNetBackend | '
        'MobileFaceNet (${_embeddingDim}D): $_mobileFaceNetBackend',
      );
    } catch (e) {
      _lastError =
          'No se pudieron inicializar los modelos LiteRT locales. '
          'Ejecuta `python3 scripts/download_models.py` antes de compilar. Detalle: $e';
      debugPrint('[LiteRtBiometric] $_lastError');
      _ready = false;
      await dispose();
    }
  }

  (CompiledModel, String) _compileAndVerify({
    required Uint8List bytes,
    required String cacheDir,
    required String cacheKey,
    required String label,
  }) {
    final config = CompiledModelConfig.gpuWithCpuFallback(
      precision: Precision.fp32,
      gpuCache: GpuCompilationCache(directory: cacheDir, key: cacheKey),
      cpuOptions: const CpuOptions(numThreads: 4),
    );

    var fallbackLog = '';
    var model = CompiledModel.fromBufferWithConfig(
      bytes,
      config: config,
      onFallback: (err) {
        fallbackLog = ' (fallback CPU: $err)';
      },
    );

    // Verificar exactitud numérica GPU vs CPU cuando GPU fue seleccionada
    if (model.accelerators.contains(Accelerator.gpu)) {
      final check = verifyCompiledModel(bytes, model);
      if (!check.agrees) {
        debugPrint(
          '[LiteRtBiometric] $label GPU divergió de CPU ($check); cambiando a CPU XNNPACK.',
        );
        model.close();
        model = CompiledModel.fromBufferWithConfig(
          bytes,
          config: const CompiledModelConfig.cpu(
            precision: Precision.fp32,
            cpuOptions: CpuOptions(numThreads: 4),
          ),
        );
        return (model, 'CPU XNNPACK (FP32 verificado)');
      }
      return (model, 'GPU Adreno/Metal FP32 (verificado + cache)');
    }

    return (model, 'CPU XNNPACK FP32$fallbackLog');
  }

  Future<Uint8List> _loadAssetBytes(String assetPath) async {
    final data = await rootBundle.load(assetPath);
    return data.buffer.asUint8List(data.offsetInBytes, data.lengthInBytes);
  }

  @override
  Future<RawLivenessOutput> runAntiSpoofing(Float32List nchwBgr80x80) async {
    final model = _antiSpoofModel;
    if (model == null) {
      throw StateError('MiniFASNetV2 no está inicializado.');
    }
    final sw = Stopwatch()..start();
    final outputs = await model.runAsync(<Float32List>[nchwBgr80x80]);
    sw.stop();

    final raw = outputs.first;
    final rawList = <double>[for (var i = 0; i < raw.length; i++) raw[i]];

    // Detectar si el modelo ya entrega softmax ([0,1] sumando ~1) o logits crudos
    final sum = rawList.fold<double>(0.0, (a, b) => a + b);
    final allInUnit = rawList.every((v) => v >= -1e-4 && v <= 1.0001);
    final probs = (allInUnit && (sum - 1.0).abs() < 0.05)
        ? rawList
        : VectorMath.softmax(rawList);

    return RawLivenessOutput(
      classProbabilities: probs,
      inferenceTimeMs: sw.elapsedMicroseconds / 1000.0,
    );
  }

  @override
  Future<RawEmbeddingOutput> extractEmbedding(Float32List nhwcRgb112x112) async {
    final model = _faceEmbedModel;
    if (model == null) {
      throw StateError('MobileFaceNet no está inicializado.');
    }
    final sw = Stopwatch()..start();
    final outputs = await model.runAsync(<Float32List>[nhwcRgb112x112]);
    sw.stop();

    final raw = outputs.first;
    final normalized = VectorMath.l2Normalize(
      List<double>.generate(raw.length, (i) => raw[i], growable: false),
    );
    return RawEmbeddingOutput(
      embedding: normalized,
      inferenceTimeMs: sw.elapsedMicroseconds / 1000.0,
    );
  }

  @override
  Future<void> dispose() async {
    _ready = false;
    _antiSpoofModel?.close();
    _antiSpoofModel = null;
    _faceEmbedModel?.close();
    _faceEmbedModel = null;
  }
}
