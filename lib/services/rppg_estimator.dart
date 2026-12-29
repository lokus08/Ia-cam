import 'dart:collection';
import 'dart:math' as math;

import '../core/constants/model_constants.dart';
import '../core/math/signal_processing.dart';
import '../data/models/rppg_reading.dart';

class _RgbSample {
  const _RgbSample(this.tSec, this.r, this.g, this.b);
  final double tSec;
  final double r;
  final double g;
  final double b;
}

/// Estimador de pulso remoto sin contacto (rPPG) sobre ventana deslizante de 10 segundos.
/// Utiliza el algoritmo POS (Plane-Orthogonal-to-Skin) sobre medias RGB de frente/mejillas
/// con Head-Motion Gate y filtrado de calidad SQI/SNR.
class RppgEstimator {
  RppgEstimator({
    this.windowSeconds = ModelConstants.rppgWindowSeconds,
    this.minSecondsForEstimate = ModelConstants.rppgMinSecondsForEstimate,
    this.resampleHz = ModelConstants.rppgResampleHz,
    this.motionGateDegPerSec = ModelConstants.rppgMotionGateDegPerSec,
  });

  final double windowSeconds;
  final double minSecondsForEstimate;
  final double resampleHz;
  final double motionGateDegPerSec;

  final Queue<_RgbSample> _buffer = Queue<_RgbSample>();
  double? _lastT;
  double? _lastYaw;
  double? _lastPitch;
  double _smoothedBpm = 0.0;
  DateTime? _motionPauseUntil;
  RppgReading _lastReading = RppgReading.empty;

  RppgReading get latestReading => _lastReading;

  void reset() {
    _buffer.clear();
    _lastT = null;
    _lastYaw = null;
    _lastPitch = null;
    _smoothedBpm = 0.0;
    _motionPauseUntil = null;
    _lastReading = RppgReading.empty;
  }

  /// Agrega una muestra RGB (frente + mejillas) con timestamp en segundos y ángulos de cabeza.
  RppgReading addSample({
    required double timestampSec,
    required double r,
    required double g,
    required double b,
    double yawDeg = 0.0,
    double pitchDeg = 0.0,
  }) {
    // Head-Motion Gate: pausar actualización si la cabeza rota rápido
    var motionPaused = false;
    if (_lastT != null && _lastYaw != null && _lastPitch != null) {
      final dt = timestampSec - _lastT!;
      if (dt > 0.005) {
        final dYaw = yawDeg - _lastYaw!;
        final dPitch = pitchDeg - _lastPitch!;
        final angularSpeed = math.sqrt(dYaw * dYaw + dPitch * dPitch) / dt;
        if (angularSpeed > motionGateDegPerSec) {
          _motionPauseUntil = DateTime.now().add(const Duration(milliseconds: 900));
        }
      }
    }
    _lastT = timestampSec;
    _lastYaw = yawDeg;
    _lastPitch = pitchDeg;

    if (_motionPauseUntil != null && DateTime.now().isBefore(_motionPauseUntil!)) {
      motionPaused = true;
    }

    if (!motionPaused) {
      _buffer.addLast(_RgbSample(timestampSec, r, g, b));
    }

    // Mantener estrictamente ventana deslizante de [windowSeconds]
    while (_buffer.isNotEmpty &&
        (timestampSec - _buffer.first.tSec) > windowSeconds) {
      _buffer.removeFirst();
    }

    if (_buffer.length < 15) {
      _lastReading = RppgReading(
        bpm: _smoothedBpm,
        sqi: 0,
        snrRatio: 0,
        windowCoverage: 0,
        motionPaused: motionPaused,
        waveform: const <double>[],
        greenChannelMean: g,
        algorithm: 'POS-RGB',
      );
      return _lastReading;
    }

    final spanSec = _buffer.last.tSec - _buffer.first.tSec;
    final coverage = (spanSec / windowSeconds).clamp(0.0, 1.0);
    if (spanSec < minSecondsForEstimate) {
      _lastReading = RppgReading(
        bpm: _smoothedBpm,
        sqi: 0,
        snrRatio: 0,
        windowCoverage: coverage,
        motionPaused: motionPaused,
        waveform: _quickWaveformPreview(),
        greenChannelMean: g,
        algorithm: 'POS-RGB',
      );
      return _lastReading;
    }

    final ts = <double>[for (final s in _buffer) s.tSec];
    final rs = <double>[for (final s in _buffer) s.r];
    final gs = <double>[for (final s in _buffer) s.g];
    final bs = <double>[for (final s in _buffer) s.b];

    final uR = SignalProcessing.resampleUniform(ts, rs, resampleHz);
    final uG = SignalProcessing.resampleUniform(ts, gs, resampleHz);
    final uB = SignalProcessing.resampleUniform(ts, bs, resampleHz);

    // Usar POS (RGB) si los 3 canales tienen variación válida; si no, fallback canal verde
    final hasColorChannels = SignalProcessing.mean(uR) > 1.0 &&
        SignalProcessing.mean(uG) > 1.0 &&
        SignalProcessing.mean(uB) > 1.0;

    final List<double> pulseSignal;
    final String algoName;
    if (hasColorChannels) {
      final pos = SignalProcessing.computePosPulseSignal(
        r: uR,
        g: uG,
        b: uB,
        sampleRateHz: resampleHz,
      );
      if (SignalProcessing.standardDeviation(pos) > 1e-6) {
        pulseSignal = pos;
        algoName = 'POS-RGB';
      } else {
        pulseSignal = SignalProcessing.detrendLinear(uG);
        algoName = 'Green-Fallback';
      }
    } else {
      pulseSignal = SignalProcessing.detrendLinear(uG);
      algoName = 'Green-Fallback';
    }

    final spectrum = SignalProcessing.estimateHeartRateSpectrum(
      pulseSignal,
      sampleRateHz: resampleHz,
      minFreqHz: ModelConstants.rppgMinFreqHz,
      maxFreqHz: ModelConstants.rppgMaxFreqHz,
    );

    if (!motionPaused &&
        spectrum.sqi >= ModelConstants.rppgMinSqi &&
        spectrum.bpm >= 45.0 &&
        spectrum.bpm <= 180.0) {
      if (_smoothedBpm <= 0) {
        _smoothedBpm = spectrum.bpm;
      } else {
        final delta = (spectrum.bpm - _smoothedBpm).abs();
        // Suavizado EMA resistente a picos espurios
        final alpha = delta > 22.0 && spectrum.sqi < 0.55 ? 0.08 : 0.25;
        _smoothedBpm = _smoothedBpm * (1.0 - alpha) + spectrum.bpm * alpha;
      }
    }

    final wave = spectrum.filteredSignal;
    final tailLen = math.min(90, wave.length);
    final tailWave = wave.sublist(wave.length - tailLen);

    _lastReading = RppgReading(
      bpm: _smoothedBpm,
      sqi: spectrum.sqi,
      snrRatio: spectrum.snrRatio,
      windowCoverage: coverage,
      motionPaused: motionPaused,
      waveform: tailWave,
      greenChannelMean: g,
      algorithm: algoName,
    );
    return _lastReading;
  }

  List<double> _quickWaveformPreview() {
    final gVals = <double>[for (final s in _buffer) s.g];
    final norm = SignalProcessing.normalizeZeroMeanUnitStd(
      SignalProcessing.detrendLinear(gVals),
    );
    final tail = math.min(60, norm.length);
    return norm.sublist(norm.length - tail);
  }
}
