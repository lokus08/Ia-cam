import 'dart:collection';
import 'dart:math' as math;
import 'dart:ui';

import '../core/constants/model_constants.dart';
import '../data/models/face_frame_analysis.dart';
import '../data/models/rppg_reading.dart';
import '../data/models/stress_metrics.dart';
import 'rppg_estimator.dart';

/// Línea base personal calibrada en reposo neutral (10–15 s).
class PersonalBaseline {
  const PersonalBaseline({
    required this.calibratedAt,
    required this.baselineBlinksPerMin,
    required this.baselineLipTension,
    required this.baselineBrowTension,
    required this.baselineGazeShift,
    required this.baselineBpm,
    required this.baselinePitchHz,
    required this.baselinePauseRatio,
    this.lipTensionStd = 0.05,
    this.browTensionStd = 0.05,
    this.gazeShiftStd = 0.05,
  });

  final DateTime calibratedAt;
  final double baselineBlinksPerMin;
  final double baselineLipTension;
  final double baselineBrowTension;
  final double baselineGazeShift;
  final double baselineBpm;
  final double baselinePitchHz;
  final double baselinePauseRatio;
  final double lipTensionStd;
  final double browTensionStd;
  final double gazeShiftStd;

  Map<String, dynamic> toJson() => {
        'calibrated_at': calibratedAt.toIso8601String(),
        'blinks_per_min': double.parse(baselineBlinksPerMin.toStringAsFixed(1)),
        'lip_tension': double.parse(baselineLipTension.toStringAsFixed(3)),
        'lip_tension_std': double.parse(lipTensionStd.toStringAsFixed(3)),
        'brow_tension': double.parse(baselineBrowTension.toStringAsFixed(3)),
        'brow_tension_std': double.parse(browTensionStd.toStringAsFixed(3)),
        'gaze_shift': double.parse(baselineGazeShift.toStringAsFixed(3)),
        'gaze_shift_std': double.parse(gazeShiftStd.toStringAsFixed(3)),
        'bpm': double.parse(baselineBpm.toStringAsFixed(1)),
        'pitch_hz': double.parse(baselinePitchHz.toStringAsFixed(1)),
        'pause_ratio': double.parse(baselinePauseRatio.toStringAsFixed(3)),
      };
}

/// Motor experimental de indicadores de estrés, tensión y carga cognitiva (0–100).
/// Combina señales visuales (EAR/parpadeo, iris, micro-tensión labial/cejas), rPPG POS
/// y métricas vocales/STT 100% offline. Nunca emite veredictos de veracidad o engaño.
class StressAnalyzerService {
  StressAnalyzerService({
    RppgEstimator? rppgEstimator,
    this.calibrationDurationSec = ModelConstants.defaultCalibrationSeconds,
  }) : _rppg = rppgEstimator ?? RppgEstimator();

  final RppgEstimator _rppg;
  final double calibrationDurationSec;

  DateTime? _sessionStart;
  double? _lastTimestampSec;
  double? _lastYaw;
  double? _lastPitch;
  Offset? _lastNormIris;

  // Estado de parpadeo (histéresis EAR + blendshape)
  bool _eyesCurrentlyClosed = false;
  final Queue<double> _blinkTimestampsSec = Queue<double>();

  // Calibración personal de línea base
  bool _calibrating = false;
  double _calibrationStartSec = 0.0;
  PersonalBaseline? _baseline;
  final List<double> _calLip = <double>[];
  final List<double> _calBrow = <double>[];
  final List<double> _calGaze = <double>[];
  final List<double> _calBpm = <double>[];
  final List<double> _calPitch = <double>[];
  final List<double> _calPause = <double>[];

  // Suavizado asimétrico independiente de FPS + detector de picos con decaimiento (3.2 s)
  double _smoothedTension = 14.0;
  double _smoothedGazeShift = 0.0;
  double _peakLoad = 0.0;
  bool _hasProcessedFrame = false;
  double _lastHistoryRecordSec = -1.0;

  final List<StressMetricsSnapshot> _history = <StressMetricsSnapshot>[];
  final List<SessionEventMarker> _markers = <SessionEventMarker>[];
  StressMetricsSnapshot _latest = StressMetricsSnapshot.initial();

  PersonalBaseline? get baseline => _baseline;
  bool get isCalibrating => _calibrating;
  StressMetricsSnapshot get latest => _latest;
  List<StressMetricsSnapshot> get history => List.unmodifiable(_history);
  List<SessionEventMarker> get markers => List.unmodifiable(_markers);

  /// Inicia una sesión limpia (conservando o reiniciando calibración).
  void resetSession({bool clearBaseline = false}) {
    _sessionStart = null;
    _lastTimestampSec = null;
    _lastYaw = null;
    _lastPitch = null;
    _lastNormIris = null;
    _eyesCurrentlyClosed = false;
    _blinkTimestampsSec.clear();
    _rppg.reset();
    _smoothedTension = 14.0;
    _smoothedGazeShift = 0.0;
    _peakLoad = 0.0;
    _hasProcessedFrame = false;
    _lastHistoryRecordSec = -1.0;
    _history.clear();
    _markers.clear();
    _calibrating = false;
    if (clearBaseline) {
      _baseline = null;
    }
    _latest = StressMetricsSnapshot.initial();
  }

  /// Arranca la calibración personal de línea base (12 s en reposo neutral).
  void startBaselineCalibration() {
    _calibrating = true;
    _calibrationStartSec = _latest.elapsedSec;
    _calLip.clear();
    _calBrow.clear();
    _calGaze.clear();
    _calBpm.clear();
    _calPitch.clear();
    _calPause.clear();
  }

  /// Coloca un marcador de pregunta/evento sobre la línea de tiempo actual.
  SessionEventMarker addEventMarker(String label) {
    final trimmed = label.trim().isEmpty
        ? 'Evento #${_markers.length + 1}'
        : label.trim();
    final marker = SessionEventMarker(
      timestamp: DateTime.now(),
      elapsedSec: _latest.elapsedSec,
      label: trimmed,
      tensionIndexAtEvent: _latest.tensionIndex,
      bpmAtEvent: _latest.rppg.bpm,
      transcriptSnippet: _latest.vocal.recentTranscript,
    );
    _markers.add(marker);
    return marker;
  }

  /// Calcula Eye Aspect Ratio (EAR) geométrico a partir de los 16 puntos del contorno ocular
  /// de MediaPipe (`FaceContourType.leftEye` / `rightEye`).
  static double computeGeometricEar(List<Offset> eyeContour) {
    if (eyeContour.length < 12) return 0.30;
    // Índice 0 = comisura externa, índice 8 = comisura interna
    final outer = eyeContour[0];
    final inner = eyeContour[8];
    final horiz = (outer - inner).distance;
    if (horiz <= 1e-4) return 0.30;

    // Pares verticales superior/inferior (párpado superior: 3,4,5; inferior: 13,12,11)
    final v1 = (eyeContour[3] - eyeContour[13]).distance;
    final v2 = (eyeContour[4] - eyeContour[12]).distance;
    final v3 = (eyeContour[5] - eyeContour[11]).distance;
    return ((v1 + v2 + v3) / (3.0 * horiz)).clamp(0.05, 0.55);
  }

  /// Procesa un frame facial + lecturas vocales/STT actuales y devuelve el snapshot en tiempo real.
  StressMetricsSnapshot processFrame({
    required DetectedFaceFrame face,
    VocalSpeechMetrics vocal = VocalSpeechMetrics.empty,
    DateTime? nowOverride,
  }) {
    final now = nowOverride ?? DateTime.now();
    _sessionStart ??= now;
    final tSec = now.difference(_sessionStart!).inMicroseconds / 1e6;
    final dt = _lastTimestampSec == null
        ? 0.033
        : (tSec - _lastTimestampSec!).clamp(0.005, 0.5);
    _lastTimestampSec = tSec;

    // 1. EAR geométrico + blendshape de parpadeo + detección de ráfagas
    final earL = computeGeometricEar(face.leftEyeContour);
    final earR = computeGeometricEar(face.rightEyeContour);
    final geomEar = (earL + earR) * 0.5;
    final bsBlinkL = face.blendshapes['eyeBlinkLeft'] ?? 0.0;
    final bsBlinkR = face.blendshapes['eyeBlinkRight'] ?? 0.0;
    final avgBsBlink = (bsBlinkL + bsBlinkR) * 0.5;

    final isClosed = avgBsBlink >= 0.50 || geomEar <= 0.19;
    final isOpen = avgBsBlink <= 0.24 && geomEar >= 0.22;
    if (isClosed && !_eyesCurrentlyClosed) {
      _eyesCurrentlyClosed = true;
    } else if (isOpen && _eyesCurrentlyClosed) {
      _eyesCurrentlyClosed = false;
      _blinkTimestampsSec.addLast(tSec);
    }

    // Ventana deslizante de 60 s para parpadeos/minuto y 3.0 s para ráfagas rápidas
    while (_blinkTimestampsSec.isNotEmpty &&
        (tSec - _blinkTimestampsSec.first) > 60.0) {
      _blinkTimestampsSec.removeFirst();
    }
    var recentBurstBlinks = 0;
    for (final bt in _blinkTimestampsSec) {
      if (tSec - bt <= 3.0) recentBurstBlinks++;
    }
    final effectiveWindowSec = math.max(8.0, math.min(60.0, tSec));
    final blinksPerMin =
        (_blinkTimestampsSec.length / effectiveWindowSec) * 60.0;

    // 2. Micro-tensión labial y mandibular (agregación FACS noisy-OR + compresión geométrica)
    final lipTension = _computeLipTension(face);

    // 3. Tensión de entrecejo / cejas / zona periorbital
    final browTension = _computeBrowTension(face);

    // 4. Desvíos bruscos de mirada (iris real + blendshapes eyeLook + cinemática de cabeza)
    final instantGazeShift = _computeGazeAndHeadShift(face, dt);
    final gazeAlpha = 1.0 - math.exp(-dt / 0.18);
    _smoothedGazeShift = _hasProcessedFrame
        ? (_smoothedGazeShift + (instantGazeShift - _smoothedGazeShift) * gazeAlpha)
        : instantGazeShift;

    // 5. Estimación rPPG POS (RGB frente + mejillas)
    RppgReading rppgReading = _rppg.latestReading;
    if (face.skinRoiSample != null) {
      final roi = face.skinRoiSample!;
      rppgReading = _rppg.addSample(
        timestampSec: tSec,
        r: roi.r,
        g: roi.g,
        b: roi.b,
        yawDeg: face.yawDeg,
        pitchDeg: face.pitchDeg,
      );
    }

    // 6. Gestión de calibración personal (10-15 s) guardando media y desviación estándar
    var calProgress = _baseline != null ? 1.0 : 0.0;
    if (_calibrating) {
      final calElapsed = tSec - _calibrationStartSec;
      calProgress = (calElapsed / calibrationDurationSec).clamp(0.0, 1.0);
      _calLip.add(lipTension);
      _calBrow.add(browTension);
      _calGaze.add(_smoothedGazeShift);
      if (rppgReading.isReliable) _calBpm.add(rppgReading.bpm);
      if (vocal.pitchHz != null) _calPitch.add(vocal.pitchHz!);
      if (vocal.isSpeaking) _calPause.add(vocal.pauseRatio);

      if (calElapsed >= calibrationDurationSec) {
        final lipMean = _avgOrDefault(_calLip, 0.08);
        final browMean = _avgOrDefault(_calBrow, 0.06);
        final gazeMean = _avgOrDefault(_calGaze, 0.08);
        _baseline = PersonalBaseline(
          calibratedAt: now,
          baselineBlinksPerMin: blinksPerMin.clamp(9.0, 24.0),
          baselineLipTension: lipMean,
          baselineBrowTension: browMean,
          baselineGazeShift: gazeMean,
          lipTensionStd: _stdOrDefault(_calLip, lipMean, 0.045),
          browTensionStd: _stdOrDefault(_calBrow, browMean, 0.045),
          gazeShiftStd: _stdOrDefault(_calGaze, gazeMean, 0.05),
          baselineBpm: _avgOrDefault(_calBpm, 72.0),
          baselinePitchHz: _avgOrDefault(_calPitch, 145.0),
          baselinePauseRatio: _avgOrDefault(_calPause, 0.22),
        );
        _calibrating = false;
        calProgress = 1.0;
      }
    }

    // 7. Sub-componentes de tensión (fusión de curva fisiológica + desvío sobre línea base)
    final base = _baseline;

    // Parpadeo: ráfagas rápidas (2+ en 3s) + alerta ocular + desvío de tasa basal
    final eyeWide =
        ((face.blendshapes['eyeWideLeft'] ?? 0.0) + (face.blendshapes['eyeWideRight'] ?? 0.0)) *
            0.5;
    final burstStress = recentBurstBlinks >= 2
        ? ((recentBurstBlinks - 1) * 0.36).clamp(0.0, 0.85)
        : 0.0;
    final baseBlink = base?.baselineBlinksPerMin ?? 15.0;
    final blinkDelta = (blinksPerMin - baseBlink).abs();
    final rateRamp = ((tSec - 4.0) / 6.0).clamp(0.0, 1.0);
    final rateStress = ((blinkDelta / 11.0).clamp(0.0, 1.0)) * rateRamp;
    final blinkStress = _noisyOr(<double>[
      rateStress * 0.85,
      burstStress,
      _softCurve(eyeWide, floor: 0.08, fullScale: 0.45) * 0.55,
    ]);

    final lipStress = _calibratedSignalStress(
      current: lipTension,
      baselineMean: base?.baselineLipTension,
      baselineStd: base?.lipTensionStd,
      absFloor: 0.03,
      absFullScale: 0.36,
    );
    final browStress = _calibratedSignalStress(
      current: browTension,
      baselineMean: base?.baselineBrowTension,
      baselineStd: base?.browTensionStd,
      absFloor: 0.02,
      absFullScale: 0.32,
    );
    final gazeStress = _calibratedSignalStress(
      current: _smoothedGazeShift,
      baselineMean: base?.baselineGazeShift,
      baselineStd: base?.gazeShiftStd,
      absFloor: 0.04,
      absFullScale: 0.38,
    );

    // Componente rPPG (solo pondera en el índice cuando tiene señal confiable SQI)
    var rppgStress = 0.0;
    if (rppgReading.isReliable) {
      final baseBpm = base?.baselineBpm ?? 74.0;
      final bpmDelta = (rppgReading.bpm - baseBpm).clamp(0.0, 42.0);
      rppgStress =
          (_softCurve(bpmDelta, floor: 2.0, fullScale: 24.0) * rppgReading.sqi)
              .clamp(0.0, 1.0);
    }

    // Componente vocal + STT español (solo pondera si el micrófono reporta actividad)
    final vocalActive = vocal.isSpeaking ||
        vocal.hesitationCount > 0 ||
        vocal.wordsPerMinute > 0 ||
        vocal.responseLatencyMs > 0;
    final vocalStress = vocalActive ? _computeVocalStress(vocal, base) : 0.0;

    // 8. Ponderación dinámica normalizada sobre modalidades activas (sensores apagados no diluyen a 0)
    final blinkWeight = 0.16 * (0.35 + 0.65 * rateRamp);
    const lipWeight = 0.28;
    const browWeight = 0.22;
    const gazeWeight = 0.24;
    final rppgWeight = rppgReading.isReliable ? (0.18 * rppgReading.sqi) : 0.0;
    final vocalWeight = vocalActive ? 0.22 : 0.0;

    final totalWeight =
        blinkWeight + lipWeight + browWeight + gazeWeight + rppgWeight + vocalWeight;
    final weightedAvg = (blinkWeight * blinkStress +
            lipWeight * lipStress +
            browWeight * browStress +
            gazeWeight * gazeStress +
            rppgWeight * rppgStress +
            vocalWeight * vocalStress) /
        math.max(1e-6, totalWeight);

    // Impulso por canal dominante: una micro-expresión clara en un solo eje
    // (ej. fruncir ceño o apretar labios) debe reflejarse de inmediato en el índice.
    final dominantVisual = math.max(
      math.max(lipStress, browStress),
      math.max(gazeStress, blinkStress),
    );
    final combinedLoad = (0.72 * weightedAvg + 0.28 * dominantVisual).clamp(0.0, 1.0);

    // Detector de pico con decaimiento (3.2 s) para retener breves micro-expresiones
    if (!_hasProcessedFrame || combinedLoad >= _peakLoad) {
      final attackAlpha = 1.0 - math.exp(-dt / 0.16);
      _peakLoad = _hasProcessedFrame
          ? (_peakLoad + (combinedLoad - _peakLoad) * attackAlpha)
          : combinedLoad;
    } else {
      final decay = math.exp(-dt / 3.2);
      _peakLoad = combinedLoad + (_peakLoad - combinedLoad) * decay;
    }

    final effectiveLoad = (0.58 * combinedLoad + 0.42 * _peakLoad).clamp(0.0, 1.0);

    // Piso basal fisiológico natural (~14/100 en reposo despierto, nunca "0" muerto)
    final rawIndex = (14.0 + effectiveLoad * 86.0).clamp(14.0, 100.0);

    // Suavizado EMA asimétrico independiente de FPS (subida ágil 0.35s, bajada estable 1.35s)
    if (!_hasProcessedFrame) {
      _smoothedTension = rawIndex;
      _hasProcessedFrame = true;
    } else {
      final tau = rawIndex >= _smoothedTension ? 0.35 : 1.35;
      final alpha = 1.0 - math.exp(-dt / tau);
      _smoothedTension += (rawIndex - _smoothedTension) * alpha;
    }
    final clampedIndex = _smoothedTension.clamp(0.0, 100.0);

    final label = _calibrating
        ? 'Calibrando línea base (${(calProgress * 100).toStringAsFixed(0)}%)'
        : _labelForTension(clampedIndex);

    final snapshot = StressMetricsSnapshot(
      timestamp: now,
      elapsedSec: tSec,
      tensionIndex: clampedIndex,
      isCalibrating: _calibrating,
      calibrationProgress: calProgress,
      ear: geomEar,
      blinksPerMinute: blinksPerMin,
      lipTensionScore: lipStress,
      gazeShiftScore: gazeStress,
      browTensionScore: browStress,
      rppgStressComponent: rppgStress,
      vocalStressComponent: vocalStress,
      rppg: rppgReading,
      vocal: vocal,
      levelLabel: label,
    );

    _latest = snapshot;

    // Guardar historial a ~2 Hz (máx 1200 puntos = 10 min) para gráficos fluidos y export CSV/JSON
    if (tSec - _lastHistoryRecordSec >= 0.45) {
      _lastHistoryRecordSec = tSec;
      _history.add(snapshot);
      if (_history.length > 1200) {
        _history.removeAt(0);
      }
    }

    return snapshot;
  }

  /// Combina una señal instantánea con su curva fisiológica absoluta y, si existe
  /// calibración personal, con el incremento positivo normalizado sobre la media+std.
  static double _calibratedSignalStress({
    required double current,
    required double? baselineMean,
    required double? baselineStd,
    required double absFloor,
    required double absFullScale,
  }) {
    final absScore = _softCurve(current, floor: absFloor, fullScale: absFullScale);
    if (baselineMean == null) return absScore;

    final scale = math.max((baselineStd ?? 0.05) * 2.4, 0.14);
    final relDelta = ((current - baselineMean) / scale).clamp(0.0, 1.0);
    final relScore = math.pow(relDelta, 0.80).toDouble();
    return (0.65 * relScore + 0.35 * absScore).clamp(0.0, 1.0);
  }

  /// Curva cóncava suave para dar buena resolución a micro-expresiones sutiles (0.05–0.35)
  /// sin saturar prematuramente al 100%.
  static double _softCurve(
    double value, {
    required double floor,
    required double fullScale,
    double gamma = 0.78,
  }) {
    if (fullScale <= floor) return 0.0;
    final norm = ((value - floor) / (fullScale - floor)).clamp(0.0, 1.0);
    if (norm <= 0.0) return 0.0;
    return math.pow(norm, gamma).toDouble().clamp(0.0, 1.0);
  }

  /// Agregación probabilística noisy-OR para Action Units (AUs) faciales:
  /// evita que AUs antagónicos o en cero diluyan un AU claramente activado.
  static double _noisyOr(List<double> cues) {
    var oneMinusProd = 1.0;
    for (final c in cues) {
      oneMinusProd *= (1.0 - c.clamp(0.0, 1.0));
    }
    return (1.0 - oneMinusProd).clamp(0.0, 1.0);
  }

  double _computeLipTension(DetectedFaceFrame face) {
    final bs = face.blendshapes;
    final press = ((bs['mouthPressLeft'] ?? 0.0) + (bs['mouthPressRight'] ?? 0.0)) * 0.5;
    final frown = ((bs['mouthFrownLeft'] ?? 0.0) + (bs['mouthFrownRight'] ?? 0.0)) * 0.5;
    final stretch =
        ((bs['mouthStretchLeft'] ?? 0.0) + (bs['mouthStretchRight'] ?? 0.0)) * 0.5;
    final pucker = math.max(bs['mouthPucker'] ?? 0.0, bs['mouthFunnel'] ?? 0.0);
    final roll = ((bs['mouthRollLower'] ?? 0.0) + (bs['mouthRollUpper'] ?? 0.0)) * 0.5;
    final shrug = ((bs['mouthShrugLower'] ?? 0.0) + (bs['mouthShrugUpper'] ?? 0.0)) * 0.5;
    final mouthClose = bs['mouthClose'] ?? 0.0;
    final jawShift = math.max(
      bs['jawForward'] ?? 0.0,
      math.max(bs['jawLeft'] ?? 0.0, bs['jawRight'] ?? 0.0),
    );

    final bsScore = _noisyOr(<double>[
      press * 0.95,
      frown * 0.78,
      stretch * 0.78,
      roll * 0.85,
      shrug * 0.60,
      pucker * 0.60,
      mouthClose * 0.45,
      jawShift * 0.65,
    ]);

    // Complemento geométrico: compresión vertical de labios respecto al ancho de boca
    var geomTension = 0.0;
    if (face.upperLipContour.length >= 6 && face.lowerLipContour.length >= 6) {
      final mouthWidth =
          (face.upperLipContour.first - face.upperLipContour.last).distance;
      final midUpper = face.upperLipContour[face.upperLipContour.length ~/ 2];
      final midLower = face.lowerLipContour[face.lowerLipContour.length ~/ 2];
      final lipHeight = (midLower - midUpper).distance;
      if (mouthWidth > 4.0) {
        final ratio = lipHeight / mouthWidth;
        // Labios comprimidos -> ratio bajo (< 0.24)
        geomTension = ((0.25 - ratio) / 0.16).clamp(0.0, 1.0);
      }
    }

    return bs.isNotEmpty
        ? math.max(bsScore, 0.75 * bsScore + 0.35 * geomTension).clamp(0.0, 1.0)
        : geomTension;
  }

  double _computeBrowTension(DetectedFaceFrame face) {
    final bs = face.blendshapes;
    if (bs.isEmpty) return 0.0;
    final browDown =
        ((bs['browDownLeft'] ?? 0.0) + (bs['browDownRight'] ?? 0.0)) * 0.5;
    final browInnerUp = bs['browInnerUp'] ?? 0.0;
    final browOuterUp =
        ((bs['browOuterUpLeft'] ?? 0.0) + (bs['browOuterUpRight'] ?? 0.0)) * 0.5;
    final eyeSquint =
        ((bs['eyeSquintLeft'] ?? 0.0) + (bs['eyeSquintRight'] ?? 0.0)) * 0.5;
    final cheekSquint =
        ((bs['cheekSquintLeft'] ?? 0.0) + (bs['cheekSquintRight'] ?? 0.0)) * 0.5;
    final noseSneer =
        ((bs['noseSneerLeft'] ?? 0.0) + (bs['noseSneerRight'] ?? 0.0)) * 0.5;

    return _noisyOr(<double>[
      browDown * 0.95,
      browInnerUp * 0.85,
      eyeSquint * 0.75,
      noseSneer * 0.70,
      browOuterUp * 0.45,
      cheekSquint * 0.45,
    ]);
  }

  double _computeGazeAndHeadShift(DetectedFaceFrame face, double dt) {
    final bs = face.blendshapes;
    // Desvío ocular real desde blendshapes de iris
    final lookMag = [
      bs['eyeLookInLeft'] ?? 0.0,
      bs['eyeLookOutLeft'] ?? 0.0,
      bs['eyeLookUpLeft'] ?? 0.0,
      bs['eyeLookDownLeft'] ?? 0.0,
      bs['eyeLookInRight'] ?? 0.0,
      bs['eyeLookOutRight'] ?? 0.0,
      bs['eyeLookUpRight'] ?? 0.0,
      bs['eyeLookDownRight'] ?? 0.0,
    ].fold<double>(0.0, math.max);

    // Velocidad de desplazamiento normalizado del iris dentro de la caja facial
    var irisVelocity = 0.0;
    if (face.leftIrisCenter != null &&
        face.rightIrisCenter != null &&
        face.boundingBox.width > 10) {
      final midIris = Offset(
        (face.leftIrisCenter!.dx + face.rightIrisCenter!.dx) * 0.5,
        (face.leftIrisCenter!.dy + face.rightIrisCenter!.dy) * 0.5,
      );
      final normIris = Offset(
        (midIris.dx - face.boundingBox.left) / face.boundingBox.width,
        (midIris.dy - face.boundingBox.top) / math.max(1.0, face.boundingBox.height),
      );
      if (_lastNormIris != null) {
        irisVelocity = ((normIris - _lastNormIris!).distance / dt).clamp(0.0, 1.0);
      }
      _lastNormIris = normIris;
    }

    // Velocidad angular de cabeza (yaw/pitch) + desvío sostenido de postura (> 12°)
    var headVel = 0.0;
    if (_lastYaw != null && _lastPitch != null) {
      final dYaw = (face.yawDeg - _lastYaw!).abs();
      final dPitch = (face.pitchDeg - _lastPitch!).abs();
      final degPerSec = math.sqrt(dYaw * dYaw + dPitch * dPitch) / dt;
      headVel = (degPerSec / 38.0).clamp(0.0, 1.0);
    }
    _lastYaw = face.yawDeg;
    _lastPitch = face.pitchDeg;

    final headAngle = math.sqrt(face.yawDeg * face.yawDeg + face.pitchDeg * face.pitchDeg);
    final headAversion = ((headAngle - 12.0) / 24.0).clamp(0.0, 1.0);

    return _noisyOr(<double>[
      lookMag * 0.90,
      irisVelocity * 0.65,
      headVel * 0.72,
      headAversion * 0.50,
    ]);
  }

  double _computeVocalStress(VocalSpeechMetrics vocal, PersonalBaseline? base) {
    var pitchComponent = 0.0;
    if (vocal.pitchHz != null) {
      final refPitch = base?.baselinePitchHz ?? 145.0;
      final pitchShift = ((vocal.pitchHz! - refPitch).abs() / 38.0).clamp(0.0, 1.0);
      final pitchVar = (vocal.pitchVariability / 28.0).clamp(0.0, 1.0);
      pitchComponent = (0.6 * pitchShift + 0.4 * pitchVar).clamp(0.0, 1.0);
    }

    final pauseComponent =
        ((vocal.pauseRatio - (base?.baselinePauseRatio ?? 0.22)) / 0.32)
            .clamp(0.0, 1.0);
    final latencyComponent = (vocal.responseLatencyMs / 2000.0).clamp(0.0, 1.0);
    final hesitationComponent = (vocal.hesitationCount / 4.0).clamp(0.0, 1.0);

    return _noisyOr(<double>[
      pitchComponent * 0.65,
      pauseComponent * 0.60,
      latencyComponent * 0.55,
      hesitationComponent * 0.70,
    ]);
  }

  static double _avgOrDefault(List<double> values, double fallback) {
    if (values.isEmpty) return fallback;
    final sum = values.fold<double>(0.0, (a, b) => a + b);
    return sum / values.length;
  }

  static double _stdOrDefault(List<double> values, double mean, double floor) {
    if (values.length < 2) return floor;
    var sumSq = 0.0;
    for (final v in values) {
      final d = v - mean;
      sumSq += d * d;
    }
    return math.max(floor, math.sqrt(sumSq / values.length));
  }

  static String _labelForTension(double idx) {
    if (idx < 35) return 'Baja / Basal';
    if (idx < 65) return 'Moderada (Carga Cognitiva)';
    return 'Alta Tensión (Orientativo)';
  }
}
