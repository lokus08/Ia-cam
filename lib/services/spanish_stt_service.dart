import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:path/path.dart' as p;
import 'package:path_provider/path_provider.dart';
import 'package:sherpa_onnx/sherpa_onnx.dart' as sherpa;

import '../core/constants/model_constants.dart';

/// Resultado lingüístico local (100% offline) extraído de una transcripción en español.
class SpanishSpeechAnalysis {
  const SpanishSpeechAnalysis({
    required this.transcript,
    required this.wordCount,
    required this.wordsPerMinute,
    required this.hesitationCount,
    required this.detectedFillers,
  });

  final String transcript;
  final int wordCount;
  final double wordsPerMinute;
  final int hesitationCount;
  final List<String> detectedFillers;

  static const SpanishSpeechAnalysis empty = SpanishSpeechAnalysis(
    transcript: '',
    wordCount: 0,
    wordsPerMinute: 0,
    hesitationCount: 0,
    detectedFillers: <String>[],
  );
}

/// Analizador puro en Dart de cadencia verbal y vacilaciones/muletillas en español.
/// (100% determinista, sin red y totalmente cubierto por pruebas unitarias).
abstract final class SpanishSpeechTextAnalyzer {
  static final Set<String> _singleWordFillers = <String>{
    'eh',
    'ehh',
    'em',
    'emm',
    'mmm',
    'este',
    'bueno',
    'digamos',
    'tipo',
    'digo',
    'pues',
    'mmmh',
  };

  static final List<String> _phraseFillers = <String>[
    'o sea',
    'es que',
    'no se',
    'no sé',
    'como que',
    'a ver',
  ];

  static SpanishSpeechAnalysis analyze({
    required String text,
    required double durationSec,
  }) {
    final clean = text.trim();
    if (clean.isEmpty) return SpanishSpeechAnalysis.empty;

    final normalized = clean
        .toLowerCase()
        .replaceAll(RegExp(r'[^\p{L}\p{N}\s]', unicode: true), ' ')
        .replaceAll(RegExp(r'\s+'), ' ')
        .trim();

    if (normalized.isEmpty) return SpanishSpeechAnalysis.empty;
    final words = normalized.split(' ');
    final fillers = <String>[];

    // 1. Muletillas de una palabra
    for (final w in words) {
      if (_singleWordFillers.contains(w)) {
        fillers.add(w);
      }
    }

    // 2. Frases de vacilación comunes en español (incluyendo variantes rioplatenses/latam)
    for (final phrase in _phraseFillers) {
      final matches = RegExp('\\b${RegExp.escape(phrase)}\\b').allMatches(normalized);
      for (final _ in matches) {
        fillers.add(phrase);
      }
    }

    // 3. Repeticiones inmediatas (ej. "yo yo", "no no", "pero pero")
    for (var i = 1; i < words.length; i++) {
      if (words[i] == words[i - 1] && words[i].length >= 2) {
        fillers.add('rep:${words[i]}');
      }
    }

    final safeDurationMin = (durationSec / 60.0).clamp(0.02, 60.0);
    final wpm = (words.length / safeDurationMin).clamp(0.0, 320.0);

    return SpanishSpeechAnalysis(
      transcript: clean,
      wordCount: words.length,
      wordsPerMinute: wpm,
      hesitationCount: fillers.length,
      detectedFillers: fillers,
    );
  }
}

/// Servicio STT en español 100% offline usando `sherpa_onnx` + Moonshine Base ES cuantizado.
/// Copia los pesos `.ort` y `tokens.txt` desde los assets del APK al directorio local una sola vez
/// y ejecuta inferencia fuera del UI thread.
class SpanishSttService {
  sherpa.OfflineRecognizer? _recognizer;
  bool _ready = false;
  bool _initializing = false;
  String? _lastError;

  bool get isReady => _ready && _recognizer != null;
  String? get lastError => _lastError;

  static const List<String> _requiredAssets = <String>[
    'encoder_model.ort',
    'decoder_model_merged.ort',
    'tokens.txt',
  ];

  Future<void> initialize() async {
    if (_ready || _initializing) return;
    _initializing = true;
    _lastError = null;

    try {
      sherpa.initBindings();

      final supportDir = await getApplicationSupportDirectory();
      final modelDir = Directory(p.join(supportDir.path, 'stt_moonshine_es'));
      if (!modelDir.existsSync()) {
        modelDir.createSync(recursive: true);
      }

      // Materializar activos empaquetados al filesystem para FFI C++ (100% offline)
      for (final fileName in _requiredAssets) {
        final outFile = File(p.join(modelDir.path, fileName));
        if (!outFile.existsSync() || outFile.lengthSync() == 0) {
          final byteData =
              await rootBundle.load('${ModelConstants.spanishSttDir}/$fileName');
          await outFile.writeAsBytes(
            byteData.buffer.asUint8List(
              byteData.offsetInBytes,
              byteData.lengthInBytes,
            ),
            flush: true,
          );
        }
      }

      final config = sherpa.OfflineRecognizerConfig(
        model: sherpa.OfflineModelConfig(
          moonshine: sherpa.OfflineMoonshineModelConfig(
            encoder: p.join(modelDir.path, 'encoder_model.ort'),
            mergedDecoder: p.join(modelDir.path, 'decoder_model_merged.ort'),
          ),
          tokens: p.join(modelDir.path, 'tokens.txt'),
          numThreads: 4, // 4 hilos sobre núcleos Oryon del Galaxy S25 Ultra
          debug: false,
          provider: 'cpu',
        ),
      );

      _recognizer = await sherpa.OfflineRecognizer.createAsync(config);
      _ready = true;
      debugPrint('[SpanishSttService] Moonshine Base ES (100% offline) listo.');
    } catch (e) {
      _lastError =
          'STT español offline no disponible (ejecuta scripts/download_models.py): $e';
      debugPrint('[SpanishSttService] $_lastError');
      _ready = false;
    } finally {
      _initializing = false;
    }
  }

  /// Transcribe un segmento PCM float32 [-1, 1] a 16 kHz mono y devuelve análisis lingüístico.
  Future<SpanishSpeechAnalysis> transcribeSegment({
    required Float32List samples,
    int sampleRate = ModelConstants.audioSampleRate,
  }) async {
    final rec = _recognizer;
    if (!isReady || rec == null || samples.length < sampleRate ~/ 2) {
      return SpanishSpeechAnalysis.empty;
    }

    final durationSec = samples.length / sampleRate;
    final stream = rec.createStream();
    try {
      stream.acceptWaveform(samples: samples, sampleRate: sampleRate);
      rec.decode(stream);
      final result = rec.getResult(stream);
      return SpanishSpeechTextAnalyzer.analyze(
        text: result.text,
        durationSec: durationSec,
      );
    } finally {
      stream.free();
    }
  }

  void dispose() {
    _ready = false;
    _recognizer?.free();
    _recognizer = null;
  }
}
