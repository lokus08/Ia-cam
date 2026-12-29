import 'rppg_reading.dart';

/// Marcador de pregunta o evento colocado manualmente durante una sesión offline.
class SessionEventMarker {
  const SessionEventMarker({
    required this.timestamp,
    required this.elapsedSec,
    required this.label,
    required this.tensionIndexAtEvent,
    required this.bpmAtEvent,
    this.transcriptSnippet = '',
  });

  final DateTime timestamp;
  final double elapsedSec;
  final String label;
  final double tensionIndexAtEvent;
  final double bpmAtEvent;
  final String transcriptSnippet;

  Map<String, dynamic> toJson() => {
        'timestamp': timestamp.toIso8601String(),
        'elapsed_sec': double.parse(elapsedSec.toStringAsFixed(2)),
        'label': label,
        'tension_index': double.parse(tensionIndexAtEvent.toStringAsFixed(1)),
        'bpm': double.parse(bpmAtEvent.toStringAsFixed(1)),
        'transcript_snippet': transcriptSnippet,
      };
}

/// Métricas vocales + STT español 100% offline.
class VocalSpeechMetrics {
  const VocalSpeechMetrics({
    required this.dbfs,
    required this.isSpeaking,
    required this.pitchHz,
    required this.pitchVariability,
    required this.pauseRatio,
    required this.responseLatencyMs,
    required this.wordsPerMinute,
    required this.hesitationCount,
    required this.recentTranscript,
    required this.sttReady,
  });

  final double dbfs;
  final bool isSpeaking;
  final double? pitchHz;
  final double pitchVariability;
  final double pauseRatio;
  final double responseLatencyMs;
  final double wordsPerMinute;
  final int hesitationCount;
  final String recentTranscript;
  final bool sttReady;

  static const VocalSpeechMetrics empty = VocalSpeechMetrics(
    dbfs: -96.0,
    isSpeaking: false,
    pitchHz: null,
    pitchVariability: 0,
    pauseRatio: 0,
    responseLatencyMs: 0,
    wordsPerMinute: 0,
    hesitationCount: 0,
    recentTranscript: '',
    sttReady: false,
  );

  Map<String, dynamic> toJson() => {
        'dbfs': double.parse(dbfs.toStringAsFixed(1)),
        'is_speaking': isSpeaking,
        'pitch_hz': pitchHz == null ? null : double.parse(pitchHz!.toStringAsFixed(1)),
        'pitch_variability': double.parse(pitchVariability.toStringAsFixed(2)),
        'pause_ratio': double.parse(pauseRatio.toStringAsFixed(3)),
        'response_latency_ms': double.parse(responseLatencyMs.toStringAsFixed(0)),
        'words_per_minute': double.parse(wordsPerMinute.toStringAsFixed(1)),
        'hesitation_count': hesitationCount,
        'recent_transcript': recentTranscript,
      };
}

/// Instantánea completa de indicadores experimentales de estrés y carga cognitiva (0-100).
/// NOTA ÉTICA: Indicador orientativo de tensión fisiológica/cognitiva, jamás veredicto de mentira.
class StressMetricsSnapshot {
  const StressMetricsSnapshot({
    required this.timestamp,
    required this.elapsedSec,
    required this.tensionIndex,
    required this.isCalibrating,
    required this.calibrationProgress,
    required this.ear,
    required this.blinksPerMinute,
    required this.lipTensionScore,
    required this.gazeShiftScore,
    required this.browTensionScore,
    required this.rppgStressComponent,
    required this.vocalStressComponent,
    required this.rppg,
    required this.vocal,
    required this.levelLabel,
  });

  final DateTime timestamp;
  final double elapsedSec;

  /// Índice compuesto orientativo en rango [0.0, 100.0].
  final double tensionIndex;

  final bool isCalibrating;
  final double calibrationProgress;

  /// Eye Aspect Ratio promedio de ambos ojos.
  final double ear;

  /// Frecuencia de parpadeo estimada (parpadeos / minuto).
  final double blinksPerMinute;

  /// Sub-indicadores normalizados [0.0, 1.0].
  final double lipTensionScore;
  final double gazeShiftScore;
  final double browTensionScore;
  final double rppgStressComponent;
  final double vocalStressComponent;

  final RppgReading rppg;
  final VocalSpeechMetrics vocal;
  final String levelLabel;

  static StressMetricsSnapshot initial() => StressMetricsSnapshot(
        timestamp: DateTime.now(),
        elapsedSec: 0,
        tensionIndex: 0,
        isCalibrating: false,
        calibrationProgress: 0,
        ear: 0.30,
        blinksPerMinute: 0,
        lipTensionScore: 0,
        gazeShiftScore: 0,
        browTensionScore: 0,
        rppgStressComponent: 0,
        vocalStressComponent: 0,
        rppg: RppgReading.empty,
        vocal: VocalSpeechMetrics.empty,
        levelLabel: 'Sin calibrar',
      );

  Map<String, dynamic> toJson() => {
        'timestamp': timestamp.toIso8601String(),
        'elapsed_sec': double.parse(elapsedSec.toStringAsFixed(2)),
        'tension_index_0_100': double.parse(tensionIndex.toStringAsFixed(1)),
        'level_label': levelLabel,
        'ear': double.parse(ear.toStringAsFixed(3)),
        'blinks_per_min': double.parse(blinksPerMinute.toStringAsFixed(1)),
        'lip_tension_0_1': double.parse(lipTensionScore.toStringAsFixed(3)),
        'gaze_shift_0_1': double.parse(gazeShiftScore.toStringAsFixed(3)),
        'brow_tension_0_1': double.parse(browTensionScore.toStringAsFixed(3)),
        'rppg_bpm': double.parse(rppg.bpm.toStringAsFixed(1)),
        'rppg_sqi': double.parse(rppg.sqi.toStringAsFixed(3)),
        'vocal': vocal.toJson(),
      };
}
