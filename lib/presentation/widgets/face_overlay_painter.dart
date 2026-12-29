import 'dart:math' as math;

import 'package:material_ui/material_ui.dart';

import '../../data/models/face_frame_analysis.dart';
import '../../data/models/liveness_result.dart';

/// Overlay de alta fluidez (aislado en RepaintBoundary) que dibuja:
/// - Bounding box facial con esquinas técnicas y estado de liveness/calidad
/// - Contornos clave (óvalo, ojos, labios) e iris en tiempo real
/// - Sub-ROIs cutáneas rPPG (frente y mejillas) cuando el modo estrés está activo
///
/// Usa proyección uniforme equivalente a `BoxFit.cover` para evitar cualquier
/// compresión vertical u horizontal cuando el viewport difiere de la relación
/// de aspecto nativa del sensor (ej. 16:9 vs 3:4 o 1:1).
class FaceOverlayPainter extends CustomPainter {
  const FaceOverlayPainter({
    required this.face,
    required this.mirrorHorizontally,
    this.liveness,
    this.showMesh = true,
    this.showRppgRois = false,
    this.drawCenterGuideWhenEmpty = true,
  });

  final DetectedFaceFrame? face;
  final bool mirrorHorizontally;
  final LivenessResult? liveness;
  final bool showMesh;
  final bool showRppgRois;
  final bool drawCenterGuideWhenEmpty;

  /// Proyecta un punto en coordenadas de imagen [imageSize] al lienzo [canvasSize]
  /// usando escalado uniforme `BoxFit.cover` centrado (y espejo horizontal opcional).
  static Offset mapImagePointToCanvas({
    required Offset point,
    required Size imageSize,
    required Size canvasSize,
    required bool mirrorHorizontally,
  }) {
    if (imageSize.width <= 0 ||
        imageSize.height <= 0 ||
        canvasSize.width <= 0 ||
        canvasSize.height <= 0) {
      return Offset.zero;
    }

    final scale = math.max(
      canvasSize.width / imageSize.width,
      canvasSize.height / imageSize.height,
    );
    final fittedW = imageSize.width * scale;
    final fittedH = imageSize.height * scale;
    final dxOffset = (canvasSize.width - fittedW) * 0.5;
    final dyOffset = (canvasSize.height - fittedH) * 0.5;

    final srcX = mirrorHorizontally ? (imageSize.width - point.dx) : point.dx;
    return Offset(
      dxOffset + srcX * scale,
      dyOffset + point.dy * scale,
    );
  }

  /// Proyecta un rectángulo en coordenadas de imagen [imageSize] al lienzo [canvasSize]
  /// preservando orientación válida `left <= right` y `top <= bottom`.
  static Rect mapImageRectToCanvas({
    required Rect rect,
    required Size imageSize,
    required Size canvasSize,
    required bool mirrorHorizontally,
  }) {
    final p1 = mapImagePointToCanvas(
      point: rect.topLeft,
      imageSize: imageSize,
      canvasSize: canvasSize,
      mirrorHorizontally: mirrorHorizontally,
    );
    final p2 = mapImagePointToCanvas(
      point: rect.bottomRight,
      imageSize: imageSize,
      canvasSize: canvasSize,
      mirrorHorizontally: mirrorHorizontally,
    );
    return Rect.fromLTRB(
      math.min(p1.dx, p2.dx),
      math.min(p1.dy, p2.dy),
      math.max(p1.dx, p2.dx),
      math.max(p1.dy, p2.dy),
    );
  }

  @override
  void paint(Canvas canvas, Size size) {
    final f = face;
    if (f == null || f.imageSize.width <= 0 || f.imageSize.height <= 0) {
      if (drawCenterGuideWhenEmpty) {
        _drawCenterGuide(canvas, size);
      }
      return;
    }

    // Cuando el painter vive dentro de CameraPreview + FittedBox (ej. 720x1280),
    // escalar grosores respecto a un lienzo base de 360 px mantiene líneas nítidas.
    final uiScale = (size.width / 360.0).clamp(0.75, 3.0);

    Offset mapPoint(Offset p) => mapImagePointToCanvas(
          point: p,
          imageSize: f.imageSize,
          canvasSize: size,
          mirrorHorizontally: mirrorHorizontally,
        );

    Rect mapRect(Rect r) => mapImageRectToCanvas(
          rect: r,
          imageSize: f.imageSize,
          canvasSize: size,
          mirrorHorizontally: mirrorHorizontally,
        );

    final box = mapRect(f.boundingBox);

    // Color dinámico según liveness y Quality Gate
    Color accentColor = const Color(0xFF00E5FF);
    if (liveness != null && liveness!.inferenceTimeMs > 0) {
      accentColor = liveness!.isLive
          ? const Color(0xFF00E676)
          : const Color(0xFFFF5252);
    } else if (f.quality != null && !f.quality!.passed) {
      accentColor = const Color(0xFFFFAB40);
    }

    // Esquinas tipo visor biométrico
    final cornerPaint = Paint()
      ..color = accentColor
      ..style = PaintingStyle.stroke
      ..strokeWidth = 2.8 * uiScale
      ..strokeCap = StrokeCap.round;

    final cornerLen = (box.width * 0.18).clamp(16.0 * uiScale, 36.0 * uiScale);
    _drawCornerBrackets(canvas, box, cornerLen, cornerPaint);

    // Malla 468 (submuestreada sutilmente para claridad visual en AMOLED 120Hz)
    if (showMesh && f.meshPoints.isNotEmpty) {
      final meshPaint = Paint()
        ..color = accentColor.withValues(alpha: 0.38)
        ..style = PaintingStyle.fill;
      final dotRadius = 0.95 * uiScale;
      for (var i = 0; i < f.meshPoints.length; i += 3) {
        final pt = mapPoint(f.meshPoints[i]);
        canvas.drawCircle(pt, dotRadius, meshPaint);
      }

      // Contornos de ojos y labios
      final contourPaint = Paint()
        ..color = Colors.white.withValues(alpha: 0.78)
        ..style = PaintingStyle.stroke
        ..strokeWidth = 1.3 * uiScale;
      _drawPolyline(canvas, f.leftEyeContour, mapPoint, contourPaint, closed: true);
      _drawPolyline(canvas, f.rightEyeContour, mapPoint, contourPaint, closed: true);
      _drawPolyline(canvas, f.upperLipContour, mapPoint, contourPaint, closed: false);
      _drawPolyline(canvas, f.lowerLipContour, mapPoint, contourPaint, closed: false);
    }

    // Centros de iris (rastreo real de mirada)
    final irisPaint = Paint()
      ..color = const Color(0xFF69F0AE)
      ..style = PaintingStyle.fill;
    final irisRadius = 3.4 * uiScale;
    if (f.leftIrisCenter != null) {
      canvas.drawCircle(mapPoint(f.leftIrisCenter!), irisRadius, irisPaint);
    }
    if (f.rightIrisCenter != null) {
      canvas.drawCircle(mapPoint(f.rightIrisCenter!), irisRadius, irisPaint);
    }

    // Sub-ROIs cutáneas para rPPG POS (frente + ambas mejillas)
    if (showRppgRois && f.skinRoiSample != null) {
      final roi = f.skinRoiSample!;
      final roiFill = Paint()
        ..color = const Color(0xFF00E676).withValues(alpha: 0.14)
        ..style = PaintingStyle.fill;
      final roiStroke = Paint()
        ..color = const Color(0xFF00E676).withValues(alpha: 0.78)
        ..style = PaintingStyle.stroke
        ..strokeWidth = 1.25 * uiScale;
      final cornerRadius = Radius.circular(6.0 * uiScale);

      for (final r in [roi.foreheadRect, roi.leftCheekRect, roi.rightCheekRect]) {
        final mapped = mapRect(r);
        canvas.drawRRect(RRect.fromRectAndRadius(mapped, cornerRadius), roiFill);
        canvas.drawRRect(RRect.fromRectAndRadius(mapped, cornerRadius), roiStroke);
      }
    }
  }

  void _drawCenterGuide(Canvas canvas, Size size) {
    final guidePaint = Paint()
      ..color = Colors.white.withValues(alpha: 0.28)
      ..style = PaintingStyle.stroke
      ..strokeWidth = 1.6;
    final ovalW = math.min(size.width * 0.56, size.height * 0.62);
    final ovalH = math.min(size.height * 0.68, ovalW * 1.28);
    final oval = Rect.fromCenter(
      center: Offset(size.width * 0.5, size.height * 0.48),
      width: ovalW,
      height: ovalH,
    );
    canvas.drawOval(oval, guidePaint);
  }

  void _drawCornerBrackets(Canvas canvas, Rect r, double len, Paint p) {
    // Top-left
    canvas.drawLine(r.topLeft, r.topLeft + Offset(len, 0), p);
    canvas.drawLine(r.topLeft, r.topLeft + Offset(0, len), p);
    // Top-right
    canvas.drawLine(r.topRight, r.topRight + Offset(-len, 0), p);
    canvas.drawLine(r.topRight, r.topRight + Offset(0, len), p);
    // Bottom-left
    canvas.drawLine(r.bottomLeft, r.bottomLeft + Offset(len, 0), p);
    canvas.drawLine(r.bottomLeft, r.bottomLeft + Offset(0, -len), p);
    // Bottom-right
    canvas.drawLine(r.bottomRight, r.bottomRight + Offset(-len, 0), p);
    canvas.drawLine(r.bottomRight, r.bottomRight + Offset(0, -len), p);
  }

  void _drawPolyline(
    Canvas canvas,
    List<Offset> points,
    Offset Function(Offset) mapPoint,
    Paint paint, {
    required bool closed,
  }) {
    if (points.length < 2) return;
    final path = Path();
    final first = mapPoint(points.first);
    path.moveTo(first.dx, first.dy);
    for (var i = 1; i < points.length; i++) {
      final p = mapPoint(points[i]);
      path.lineTo(p.dx, p.dy);
    }
    if (closed) path.close();
    canvas.drawPath(path, paint);
  }

  @override
  bool shouldRepaint(covariant FaceOverlayPainter oldDelegate) =>
      oldDelegate.face != face ||
      oldDelegate.liveness != liveness ||
      oldDelegate.showMesh != showMesh ||
      oldDelegate.showRppgRois != showRppgRois ||
      oldDelegate.mirrorHorizontally != mirrorHorizontally ||
      oldDelegate.drawCenterGuideWhenEmpty != drawCenterGuideWhenEmpty;
}

