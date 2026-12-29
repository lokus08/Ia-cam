import 'package:material_ui/material_ui.dart';

import '../../data/models/face_frame_analysis.dart';
import '../../data/models/stress_metrics.dart';
import '../../services/audio_prosody_service.dart';
import '../../services/camera_stream_service.dart';
import '../../services/session_export_service.dart';
import '../../services/stress_analyzer_service.dart';
import '../widgets/camera_preview_card.dart';
import '../widgets/ethical_banner.dart';
import '../widgets/live_metric_charts.dart';

/// Panel Experimental de Indicadores de Estrés, Carga Cognitiva, rPPG POS y Voz/STT Español Offline.
class StressDashboardScreen extends StatefulWidget {
  const StressDashboardScreen({
    super.key,
    required this.cameraService,
    required this.stressAnalyzer,
    required this.audioProsody,
    required this.exportService,
    required this.latestFace,
    required this.latestMetrics,
    required this.showMesh,
    required this.enableSpanishStt,
    required this.onToggleCamera,
    required this.onSelectZoom,
    required this.onToggleAeAfLock,
  });

  final CameraStreamService cameraService;
  final StressAnalyzerService stressAnalyzer;
  final AudioProsodyService audioProsody;
  final SessionExportService exportService;
  final DetectedFaceFrame? latestFace;
  final StressMetricsSnapshot latestMetrics;
  final bool showMesh;
  final bool enableSpanishStt;
  final VoidCallback onToggleCamera;
  final ValueChanged<double> onSelectZoom;
  final VoidCallback onToggleAeAfLock;

  @override
  State<StressDashboardScreen> createState() => _StressDashboardScreenState();
}

class _StressDashboardScreenState extends State<StressDashboardScreen> {
  bool _exporting = false;

  Future<void> _toggleMicrophone() async {
    if (widget.audioProsody.isRunning) {
      await widget.audioProsody.stop();
    } else {
      await widget.audioProsody.start(enableSpanishStt: widget.enableSpanishStt);
    }
    if (mounted) setState(() {});
  }

  Future<void> _addEventMarkerDialog() async {
    final ctrl = TextEditingController(
      text: 'Pregunta ${widget.stressAnalyzer.markers.length + 1}',
    );
    final label = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: const Color(0xFF10151E),
        title: const Text('Marcar Pregunta / Evento'),
        content: TextField(
          controller: ctrl,
          autofocus: true,
          decoration: const InputDecoration(
            labelText: 'Etiqueta del marcador',
            border: OutlineInputBorder(),
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(),
            child: const Text('Cancelar'),
          ),
          FilledButton(
            onPressed: () => Navigator.of(ctx).pop(ctrl.text.trim()),
            child: const Text('Marcar'),
          ),
        ],
      ),
    );
    ctrl.dispose();
    if (label != null && mounted) {
      final marker = widget.stressAnalyzer.addEventMarker(label);
      widget.audioProsody.markQuestionAsked();
      setState(() {});
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            'Marcador "${marker.label}" guardado en t=${marker.elapsedSec.toStringAsFixed(1)}s',
          ),
          duration: const Duration(seconds: 2),
        ),
      );
    }
  }

  Future<void> _exportSession() async {
    if (_exporting) return;
    setState(() => _exporting = true);
    try {
      final files = await widget.exportService.exportToLocalStorage(
        history: widget.stressAnalyzer.history,
        markers: widget.stressAnalyzer.markers,
        baseline: widget.stressAnalyzer.baseline,
      );
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(
          content: Text(
            'Exportado offline (${files.sampleCount} muestras, ${files.markerCount} marcadores):\n'
            'JSON: ${files.jsonPath.split('/').last}\n'
            'CSV: ${files.csvPath.split('/').last}',
          ),
          duration: const Duration(seconds: 5),
        ),
      );
    } catch (e) {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        SnackBar(content: Text('Error al exportar: $e')),
      );
    } finally {
      if (mounted) setState(() => _exporting = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final m = widget.latestMetrics;
    final tensionColor = _colorForTension(m.tensionIndex);

    return ListView(
      padding: const EdgeInsets.fromLTRB(14, 10, 14, 24),
      children: [
        const EthicalBanner(compact: true),
        const SizedBox(height: 10),

        // Vista previa de cámara con sub-ROIs rPPG + AE/AF Lock + zoom óptico
        CameraPreviewCard(
          cameraService: widget.cameraService,
          face: widget.latestFace,
          showMesh: widget.showMesh,
          showRppgRois: true,
          onToggleCamera: widget.onToggleCamera,
          onSelectZoom: widget.onSelectZoom,
          onToggleAeAfLock: widget.onToggleAeAfLock,
          aspectRatio: 16 / 11,
        ),
        const SizedBox(height: 10),

        // Barra de acciones rápidas: Calibrar | Micrófono | Marcar Evento | Exportar
        Wrap(
          spacing: 8,
          runSpacing: 8,
          children: [
            FilledButton.tonalIcon(
              onPressed: m.isCalibrating
                  ? null
                  : () {
                      widget.stressAnalyzer.startBaselineCalibration();
                      setState(() {});
                    },
              icon: const Icon(Icons.tune_rounded, size: 17),
              label: Text(
                widget.stressAnalyzer.baseline == null
                    ? 'Calibrar Base (12s)'
                    : 'Recalibrar',
              ),
            ),
            FilledButton.tonalIcon(
              onPressed: _toggleMicrophone,
              style: FilledButton.styleFrom(
                backgroundColor: widget.audioProsody.isRunning
                    ? const Color(0xFF00E676).withValues(alpha: 0.22)
                    : null,
              ),
              icon: Icon(
                widget.audioProsody.isRunning
                    ? Icons.mic_rounded
                    : Icons.mic_off_rounded,
                size: 17,
              ),
              label: Text(
                widget.audioProsody.isRunning ? 'Mic + STT ON' : 'Activar Mic',
              ),
            ),
            OutlinedButton.icon(
              onPressed: _addEventMarkerDialog,
              icon: const Icon(Icons.flag_outlined, size: 17),
              label: Text('Marcar (${widget.stressAnalyzer.markers.length})'),
            ),
            OutlinedButton.icon(
              onPressed: _exporting ? null : _exportSession,
              icon: const Icon(Icons.save_alt_rounded, size: 17),
              label: Text(_exporting ? 'Guardando...' : 'JSON/CSV'),
            ),
          ],
        ),
        const SizedBox(height: 12),

        // Tarjeta principal del Índice de Tensión / Carga Cognitiva (0–100)
        Container(
          padding: const EdgeInsets.all(14),
          decoration: BoxDecoration(
            color: const Color(0xFF0C1017),
            borderRadius: BorderRadius.circular(14),
            border: Border.all(color: tensionColor.withValues(alpha: 0.55)),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  Expanded(
                    child: Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        const Text(
                          'ÍNDICE DE TENSIÓN / CARGA COGNITIVA',
                          style: TextStyle(
                            fontSize: 11,
                            letterSpacing: 0.7,
                            color: Colors.white60,
                            fontWeight: FontWeight.w600,
                          ),
                        ),
                        const SizedBox(height: 3),
                        Text(
                          m.levelLabel,
                          style: TextStyle(
                            fontSize: 15,
                            fontWeight: FontWeight.w700,
                            color: tensionColor,
                          ),
                        ),
                      ],
                    ),
                  ),
                  Text(
                    m.tensionIndex.toStringAsFixed(0),
                    style: TextStyle(
                      fontSize: 36,
                      fontWeight: FontWeight.w800,
                      color: tensionColor,
                    ),
                  ),
                  const Padding(
                    padding: EdgeInsets.only(top: 12, left: 2),
                    child: Text(
                      '/100',
                      style: TextStyle(fontSize: 12, color: Colors.white54),
                    ),
                  ),
                ],
              ),
              const SizedBox(height: 8),
              LinearProgressIndicator(
                value: m.isCalibrating
                    ? m.calibrationProgress
                    : (m.tensionIndex / 100.0).clamp(0.0, 1.0),
                minHeight: 7,
                borderRadius: BorderRadius.circular(5),
                backgroundColor: Colors.white12,
                color: m.isCalibrating ? const Color(0xFF00E5FF) : tensionColor,
              ),
            ],
          ),
        ),
        const SizedBox(height: 10),

        // Gráfico en vivo de historia de tensión + marcadores
        TensionHistoryChart(
          history: widget.stressAnalyzer.history,
          markers: widget.stressAnalyzer.markers,
        ),
        const SizedBox(height: 10),

        // Gráfico en vivo de onda rPPG POS + BPM + SQI
        RppgWaveformChart(reading: m.rppg),
        const SizedBox(height: 10),

        // Desglose de sub-indicadores faciales y oculares
        Container(
          padding: const EdgeInsets.all(12),
          decoration: BoxDecoration(
            color: const Color(0xFF0C1017),
            borderRadius: BorderRadius.circular(14),
            border: Border.all(color: const Color(0xFF1E2634)),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              const Text(
                'Desglose de Señales Biométricas (468 Mesh + Iris + Blendshapes)',
                style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700),
              ),
              const SizedBox(height: 10),
              _metricBar(
                'EAR / Parpadeo',
                'EAR ${m.ear.toStringAsFixed(2)} · ${m.blinksPerMinute.toStringAsFixed(0)}/min',
                (m.blinksPerMinute / 35.0).clamp(0.0, 1.0),
                const Color(0xFF00E5FF),
              ),
              _metricBar(
                'Micro-tensión labial',
                '${(m.lipTensionScore * 100).toStringAsFixed(0)}%',
                m.lipTensionScore,
                const Color(0xFFFFB74D),
              ),
              _metricBar(
                'Desvíos de mirada / iris',
                '${(m.gazeShiftScore * 100).toStringAsFixed(0)}%',
                m.gazeShiftScore,
                const Color(0xFFCE93D8),
              ),
              _metricBar(
                'Tensión entrecejo / cejas',
                '${(m.browTensionScore * 100).toStringAsFixed(0)}%',
                m.browTensionScore,
                const Color(0xFF4FC3F7),
              ),
              _metricBar(
                'Prosodia vocal + vacilaciones',
                m.vocal.pitchHz != null
                    ? 'F0 ${m.vocal.pitchHz!.toStringAsFixed(0)} Hz · ${m.vocal.dbfs.toStringAsFixed(0)} dBFS'
                    : '${m.vocal.dbfs.toStringAsFixed(0)} dBFS · Pausas ${(m.vocal.pauseRatio * 100).toStringAsFixed(0)}%',
                m.vocalStressComponent,
                const Color(0xFF81C784),
              ),
            ],
          ),
        ),
        const SizedBox(height: 10),

        // Tarjeta de Transcripción en Español 100% Offline (sherpa_onnx Moonshine ES)
        Container(
          padding: const EdgeInsets.all(12),
          decoration: BoxDecoration(
            color: const Color(0xFF0C1017),
            borderRadius: BorderRadius.circular(14),
            border: Border.all(color: const Color(0xFF1E2634)),
          ),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Row(
                children: [
                  const Icon(
                    Icons.subtitles_outlined,
                    size: 18,
                    color: Color(0xFF00E5FF),
                  ),
                  const SizedBox(width: 6),
                  const Expanded(
                    child: Text(
                      'STT Español Offline (Moonshine Base)',
                      style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w700),
                    ),
                  ),
                  Text(
                    '${m.vocal.wordsPerMinute.toStringAsFixed(0)} ppm · ${m.vocal.hesitationCount} vacil.',
                    style: const TextStyle(fontSize: 11.5, color: Colors.white70),
                  ),
                ],
              ),
              const SizedBox(height: 6),
              Text(
                m.vocal.recentTranscript.isNotEmpty
                    ? '“${m.vocal.recentTranscript}”'
                    : (widget.audioProsody.isRunning
                        ? (m.vocal.sttReady
                            ? 'Escuchando en español (100% offline)... habla durante 1–8 s.'
                            : 'Cargando modelo Moonshine Base ES en local...')
                        : 'Pulsa "Activar Mic" para medir F0, pausas, velocidad de habla y vacilaciones en español offline.'),
                style: const TextStyle(
                  fontSize: 12,
                  fontStyle: FontStyle.italic,
                  color: Colors.white70,
                ),
              ),
              if (m.vocal.responseLatencyMs > 0) ...[
                const SizedBox(height: 6),
                Text(
                  'Última latencia tras marcador de pregunta: ${(m.vocal.responseLatencyMs / 1000.0).toStringAsFixed(2)} s',
                  style: const TextStyle(fontSize: 11, color: Color(0xFFFFD54F)),
                ),
              ],
            ],
          ),
        ),
      ],
    );
  }

  Widget _metricBar(String label, String valueText, double value, Color color) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 8),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Text(label, style: const TextStyle(fontSize: 12, color: Colors.white70)),
              const Spacer(),
              Text(
                valueText,
                style: const TextStyle(
                  fontSize: 11.5,
                  fontWeight: FontWeight.w600,
                  color: Colors.white,
                ),
              ),
            ],
          ),
          const SizedBox(height: 4),
          LinearProgressIndicator(
            value: value.clamp(0.0, 1.0),
            minHeight: 5,
            borderRadius: BorderRadius.circular(4),
            backgroundColor: Colors.white10,
            color: color,
          ),
        ],
      ),
    );
  }

  Color _colorForTension(double idx) {
    if (idx < 35) return const Color(0xFF00E676);
    if (idx < 65) return const Color(0xFFFFB74D);
    return const Color(0xFFFF5252);
  }
}
