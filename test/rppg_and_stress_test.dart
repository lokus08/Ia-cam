import 'dart:convert';
import 'dart:math' as math;
import 'dart:ui';

import 'package:flutter_test/flutter_test.dart';
import 'package:ia_cam/core/math/signal_processing.dart';
import 'package:ia_cam/data/models/face_frame_analysis.dart';
import 'package:ia_cam/data/models/stress_metrics.dart';
import 'package:ia_cam/presentation/widgets/face_overlay_painter.dart';
import 'package:ia_cam/services/rppg_estimator.dart';
import 'package:ia_cam/services/session_export_service.dart';
import 'package:ia_cam/services/spanish_stt_service.dart';
import 'package:ia_cam/services/stress_analyzer_service.dart';

List<Offset> _syntheticEyeContour({required double opennessPx}) {
  // 16 puntos siguiendo orden MediaPipe: 0=ext, 8=int, 3..5=sup, 11..13=inf
  return <Offset>[
    const Offset(0, 0),
    Offset(5, -opennessPx * 0.5),
    Offset(10, -opennessPx * 0.8),
    Offset(15, -opennessPx),
    Offset(20, -opennessPx),
    Offset(25, -opennessPx),
    Offset(30, -opennessPx * 0.8),
    Offset(35, -opennessPx * 0.5),
    const Offset(40, 0),
    Offset(35, opennessPx * 0.5),
    Offset(30, opennessPx * 0.8),
    Offset(25, opennessPx),
    Offset(20, opennessPx),
    Offset(15, opennessPx),
    Offset(10, opennessPx * 0.8),
    Offset(5, opennessPx * 0.5),
  ];
}

void main() {
  group('RppgEstimator (POS RGB sobre ventana de 10 s)', () {
    test('estima 72 BPM (±3 BPM) sobre señal sintética RGB pulsátil con deriva de luz', () {
      final estimator = RppgEstimator();
      const targetBpm = 72.0;
      const targetHz = targetBpm / 60.0; // 1.2 Hz
      const fps = 30.0;
      var reading = estimator.latestReading;

      for (var i = 0; i < 300; i++) {
        final t = i / fps;
        // Deriva ambiental común + micro-pulsación fisiológica de hemoglobina (más fuerte en G)
        final drift = 5.0 * math.sin(2.0 * math.pi * 0.12 * t);
        final pulse = math.sin(2.0 * math.pi * targetHz * t);
        final r = 170.0 + drift + 0.35 * pulse;
        final g = 132.0 + drift + 1.40 * pulse;
        final b = 108.0 + drift + 0.45 * pulse;

        reading = estimator.addSample(
          timestampSec: t,
          r: r,
          g: g,
          b: b,
        );
      }

      expect(reading.windowCoverage, greaterThan(0.95));
      expect(reading.isReliable, isTrue);
      expect(reading.bpm, closeTo(targetBpm, 3.0));
      expect(reading.sqi, greaterThan(0.45));
      expect(reading.waveform.isNotEmpty, isTrue);
    });
  });

  group('SignalProcessing DSP Vocal (YIN F0) + SpanishSpeechTextAnalyzer', () {
    test('estimatePitchYinHz recupera tono fundamental vocal sintético de 160 Hz', () {
      const sampleRate = 16000;
      const freq = 160.0;
      final samples = List<double>.generate(
        1024,
        (i) => 0.4 * math.sin(2.0 * math.pi * freq * i / sampleRate),
      );
      final estimated = SignalProcessing.estimatePitchYinHz(
        samples,
        sampleRate: sampleRate,
      );
      expect(estimated, isNotNull);
      expect(estimated!, closeTo(freq, 2.5));
    });

    test('SpanishSpeechTextAnalyzer calcula WPM y detecta muletillas/repeticiones', () {
      final analysis = SpanishSpeechTextAnalyzer.analyze(
        text: 'Eh, bueno, o sea, yo yo estuve ahí ayer, este, digamos a las cinco.',
        durationSec: 6.0,
      );
      expect(analysis.wordCount, 14);
      expect(analysis.wordsPerMinute, closeTo(140.0, 2.0));
      // Detecta: eh, bueno, o sea, rep:yo, este, digamos
      expect(analysis.hesitationCount, greaterThanOrEqualTo(5));
    });
  });

  group('StressAnalyzerService + SessionExportService', () {
    test('calcula EAR, cuenta parpadeos, calibra línea base y exporta JSON/CSV con aviso ético', () {
      final analyzer = StressAnalyzerService(calibrationDurationSec: 2.0);
      final start = DateTime(2026, 12, 29, 10, 0, 0);

      DetectedFaceFrame makeFace({
        required double eyeOpenPx,
        required double blinkBs,
        required double lipPress,
        required double lookOut,
        required double yaw,
      }) {
        return DetectedFaceFrame(
          imageSize: const Size(720, 1280),
          boundingBox: const Rect.fromLTWH(200, 300, 240, 280),
          confidence: 0.99,
          meshPoints: const <Offset>[],
          leftEyeContour: _syntheticEyeContour(opennessPx: eyeOpenPx),
          rightEyeContour: _syntheticEyeContour(opennessPx: eyeOpenPx),
          upperLipContour: const <Offset>[],
          lowerLipContour: const <Offset>[],
          faceOvalContour: const <Offset>[],
          fiveLandmarks: const <Offset>[],
          leftIrisCenter: const Offset(270, 390),
          rightIrisCenter: const Offset(370, 390),
          yawDeg: yaw,
          pitchDeg: 0,
          rollDeg: 0,
          blendshapes: <String, double>{
            'eyeBlinkLeft': blinkBs,
            'eyeBlinkRight': blinkBs,
            'mouthPressLeft': lipPress,
            'mouthPressRight': lipPress,
            'eyeLookOutLeft': lookOut,
            'eyeLookOutRight': lookOut,
            'browDownLeft': lipPress * 0.6,
            'browDownRight': lipPress * 0.6,
          },
          isFrontCamera: true,
        );
      }

      // Fase de calibración basal (2.5 s)
      analyzer.startBaselineCalibration();
      for (var i = 0; i < 30; i++) {
        analyzer.processFrame(
          face: makeFace(
            eyeOpenPx: 6.5,
            blinkBs: 0.05,
            lipPress: 0.08,
            lookOut: 0.05,
            yaw: 0,
          ),
          nowOverride: start.add(Duration(milliseconds: i * 100)),
        );
      }
      expect(analyzer.baseline, isNotNull);
      final calmTension = analyzer.latest.tensionIndex;

      // Simular parpadeo + alta carga cognitiva (tensión labial, desvío de mirada y vacilaciones)
      analyzer.addEventMarker('Pregunta clave 1');
      for (var i = 30; i < 75; i++) {
        final blinking = i == 35 || i == 36 || i == 50 || i == 51;
        analyzer.processFrame(
          face: makeFace(
            eyeOpenPx: blinking ? 1.0 : 6.0,
            blinkBs: blinking ? 0.85 : 0.08,
            lipPress: 0.78,
            lookOut: 0.75,
            yaw: (i % 2 == 0) ? 12.0 : -12.0,
          ),
          vocal: const VocalSpeechMetrics(
            dbfs: -20,
            isSpeaking: true,
            pitchHz: 210,
            pitchVariability: 28,
            pauseRatio: 0.55,
            responseLatencyMs: 1800,
            wordsPerMinute: 115,
            hesitationCount: 4,
            recentTranscript: 'eh bueno o sea no sé',
            sttReady: true,
          ),
          nowOverride: start.add(Duration(milliseconds: i * 100)),
        );
      }

      expect(analyzer.latest.blinksPerMinute, greaterThan(0));
      expect(analyzer.latest.tensionIndex, greaterThan(calmTension + 20.0));
      expect(analyzer.markers.length, 1);

      // Verificar exportación JSON y CSV offline con disclaimer ético obligatorio
      final jsonStr = SessionExportService.buildJsonPayload(
        history: analyzer.history,
        markers: analyzer.markers,
        baseline: analyzer.baseline,
      );
      final decoded = jsonDecode(jsonStr) as Map<String, dynamic>;
      expect(decoded['ethical_disclaimer'], contains('NO constituyen un detector de mentiras'));
      expect((decoded['event_markers'] as List).length, 1);
      expect((decoded['timeline'] as List).isNotEmpty, isTrue);

      final csvStr = SessionExportService.buildCsvPayload(
        history: analyzer.history,
        markers: analyzer.markers,
      );
      expect(csvStr, contains('Pregunta clave 1'));
      expect(csvStr, contains('tension_index'));
    });

    test('reposo basal nunca queda clavado en 0 y micro-expresiones sutiles con Mic OFF elevan tensión', () {
      final analyzer = StressAnalyzerService(calibrationDurationSec: 2.0);
      final start = DateTime(2026, 12, 29, 12, 0, 0);

      DetectedFaceFrame makeFace(Map<String, double> blendshapes, {double yaw = 0}) {
        return DetectedFaceFrame(
          imageSize: const Size(720, 1280),
          boundingBox: const Rect.fromLTWH(180, 320, 300, 340),
          confidence: 0.99,
          meshPoints: const <Offset>[],
          leftEyeContour: _syntheticEyeContour(opennessPx: 6.5),
          rightEyeContour: _syntheticEyeContour(opennessPx: 6.5),
          upperLipContour: const <Offset>[],
          lowerLipContour: const <Offset>[],
          faceOvalContour: const <Offset>[],
          fiveLandmarks: const <Offset>[],
          leftIrisCenter: const Offset(270, 420),
          rightIrisCenter: const Offset(390, 420),
          yawDeg: yaw,
          pitchDeg: 0,
          rollDeg: 0,
          blendshapes: blendshapes,
          isFrontCamera: true,
        );
      }

      // 1) Calibración en reposo natural (valores típicos MediaPipe V2)
      analyzer.startBaselineCalibration();
      for (var i = 0; i < 25; i++) {
        analyzer.processFrame(
          face: makeFace(const <String, double>{
            'mouthPressLeft': 0.06,
            'mouthPressRight': 0.06,
            'browDownLeft': 0.04,
            'browDownRight': 0.04,
            'eyeLookOutLeft': 0.05,
            'eyeLookOutRight': 0.05,
          }),
          nowOverride: start.add(Duration(milliseconds: i * 100)),
        );
      }
      expect(analyzer.baseline, isNotNull);
      final basalScore = analyzer.latest.tensionIndex;
      expect(basalScore, greaterThanOrEqualTo(12.0));
      expect(basalScore, lessThanOrEqualTo(32.0));

      // 2) Micro-expresión sutil con Mic OFF y sin rPPG listo aún
      for (var i = 25; i < 45; i++) {
        analyzer.processFrame(
          face: makeFace(const <String, double>{
            'mouthPressLeft': 0.30,
            'mouthPressRight': 0.30,
            'browDownLeft': 0.26,
            'browDownRight': 0.26,
            'eyeLookOutLeft': 0.35,
            'eyeLookOutRight': 0.35,
          }),
          nowOverride: start.add(Duration(milliseconds: i * 100)),
        );
      }
      final subtleScore = analyzer.latest.tensionIndex;
      expect(subtleScore, greaterThanOrEqualTo(42.0));
      expect(subtleScore, greaterThan(basalScore + 20.0));
    });
  });

  group('FaceOverlayPainter proyección uniforme BoxFit.cover', () {
    test('preserva relación de aspecto 1:1 de una caja facial en viewports 3:4 y 16:11', () {
      const imageSize = Size(720, 1280);
      const squareFace = Rect.fromLTWH(210, 490, 300, 300);

      for (final viewport in const <Size>[
        Size(360, 480), // 3:4 (Biometría)
        Size(440, 302.5), // 16:11 (recorte apaisado)
        Size(400, 380.95), // 1.05 (Estrés & rPPG)
      ]) {
        final mapped = FaceOverlayPainter.mapImageRectToCanvas(
          rect: squareFace,
          imageSize: imageSize,
          canvasSize: viewport,
          mirrorHorizontally: true,
        );
        // Cero compresión vertical: un cuadrado en la imagen sigue siendo exactamente cuadrado
        expect(mapped.width / mapped.height, closeTo(1.0, 1e-6));

        // El centro de la imagen (360, 640) siempre cae en el centro exacto del viewport
        final center = FaceOverlayPainter.mapImagePointToCanvas(
          point: const Offset(360, 640),
          imageSize: imageSize,
          canvasSize: viewport,
          mirrorHorizontally: true,
        );
        expect(center.dx, closeTo(viewport.width * 0.5, 1e-6));
        expect(center.dy, closeTo(viewport.height * 0.5, 1e-6));
      }
    });

    test('espeja horizontalmente los puntos solo cuando mirrorHorizontally es true', () {
      const imageSize = Size(720, 1280);
      const canvasSize = Size(720, 1280);
      final mirrored = FaceOverlayPainter.mapImagePointToCanvas(
        point: const Offset(200, 500),
        imageSize: imageSize,
        canvasSize: canvasSize,
        mirrorHorizontally: true,
      );
      final normal = FaceOverlayPainter.mapImagePointToCanvas(
        point: const Offset(200, 500),
        imageSize: imageSize,
        canvasSize: canvasSize,
        mirrorHorizontally: false,
      );
      expect(mirrored, const Offset(520, 500));
      expect(normal, const Offset(200, 500));
    });
  });
}
