import 'dart:async';
import 'dart:collection';

import 'package:flutter/foundation.dart';
import 'package:record/record.dart';

import '../core/constants/model_constants.dart';
import '../core/math/signal_processing.dart';
import '../data/models/stress_metrics.dart';
import 'spanish_stt_service.dart';

/// Captura audio PCM 16 kHz mono del micrófono (3 mics direccionales en Galaxy S25 Ultra)
/// y calcula 100% offline:
/// - Amplitud RMS (dBFS), VAD y relación de pausas
/// - Frecuencia fundamental vocal F0 (algoritmo YIN) y su variabilidad
/// - Latencia de respuesta tras un marcador de pregunta
/// - Transcripción local en español + WPM + vacilaciones mediante [SpanishSttService]
class AudioProsodyService {
  AudioProsodyService({
    required SpanishSttService sttService,
    AudioRecorder? recorder,
  })  : _stt = sttService,
        _recorder = recorder ?? AudioRecorder();

  final SpanishSttService _stt;
  final AudioRecorder _recorder;

  StreamSubscription<Uint8List>? _audioSub;
  bool _running = false;
  bool _sttBusy = false;

  // Buffers DSP en tiempo real
  final List<double> _pitchWindow = <double>[];
  final Queue<bool> _vadHistory = Queue<bool>();
  final Queue<double> _recentPitches = Queue<double>();

  // Buffer de locución para segmentación automática hacia STT español offline
  final List<double> _utteranceBuffer = <double>[];
  int _silenceFramesAfterSpeech = 0;
  DateTime? _questionAskedAt;
  double _lastResponseLatencyMs = 0.0;

  double _latestDbfs = -96.0;
  bool _isSpeaking = false;
  double? _latestPitchHz;
  double _pitchVariability = 0.0;
  double _pauseRatio = 0.0;
  double _wordsPerMinute = 0.0;
  int _hesitationCount = 0;
  String _recentTranscript = '';

  final StreamController<VocalSpeechMetrics> _metricsController =
      StreamController<VocalSpeechMetrics>.broadcast();

  bool get isRunning => _running;
  Stream<VocalSpeechMetrics> get metricsStream => _metricsController.stream;

  VocalSpeechMetrics get latestMetrics => VocalSpeechMetrics(
        dbfs: _latestDbfs,
        isSpeaking: _isSpeaking,
        pitchHz: _latestPitchHz,
        pitchVariability: _pitchVariability,
        pauseRatio: _pauseRatio,
        responseLatencyMs: _lastResponseLatencyMs,
        wordsPerMinute: _wordsPerMinute,
        hesitationCount: _hesitationCount,
        recentTranscript: _recentTranscript,
        sttReady: _stt.isReady,
      );

  /// Registra el instante en que se formula una pregunta para medir latencia de respuesta.
  void markQuestionAsked() {
    _questionAskedAt = DateTime.now();
  }

  void resetMetrics() {
    _pitchWindow.clear();
    _vadHistory.clear();
    _recentPitches.clear();
    _utteranceBuffer.clear();
    _silenceFramesAfterSpeech = 0;
    _questionAskedAt = null;
    _lastResponseLatencyMs = 0.0;
    _latestDbfs = -96.0;
    _isSpeaking = false;
    _latestPitchHz = null;
    _pitchVariability = 0.0;
    _pauseRatio = 0.0;
    _wordsPerMinute = 0.0;
    _hesitationCount = 0;
    _recentTranscript = '';
  }

  Future<void> start({bool enableSpanishStt = true}) async {
    if (_running) return;
    final hasPerm = await _recorder.hasPermission(request: true);
    if (!hasPerm) {
      debugPrint('[AudioProsodyService] Permiso de micrófono no concedido.');
      return;
    }

    if (enableSpanishStt && !_stt.isReady) {
      // Carga asíncrona en Isolate sin bloquear inicio de captura PCM
      unawaited(_stt.initialize());
    }

    try {
      final stream = await _recorder.startStream(
        const RecordConfig(
          encoder: AudioEncoder.pcm16bits,
          sampleRate: ModelConstants.audioSampleRate,
          numChannels: 1,
        ),
      );
      _running = true;
      _audioSub = stream.listen(
        _onPcmChunk,
        onError: (Object err) {
          debugPrint('[AudioProsodyService] Error en stream PCM: $err');
        },
      );
    } catch (e) {
      debugPrint('[AudioProsodyService] No se pudo iniciar stream PCM: $e');
      _running = false;
    }
  }

  Future<void> stop() async {
    if (!_running) return;
    _running = false;
    await _audioSub?.cancel();
    _audioSub = null;
    try {
      await _recorder.stop();
    } catch (_) {}
  }

  void _onPcmChunk(Uint8List rawBytes) {
    if (rawBytes.length < 2) return;
    final sampleCount = rawBytes.length ~/ 2;
    final bd = ByteData.sublistView(rawBytes);
    final chunk = List<double>.filled(sampleCount, 0.0);
    for (var i = 0; i < sampleCount; i++) {
      chunk[i] = bd.getInt16(i * 2, Endian.little) / 32768.0;
    }

    _latestDbfs = SignalProcessing.computeRmsDbfs(chunk);
    final speakingNow = _latestDbfs >= ModelConstants.vadSilenceDbfs;

    if (speakingNow && !_isSpeaking && _questionAskedAt != null) {
      _lastResponseLatencyMs =
          DateTime.now().difference(_questionAskedAt!).inMilliseconds.toDouble();
      _questionAskedAt = null;
    }
    _isSpeaking = speakingNow;

    // Relación de pausas sobre los últimos ~8 segundos de ventanas VAD
    _vadHistory.addLast(speakingNow);
    while (_vadHistory.length > 80) {
      _vadHistory.removeFirst();
    }
    final silentCount = _vadHistory.where((v) => !v).length;
    _pauseRatio = _vadHistory.isEmpty ? 0.0 : silentCount / _vadHistory.length;

    // Ventana para estimación de F0 (YIN requiere >= ~512 muestras a 16 kHz)
    _pitchWindow.addAll(chunk);
    if (_pitchWindow.length >= 1024) {
      final slice = _pitchWindow.sublist(_pitchWindow.length - 1024);
      final f0 = SignalProcessing.estimatePitchYinHz(
        slice,
        sampleRate: ModelConstants.audioSampleRate,
        minFreqHz: ModelConstants.minPitchHz,
        maxFreqHz: ModelConstants.maxPitchHz,
      );
      if (f0 != null) {
        _latestPitchHz = f0;
        _recentPitches.addLast(f0);
        while (_recentPitches.length > 24) {
          _recentPitches.removeFirst();
        }
        _pitchVariability =
            SignalProcessing.standardDeviation(_recentPitches.toList());
      }
      _pitchWindow.clear();
    }

    // Segmentación automática de locución para STT Español offline
    if (speakingNow) {
      _utteranceBuffer.addAll(chunk);
      _silenceFramesAfterSpeech = 0;
      // Limitar segmento máximo a 8 segundos para baja latencia
      if (_utteranceBuffer.length >= ModelConstants.audioSampleRate * 8) {
        _dispatchUtteranceToStt();
      }
    } else if (_utteranceBuffer.isNotEmpty) {
      _utteranceBuffer.addAll(chunk);
      _silenceFramesAfterSpeech++;
      // ~0.75s de silencio tras hablar -> transcribir segmento offline
      if (_silenceFramesAfterSpeech >= 8) {
        _dispatchUtteranceToStt();
      }
    }

    if (!_metricsController.isClosed) {
      _metricsController.add(latestMetrics);
    }
  }

  void _dispatchUtteranceToStt() {
    if (_sttBusy || !_stt.isReady) {
      _utteranceBuffer.clear();
      _silenceFramesAfterSpeech = 0;
      return;
    }
    // Exigir al menos 1.0 segundo de audio para transcripción significativa
    if (_utteranceBuffer.length < ModelConstants.audioSampleRate) {
      _utteranceBuffer.clear();
      _silenceFramesAfterSpeech = 0;
      return;
    }

    final samples = Float32List.fromList(_utteranceBuffer);
    _utteranceBuffer.clear();
    _silenceFramesAfterSpeech = 0;
    _sttBusy = true;

    unawaited(
      _stt.transcribeSegment(samples: samples).then((analysis) {
        if (analysis.transcript.isNotEmpty) {
          _recentTranscript = analysis.transcript;
          _wordsPerMinute = analysis.wordsPerMinute;
          _hesitationCount += analysis.hesitationCount;
          if (!_metricsController.isClosed) {
            _metricsController.add(latestMetrics);
          }
        }
      }).catchError((Object err) {
        debugPrint('[AudioProsodyService] Error STT offline: $err');
      }).whenComplete(() {
        _sttBusy = false;
      }),
    );
  }

  Future<void> dispose() async {
    await stop();
    await _recorder.dispose();
    await _metricsController.close();
  }
}
