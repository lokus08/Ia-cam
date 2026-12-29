import 'dart:collection';
import 'dart:typed_data';

import '../core/constants/model_constants.dart';
import '../core/math/vector_math.dart';
import '../data/local/biometric_database.dart';
import '../data/models/biometric_user.dart';
import '../data/models/face_frame_analysis.dart';
import '../data/models/liveness_result.dart';
import '../data/models/recognition_result.dart';
import 'biometric_inference_service.dart';

/// Estado temporal de un registro biométrico multi-muestra (3 capturas con liveness).
class EnrollmentProgress {
  const EnrollmentProgress({
    required this.capturedCount,
    required this.requiredCount,
    required this.statusMessage,
    this.completedUser,
  });

  final int capturedCount;
  final int requiredCount;
  final String statusMessage;
  final BiometricUser? completedUser;

  bool get isComplete => completedUser != null;
  double get fraction =>
      requiredCount > 0 ? (capturedCount / requiredCount).clamp(0.0, 1.0) : 0.0;
}

/// Orquestador de Anti-Spoofing híbrido (MiniFASNetV2 temporal + fotometría + desafío activo)
/// e Identificación Facial 1:N completamente offline sobre SQLite cifrado AES-256-GCM.
class BiometricAuthService {
  BiometricAuthService({
    required BiometricInferenceEngine inferenceEngine,
    required BiometricDatabase database,
    this.livenessThreshold = ModelConstants.defaultLivenessThreshold,
    this.cosineThreshold = ModelConstants.defaultCosineThreshold,
    this.activeChallenge = ActiveLivenessChallenge.none,
    this.smoothingWindow = 3,
  })  : _engine = inferenceEngine,
        _db = database;

  final BiometricInferenceEngine _engine;
  final BiometricDatabase _db;

  double livenessThreshold;
  double cosineThreshold;
  ActiveLivenessChallenge activeChallenge;
  final int smoothingWindow;

  final Queue<double> _recentLiveScores = Queue<double>();
  final List<Float32List> _pendingEnrollmentSamples = <Float32List>[];

  // Estado del desafío activo opcional (parpadeo o giro de cabeza)
  bool _challengePassed = true;
  bool _sawEyeClosed = false;
  double? _baselineYawDeg;

  List<BiometricUser> _cachedUsers = const <BiometricUser>[];

  List<BiometricUser> get cachedUsers => List.unmodifiable(_cachedUsers);
  bool get isChallengePassed =>
      activeChallenge == ActiveLivenessChallenge.none || _challengePassed;
  int get pendingEnrollmentCount => _pendingEnrollmentSamples.length;

  Future<void> refreshUsersCache() async {
    _cachedUsers = await _db.getAllUsers();
  }

  /// Reinicia la sesión de desafío activo y ventana temporal de anti-spoofing.
  void resetLivenessSession() {
    _recentLiveScores.clear();
    _sawEyeClosed = false;
    _baselineYawDeg = null;
    _challengePassed = activeChallenge == ActiveLivenessChallenge.none;
  }

  void setActiveChallenge(ActiveLivenessChallenge challenge) {
    activeChallenge = challenge;
    resetLivenessSession();
  }

  void resetEnrollmentBuffer() {
    _pendingEnrollmentSamples.clear();
  }

  /// Actualiza la máquina de estados del desafío activo con las señales en vivo del rostro.
  void updateActiveChallengeState(DetectedFaceFrame face) {
    if (activeChallenge == ActiveLivenessChallenge.none) {
      _challengePassed = true;
      return;
    }
    if (_challengePassed) return;

    switch (activeChallenge) {
      case ActiveLivenessChallenge.none:
        _challengePassed = true;
        break;
      case ActiveLivenessChallenge.blink:
        final blinkL = face.blendshapes['eyeBlinkLeft'] ?? 0.0;
        final blinkR = face.blendshapes['eyeBlinkRight'] ?? 0.0;
        final avgBlink = (blinkL + blinkR) * 0.5;
        if (avgBlink >= 0.58) {
          _sawEyeClosed = true;
        } else if (_sawEyeClosed && avgBlink <= 0.25) {
          _challengePassed = true;
        }
        break;
      case ActiveLivenessChallenge.turnHead:
        _baselineYawDeg ??= face.yawDeg;
        if ((face.yawDeg - _baselineYawDeg!).abs() >= 14.0) {
          _challengePassed = true;
        }
        break;
    }
  }

  /// Ejecuta evaluación anti-spoofing híbrida:
  /// MiniFASNetV2 (votación temporal) + penalización por reflejo especular OLED + desafío activo.
  Future<LivenessResult> evaluateLiveness(DetectedFaceFrame face) async {
    updateActiveChallengeState(face);

    final tensor = face.miniFasNetInput;
    if (tensor == null || !_engine.isReady) {
      return LivenessResult.empty;
    }

    final raw = await _engine.runAntiSpoofing(tensor);
    final glare = face.quality?.specularGlareRatio ?? 0.0;

    // Penalización fotométrica conservadora ante reflejos intensos de pantallas OLED/LCD
    final glarePenalty = glare > 0.14 ? ((glare - 0.14) * 1.5).clamp(0.0, 0.35) : 0.0;
    final adjustedLive = (raw.liveScore - glarePenalty).clamp(0.0, 1.0);

    _recentLiveScores.addLast(adjustedLive);
    while (_recentLiveScores.length > smoothingWindow) {
      _recentLiveScores.removeFirst();
    }
    final smoothed =
        _recentLiveScores.fold<double>(0.0, (a, b) => a + b) / _recentLiveScores.length;

    final passivePassed =
        raw.predictedClass == ModelConstants.antiSpoofLiveClassIndex &&
        smoothed >= livenessThreshold;
    final challengeOk = isChallengePassed;
    final isLive = passivePassed && challengeOk;

    String reason;
    if (!passivePassed) {
      reason = glare > 0.14
          ? 'Posible ataque de pantalla (reflejo especular + MiniFASNetV2)'
          : 'Prueba de vida pasiva rechazada (${(smoothed * 100).toStringAsFixed(0)}%)';
    } else if (!challengeOk) {
      reason = 'Completa el desafío: ${activeChallenge.instruction}';
    } else {
      reason = 'Rostro real verificado (${(smoothed * 100).toStringAsFixed(0)}%)';
    }

    return LivenessResult(
      isLive: isLive,
      liveScore: raw.liveScore,
      smoothedLiveScore: smoothed,
      spoofClass0Score: raw.spoof0Score,
      spoofClass2Score: raw.spoof2Score,
      predictedClass: raw.predictedClass,
      specularGlareRatio: glare,
      activeChallengePassed: challengeOk,
      inferenceTimeMs: raw.inferenceTimeMs,
      reason: reason,
    );
  }

  /// Paso de verificación facial 1:N en tiempo real:
  /// 1) Evalúa prueba de vida (si falla, bloquea inmediatamente)
  /// 2) Extrae embedding con MobileFaceNet
  /// 3) Compara por similitud coseno contra usuarios locales cifrados
  Future<RecognitionResult> verifyFrame(DetectedFaceFrame face) async {
    final liveness = await evaluateLiveness(face);
    if (!liveness.isLive) {
      return RecognitionResult(
        matched: false,
        liveness: liveness,
        similarity: 0.0,
        threshold: cosineThreshold,
        inferenceTimeMs: liveness.inferenceTimeMs,
        message: liveness.reason,
      );
    }

    final faceTensor = face.mobileFaceNetInput;
    if (faceTensor == null || !_engine.isReady) {
      return RecognitionResult(
        matched: false,
        liveness: liveness,
        similarity: 0.0,
        threshold: cosineThreshold,
        inferenceTimeMs: liveness.inferenceTimeMs,
        message: 'Esperando recorte facial alineado 112x112',
      );
    }

    final embResult = await _engine.extractEmbedding(faceTensor);
    final totalMs = liveness.inferenceTimeMs + embResult.inferenceTimeMs;

    if (_cachedUsers.isEmpty) {
      await refreshUsersCache();
    }
    if (_cachedUsers.isEmpty) {
      return RecognitionResult(
        matched: false,
        liveness: liveness,
        similarity: 0.0,
        threshold: cosineThreshold,
        inferenceTimeMs: totalMs,
        message: 'Rostro real verificado, pero no hay usuarios registrados aún.',
      );
    }

    BiometricUser? bestUser;
    var bestSim = -1.0;
    for (final user in _cachedUsers) {
      if (user.embedding.length != embResult.embedding.length) continue;
      final sim = VectorMath.cosineSimilarity(embResult.embedding, user.embedding);
      if (sim > bestSim) {
        bestSim = sim;
        bestUser = user;
      }
    }

    final matched = bestUser != null && bestSim >= cosineThreshold;
    return RecognitionResult(
      matched: matched,
      liveness: liveness,
      matchedUser: matched ? bestUser : null,
      similarity: bestSim < 0 ? 0.0 : bestSim,
      threshold: cosineThreshold,
      inferenceTimeMs: totalMs,
      message: matched
          ? 'Identidad confirmada: ${bestUser.name} (${(bestSim * 100).toStringAsFixed(1)}%)'
          : 'No coincide (máx. ${(bestSim.clamp(0.0, 1.0) * 100).toStringAsFixed(1)}%, umbral ${(cosineThreshold * 100).toStringAsFixed(0)}%)',
    );
  }

  /// Captura una muestra válida para registro multi-muestra (3 capturas con Quality Gate + Liveness).
  /// Al alcanzar las 3 muestras calcula el centroide L2 y guarda el perfil cifrado en SQLite.
  Future<EnrollmentProgress> captureEnrollmentSample({
    required String userName,
    required DetectedFaceFrame face,
    String notes = '',
  }) async {
    const requiredSamples = ModelConstants.enrollmentSamplesRequired;

    if (face.quality != null && !face.quality!.passed) {
      return EnrollmentProgress(
        capturedCount: _pendingEnrollmentSamples.length,
        requiredCount: requiredSamples,
        statusMessage: 'Quality Gate: ${face.quality!.summary}',
      );
    }

    final liveness = await evaluateLiveness(face);
    if (!liveness.isLive) {
      return EnrollmentProgress(
        capturedCount: _pendingEnrollmentSamples.length,
        requiredCount: requiredSamples,
        statusMessage: 'Anti-Spoofing: ${liveness.reason}',
      );
    }

    final tensor = face.mobileFaceNetInput;
    if (tensor == null || !_engine.isReady) {
      return EnrollmentProgress(
        capturedCount: _pendingEnrollmentSamples.length,
        requiredCount: requiredSamples,
        statusMessage: 'Preparando alineación facial 112x112...',
      );
    }

    final emb = await _engine.extractEmbedding(tensor);
    _pendingEnrollmentSamples.add(emb.embedding);

    if (_pendingEnrollmentSamples.length < requiredSamples) {
      return EnrollmentProgress(
        capturedCount: _pendingEnrollmentSamples.length,
        requiredCount: requiredSamples,
        statusMessage:
            'Muestra ${_pendingEnrollmentSamples.length}/$requiredSamples capturada. '
            'Mantén el rostro estable para la siguiente.',
      );
    }

    final centroid = VectorMath.normalizedCentroid(_pendingEnrollmentSamples);
    final saved = await _db.insertUser(
      name: userName,
      embedding: centroid,
      samplesCount: _pendingEnrollmentSamples.length,
      notes: notes,
    );
    _pendingEnrollmentSamples.clear();
    await refreshUsersCache();

    return EnrollmentProgress(
      capturedCount: requiredSamples,
      requiredCount: requiredSamples,
      statusMessage: 'Usuario "${saved.name}" registrado y cifrado (AES-256-GCM).',
      completedUser: saved,
    );
  }

  Future<void> deleteUser(int id) async {
    await _db.deleteUser(id);
    await refreshUsersCache();
  }
}
