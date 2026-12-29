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
  });

  final DateTime calibratedAt;
  final double baselineBlinksPerMin;
  final double baselineLipTension;
  final double baselineBrowTension;
  final double baselineGazeShift;
  final double baselineBpm;
  final double baselinePitchHz;
  final double baselinePauseRatio;

  Map<String, dynamic> toJson() => {
        'calibrated_at': calibratedAt.toIso8601String(),
        'blinks_per_min': double.parse(baselineBlinksPerMin.toStringAsFixed(1)),
        'lip_tension': double.parse(baselineLipTension.toStringAsFixed(3)),
        'brow_tension': double.parse(baselineBrowTension.toStringAsFixed(3)),
        'gaze_shift': double.parse(baselineGazeShift.toStringAsFixed(3)),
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

  // Suavizado EMA e historial de sesión para gráficos y exportación JSON/CSV
  double _smoothedTension = 0.0;
  double _smoothedGazeShift = 0.0;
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
    _smoothedTension = 0.0;
    _smoothedGazeShift = 0.0;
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
        : math.max(0.005, tSec - _lastTimestampSec!);
    _lastTimestampSec = tSec;

    // 1. EAR geométrico + blendshape de parpadeo
    final earL = computeGeometricEar(face.leftEyeContour);
    final earR = computeGeometricEar(face.rightEyeContour);
    final geomEar = (earL + earR) * 0.5;
    final bsBlinkL = face.blendshapes['eyeBlinkLeft'] ?? 0.0;
    final bsBlinkR = face.blendshapes['eyeBlinkRight'] ?? 0.0;
    final avgBsBlink = (bsBlinkL + bsBlinkR) * 0.5;

    final isClosed = avgBsBlink >= 0.56 || geomEar <= 0.19;
    final isOpen = avgBsBlink <= 0.25 && geomEar >= 0.22;
    if (isClosed && !_eyesCurrentlyClosed) {
      _eyesCurrentlyClosed = true;
    } else if (isOpen && _eyesCurrentlyClosed) {
      _eyesCurrentlyClosed = false;
      _blinkTimestampsSec.addLast(tSec);
    }

    // Ventana deslizante de 60 s para parpadeos/minuto
    while (_blinkTimestampsSec.isNotEmpty &&
        (tSec - _blinkTimestampsSec.first) > 60.0) {
      _blinkTimestampsSec.removeFirst();
    }
    final effectiveWindowSec = math.max(10.0, math.min(60.0, tSec));
    final blinksPerMin =
        (_blinkTimestampsSec.length / effectiveWindowSec) * 60.0;

    // 2. Micro-tensión labial (blendshapes MediaPipe + compresión geométrica labial)
    final lipTension = _computeLipTension(face);

    // 3. Tensión de entrecejo / cejas
    final browTension = _computeBrowTension(face);

    // 4. Desvíos bruscos de mirada (iris real + blendshapes eyeLook + velocidad angular cabeza)
    final instantGazeShift = _computeGazeAndHeadShift(face, dt);
    _smoothedGazeShift = _smoothedGazeShift * 0.72 + instantGazeShift * 0.28;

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

    // 6. Gestión de calibración personal (10-15 s)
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
        _baseline = PersonalBaseline(
          calibratedAt: now,
          baselineBlinksPerMin: blinksPerMin.clamp(8.0, 26.0),
          baselineLipTension: _avgOrDefault(_calLip, 0.15),
          baselineBrowTension: _avgOrDefault(_calBrow, 0.12),
          baselineGazeShift: _avgOrDefault(_calGaze, 0.14),
          baselineBpm: _avgOrDefault(_calBpm, 72.0),
          baselinePitchHz: _avgOrDefault(_calPitch, 145.0),
          baselinePauseRatio: _avgOrDefault(_calPause, 0.22),
        );
        _calibrating = false;
        calProgress = 1.0;
      }
    }

    // 7. Sub-componentes de tensión respecto a línea base personal (o priors neutros)
    final base = _baseline;

    // Parpadeo: tanto supresión marcada (<8/min por carga cognitiva alta) como ráfaga (>28/min)
    final baseBlink = base?.baselineBlinksPerMin ?? 16.0;
    final blinkDelta = (blinksPerMin - baseBlink).abs();
    final blinkStress = tSec < 8.0 ? 0.0 : (blinkDelta / 16.0).clamp(0.0, 1.0);

    final lipStress =
        ((lipTension - (base?.baselineLipTension ?? 0.15)) / 0.45).clamp(0.0, 1.0);
    final browStress =
        ((browTension - (base?.baselineBrowTension ?? 0.12)) / 0.45).clamp(0.0, 1.0);
    final gazeStress =
        ((_smoothedGazeShift - (base?.baselineGazeShift ?? 0.12)) / 0.55)
            .clamp(0.0, 1.0);

    // Componente rPPG (ponderado por SQI para no inyectar ruido)
    var rppgStress = 0.0;
    if (rppgReading.isReliable) {
      final baseBpm = base?.baselineBpm ?? 74.0;
      final bpmDelta = (rppgReading.bpm - baseBpm).clamp(0.0, 45.0);
      rppgStress = ((bpmDelta / 28.0) * rppgReading.sqi).clamp(0.0, 1.0);
    }

    // Componente vocal + STT español (F0, pausas, latencia, vacilaciones)
    final vocalStress = _computeVocalStress(vocal, base);

    // Fusión ponderada -> Índice orientativo 0 a 100
    final rawIndex = (0.20 * blinkStress +
            0.22 * lipStress +
            0.13 * browStress +
            0.20 * gazeStress +
            0.13 * rppgStress +
            0.12 * vocalStress) *
        100.0;

    // Suavizado EMA para estabilidad visual
    _smoothedTension = _history.isEmpty
        ? rawIndex
        : (_smoothedTension * 0.80 + rawIndex * 0.20);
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
      lipTensionScore: lipTension,
      gazeShiftScore: _smoothedGazeShift,
      browTensionScore: browTension,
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

  double _computeLipTension(DetectedFaceFrame face) {
    final bs = face.blendshapes;
    final press = ((bs['mouthPressLeft'] ?? 0.0) + (bs['mouthPressRight'] ?? 0.0)) * 0.5;
    final frown = ((bs['mouthFrownLeft'] ?? 0.0) + (bs['mouthFrownRight'] ?? 0.0)) * 0.5;
    final stretch =
        ((bs['mouthStretchLeft'] ?? 0.0) + (bs['mouthStretchRight'] ?? 0.0)) * 0.5;
    final pucker = bs['mouthPucker'] ?? 0.0;
    final bsScore = (0.45 * press + 0.20 * frown + 0.20 * stretch + 0.15 * pucker)
        .clamp(0.0, 1.0);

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
        // Labios muy comprimidos -> ratio bajo (< 0.18)
        geomTension = ((0.24 - ratio) / 0.14).clamp(0.0, 1.0);
      }
    }

    return bs.isNotEmpty
        ? (0.75 * bsScore + 0.25 * geomTension).clamp(0.0, 1.0)
        : geomTension;
  }

  double _computeBrowTension(DetectedFaceFrame face) {
    final bs = face.blendshapes;
    if (bs.isEmpty) return 0.0;
    final browDown =
        ((bs['browDownLeft'] ?? 0.0) + (bs['browDownRight'] ?? 0.0)) * 0.5;
    final browUp = bs['browInnerUp'] ?? 0.0;
    final squint =
        ((bs['eyeSquintLeft'] ?? 0.0) + (bs['eyeSquintRight'] ?? 0.0)) * 0.5;
    return (0.50 * browDown + 0.25 * browUp + 0.25 * squint).clamp(0.0, 1.0);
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
        irisVelocity = ((normIris - _lastNormIris!).distance / dt).clamp(0.0, 2.0) / 2.0;
      }
      _lastNormIris = normIris;
    }

    // Velocidad angular de cabeza (yaw/pitch)
    var headVel = 0.0;
    if (_lastYaw != null && _lastPitch != null) {
      final dYaw = (face.yawDeg - _lastYaw!).abs();
      final dPitch = (face.pitchDeg - _lastPitch!).abs();
      final degPerSec = math.sqrt(dYaw * dYaw + dPitch * dPitch) / dt;
      headVel = (degPerSec / 65.0).clamp(0.0, 1.0);
    }
    _lastYaw = face.yawDeg;
    _lastPitch = face.pitchDeg;

    return (0.50 * lookMag + 0.25 * irisVelocity + 0.25 * headVel).clamp(0.0, 1.0);
  }

  double _computeVocalStress(VocalSpeechMetrics vocal, PersonalBaseline? base) {
    if (!vocal.isSpeaking && vocal.hesitationCount == 0 && vocal.wordsPerMinute <= 0) {
      return 0.0;
    }
    var pitchComponent = 0.0;
    if (vocal.pitchHz != null) {
      final refPitch = base?.baselinePitchHz ?? 145.0;
      final pitchShift = ((vocal.pitchHz! - refPitch).abs() / 45.0).clamp(0.0, 1.0);
      final pitchVar = (vocal.pitchVariability / 35.0).clamp(0.0, 1.0);
      pitchComponent = (0.6 * pitchShift + 0.4 * pitchVar).clamp(0.0, 1.0);
    }

    final pauseComponent =
        ((vocal.pauseRatio - (base?.baselinePauseRatio ?? 0.22)) / 0.40)
            .clamp(0.0, 1.0);
    final latencyComponent = (vocal.responseLatencyMs / 2500.0).clamp(0.0, 1.0);
    final hesitationComponent = (vocal.hesitationCount / 5.0).clamp(0.0, 1.0);

    return (0.30 * pitchComponent +
            0.25 * pauseComponent +
            0.20 * latencyComponent +
            0.25 * hesitationComponent)
        .clamp(0.0, 1.0);
  }

  static double _avgOrDefault(List<double> values, double fallback) {
    if (values.isEmpty) return fallback;
    final sum = values.fold<double>(0.0, (a, b) => a + b);
    return sum / values.length;
  }

  static String _labelForTension(double idx) {
    if (idx < 35) return 'Baja / Basal';
    if (idx < 65) return 'Moderada (Carga Cognitiva)';
    return 'Alta Tensión (Orientativo)';
  }
}
