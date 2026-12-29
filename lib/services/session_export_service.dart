import 'dart:convert';
import 'dart:io';

import 'package:path/path.dart' as p;
import 'package:path_provider/path_provider.dart';

import '../data/models/stress_metrics.dart';
import 'stress_analyzer_service.dart';

/// Resultado de una exportación local 100% offline.
class ExportedSessionFiles {
  const ExportedSessionFiles({
    required this.jsonPath,
    required this.csvPath,
    required this.sampleCount,
    required this.markerCount,
  });

  final String jsonPath;
  final String csvPath;
  final int sampleCount;
  final int markerCount;
}

/// Exportador local 100% offline a JSON y CSV de sesiones de indicadores de estrés,
/// rPPG POS, métricas vocales/STT y marcadores de preguntas.
class SessionExportService {
  static const String ethicalDisclaimer =
      'AVISO ÉTICO Y CONSENTIMIENTO INFORMADO: Los datos contenidos en este reporte '
      'corresponden a indicadores experimentales y orientativos de tensión fisiológica '
      'y carga cognitiva (EAR, rPPG sin contacto, micro-gestos y prosodia vocal). '
      'NO constituyen un detector de mentiras ni un instrumento clínico o forense.';

  /// Genera el contenido JSON estructurado de la sesión (función pura testeable).
  static String buildJsonPayload({
    required List<StressMetricsSnapshot> history,
    required List<SessionEventMarker> markers,
    PersonalBaseline? baseline,
    String sessionTitle = 'Sesión IA-Cam Offline',
  }) {
    final doc = <String, dynamic>{
      'app': 'IA-Cam (100% Offline On-Device)',
      'session_title': sessionTitle,
      'exported_at': DateTime.now().toIso8601String(),
      'ethical_disclaimer': ethicalDisclaimer,
      'personal_baseline': baseline?.toJson(),
      'summary': <String, dynamic>{
        'sample_count': history.length,
        'marker_count': markers.length,
        'avg_tension_index': history.isEmpty
            ? 0.0
            : double.parse(
                (history.fold<double>(0.0, (a, s) => a + s.tensionIndex) /
                        history.length)
                    .toStringAsFixed(1),
              ),
        'max_tension_index': history.isEmpty
            ? 0.0
            : double.parse(
                history
                    .map((s) => s.tensionIndex)
                    .reduce((a, b) => a > b ? a : b)
                    .toStringAsFixed(1),
              ),
      },
      'event_markers': markers.map((m) => m.toJson()).toList(growable: false),
      'timeline': history.map((s) => s.toJson()).toList(growable: false),
    };
    return const JsonEncoder.withIndent('  ').convert(doc);
  }

  /// Genera el contenido CSV tabular de la sesión (función pura testeable).
  static String buildCsvPayload({
    required List<StressMetricsSnapshot> history,
    required List<SessionEventMarker> markers,
  }) {
    final sb = StringBuffer()
      ..writeln('# $ethicalDisclaimer')
      ..writeln(
        'timestamp,elapsed_sec,tension_index,level,ear,blinks_per_min,'
        'lip_tension,gaze_shift,brow_tension,rppg_bpm,rppg_sqi,'
        'vocal_dbfs,vocal_pitch_hz,words_per_min,hesitations,marker_label',
      );

    for (final s in history) {
      // Asociar marcador cercano (±0.6 s) si existe
      String markerLabel = '';
      for (final m in markers) {
        if ((m.elapsedSec - s.elapsedSec).abs() <= 0.6) {
          markerLabel = m.label.replaceAll(',', ';');
          break;
        }
      }
      sb.writeln(
        '${s.timestamp.toIso8601String()},'
        '${s.elapsedSec.toStringAsFixed(2)},'
        '${s.tensionIndex.toStringAsFixed(1)},'
        '"${s.levelLabel}",'
        '${s.ear.toStringAsFixed(3)},'
        '${s.blinksPerMinute.toStringAsFixed(1)},'
        '${s.lipTensionScore.toStringAsFixed(3)},'
        '${s.gazeShiftScore.toStringAsFixed(3)},'
        '${s.browTensionScore.toStringAsFixed(3)},'
        '${s.rppg.bpm.toStringAsFixed(1)},'
        '${s.rppg.sqi.toStringAsFixed(3)},'
        '${s.vocal.dbfs.toStringAsFixed(1)},'
        '${s.vocal.pitchHz?.toStringAsFixed(1) ?? ""},'
        '${s.vocal.wordsPerMinute.toStringAsFixed(1)},'
        '${s.vocal.hesitationCount},'
        '"$markerLabel"',
      );
    }

    return sb.toString();
  }

  /// Guarda ambos reportes (JSON + CSV) en el almacenamiento local del dispositivo.
  Future<ExportedSessionFiles> exportToLocalStorage({
    required List<StressMetricsSnapshot> history,
    required List<SessionEventMarker> markers,
    PersonalBaseline? baseline,
    Directory? outputDirectoryOverride,
  }) async {
    final baseDir = outputDirectoryOverride ??
        Directory(p.join((await getApplicationDocumentsDirectory()).path, 'ia_cam_exports'));
    if (!baseDir.existsSync()) {
      baseDir.createSync(recursive: true);
    }

    final stamp = DateTime.now()
        .toIso8601String()
        .replaceAll(':', '-')
        .split('.')
        .first;
    final jsonFile = File(p.join(baseDir.path, 'ia_cam_session_$stamp.json'));
    final csvFile = File(p.join(baseDir.path, 'ia_cam_session_$stamp.csv'));

    await jsonFile.writeAsString(
      buildJsonPayload(history: history, markers: markers, baseline: baseline),
    );
    await csvFile.writeAsString(
      buildCsvPayload(history: history, markers: markers),
    );

    return ExportedSessionFiles(
      jsonPath: jsonFile.path,
      csvPath: csvFile.path,
      sampleCount: history.length,
      markerCount: markers.length,
    );
  }
}
