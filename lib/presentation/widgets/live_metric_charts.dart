import 'dart:math' as math;

import 'package:fl_chart/fl_chart.dart';
import 'package:material_ui/material_ui.dart';

import '../../data/models/rppg_reading.dart';
import '../../data/models/stress_metrics.dart';

/// Gráfica en vivo del Índice de Tensión / Carga Cognitiva (0–100) con líneas de marcadores.
class TensionHistoryChart extends StatelessWidget {
  const TensionHistoryChart({
    super.key,
    required this.history,
    required this.markers,
  });

  final List<StressMetricsSnapshot> history;
  final List<SessionEventMarker> markers;

  @override
  Widget build(BuildContext context) {
    final visible = history.length > 90
        ? history.sublist(history.length - 90)
        : history;

    final spots = <FlSpot>[
      for (final s in visible) FlSpot(s.elapsedSec, s.tensionIndex),
    ];

    final minX = spots.isEmpty ? 0.0 : spots.first.x;
    final maxX = spots.isEmpty ? 30.0 : math.max(minX + 10.0, spots.last.x);

    final markerLines = <VerticalLine>[
      for (final m in markers)
        if (m.elapsedSec >= minX && m.elapsedSec <= maxX)
          VerticalLine(
            x: m.elapsedSec,
            color: const Color(0xFFFFD54F).withValues(alpha: 0.8),
            strokeWidth: 1.4,
            dashArray: <int>[4, 3],
            label: VerticalLineLabel(
              show: true,
              alignment: Alignment.topRight,
              style: const TextStyle(
                color: Color(0xFFFFD54F),
                fontSize: 9.5,
                fontWeight: FontWeight.w600,
              ),
              labelResolver: (_) => m.label.length > 12
                  ? '${m.label.substring(0, 12)}…'
                  : m.label,
            ),
          ),
    ];

    return RepaintBoundary(
      child: Container(
        height: 145,
        padding: const EdgeInsets.fromLTRB(10, 14, 14, 8),
        decoration: BoxDecoration(
          color: const Color(0xFF0C1017),
          borderRadius: BorderRadius.circular(14),
          border: Border.all(color: const Color(0xFF1E2634)),
        ),
        child: spots.length < 2
            ? const Center(
                child: Text(
                  'Recopilando serie temporal del Índice de Tensión (0–100)...',
                  style: TextStyle(fontSize: 12, color: Colors.white54),
                ),
              )
            : LineChart(
                LineChartData(
                  minY: 0,
                  maxY: 100,
                  minX: minX,
                  maxX: maxX,
                  clipData: const FlClipData.all(),
                  gridData: FlGridData(
                    show: true,
                    drawVerticalLine: false,
                    horizontalInterval: 25,
                    getDrawingHorizontalLine: (_) => FlLine(
                      color: Colors.white.withValues(alpha: 0.08),
                      strokeWidth: 1,
                    ),
                  ),
                  borderData: FlBorderData(show: false),
                  titlesData: FlTitlesData(
                    topTitles: const AxisTitles(
                      sideTitles: SideTitles(showTitles: false),
                    ),
                    rightTitles: const AxisTitles(
                      sideTitles: SideTitles(showTitles: false),
                    ),
                    bottomTitles: const AxisTitles(
                      sideTitles: SideTitles(showTitles: false),
                    ),
                    leftTitles: AxisTitles(
                      sideTitles: SideTitles(
                        showTitles: true,
                        reservedSize: 28,
                        interval: 25,
                        getTitlesWidget: (v, _) => Text(
                          v.toInt().toString(),
                          style: const TextStyle(
                            fontSize: 10,
                            color: Colors.white54,
                          ),
                        ),
                      ),
                    ),
                  ),
                  extraLinesData: ExtraLinesData(verticalLines: markerLines),
                  lineBarsData: <LineChartBarData>[
                    LineChartBarData(
                      spots: spots,
                      isCurved: true,
                      curveSmoothness: 0.28,
                      color: const Color(0xFF00E5FF),
                      barWidth: 2.3,
                      dotData: const FlDotData(show: false),
                      belowBarData: BarAreaData(
                        show: true,
                        gradient: LinearGradient(
                          begin: Alignment.topCenter,
                          end: Alignment.bottomCenter,
                          colors: <Color>[
                            const Color(0xFF00E5FF).withValues(alpha: 0.28),
                            const Color(0xFF00E5FF).withValues(alpha: 0.0),
                          ],
                        ),
                      ),
                    ),
                  ],
                ),
                duration: Duration.zero,
              ),
      ),
    );
  }
}

/// Gráfica en vivo de la onda rPPG filtrada (POS RGB) + BPM + SQI.
class RppgWaveformChart extends StatelessWidget {
  const RppgWaveformChart({super.key, required this.reading});

  final RppgReading reading;

  @override
  Widget build(BuildContext context) {
    final wave = reading.waveform;
    final spots = <FlSpot>[
      for (var i = 0; i < wave.length; i++) FlSpot(i.toDouble(), wave[i]),
    ];

    final sqiPct = (reading.sqi * 100).round();
    final bpmText = reading.bpm > 0
        ? '${reading.bpm.toStringAsFixed(0)} BPM'
        : 'Estabilizando (${(reading.windowCoverage * 100).round()}%)';

    return RepaintBoundary(
      child: Container(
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
                  Icons.favorite_rounded,
                  size: 18,
                  color: Color(0xFF00E676),
                ),
                const SizedBox(width: 6),
                Text(
                  'rPPG (${reading.algorithm})',
                  style: const TextStyle(
                    fontWeight: FontWeight.w600,
                    fontSize: 13,
                  ),
                ),
                const Spacer(),
                if (reading.motionPaused)
                  Container(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 7,
                      vertical: 2,
                    ),
                    decoration: BoxDecoration(
                      color: const Color(0xFFFFAB40).withValues(alpha: 0.2),
                      borderRadius: BorderRadius.circular(6),
                    ),
                    child: const Text(
                      'Pausa mov.',
                      style: TextStyle(
                        fontSize: 10.5,
                        color: Color(0xFFFFAB40),
                        fontWeight: FontWeight.w600,
                      ),
                    ),
                  )
                else
                  Text(
                    'SQI $sqiPct%',
                    style: TextStyle(
                      fontSize: 11.5,
                      color: reading.isReliable
                          ? const Color(0xFF69F0AE)
                          : Colors.white54,
                      fontWeight: FontWeight.w600,
                    ),
                  ),
                const SizedBox(width: 10),
                Text(
                  bpmText,
                  style: const TextStyle(
                    fontSize: 14,
                    fontWeight: FontWeight.w700,
                    color: Color(0xFF00E676),
                  ),
                ),
              ],
            ),
            const SizedBox(height: 8),
            SizedBox(
              height: 76,
              child: spots.length < 4
                  ? const Center(
                      child: Text(
                        'Mantén el rostro quieto 5–10 s (ideal con AE/AF Lock activo)...',
                        style: TextStyle(fontSize: 11.5, color: Colors.white54),
                      ),
                    )
                  : LineChart(
                      LineChartData(
                        minY: -3.2,
                        maxY: 3.2,
                        clipData: const FlClipData.all(),
                        gridData: const FlGridData(show: false),
                        borderData: FlBorderData(show: false),
                        titlesData: const FlTitlesData(show: false),
                        lineBarsData: <LineChartBarData>[
                          LineChartBarData(
                            spots: spots,
                            isCurved: true,
                            color: const Color(0xFF00E676),
                            barWidth: 2.0,
                            dotData: const FlDotData(show: false),
                          ),
                        ],
                      ),
                      duration: Duration.zero,
                    ),
            ),
          ],
        ),
      ),
    );
  }
}
