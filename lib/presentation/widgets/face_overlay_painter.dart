import 'package:material_ui/material_ui.dart';

import '../../data/models/face_frame_analysis.dart';
import '../../data/models/liveness_result.dart';

/// Overlay de alta fluidez (aislado en RepaintBoundary) que dibuja:
/// - Bounding box facial con esquinas técnicas y estado de liveness/calidad
/// - Contornos clave (óvalo, ojos, labios) e iris en tiempo real
/// - Sub-ROIs cutáneas rPPG (frente y mejillas) cuando el modo estrés está activo
class FaceOverlayPainter extends CustomPainter {
  const FaceOverlayPainter({
    required this.face,
    required this.mirrorHorizontally,
    this.liveness,
    this.showMesh = true,
    this.showRppgRois = false,
  });

  final DetectedFaceFrame? face;
  final bool mirrorHorizontally;
  final LivenessResult? liveness;
  final bool showMesh;
  final bool showRppgRois;

  @override
  void paint(Canvas canvas, Size size) {
    final f = face;
    if (f == null || f.imageSize.width <= 0 || f.imageSize.height <= 0) {
      _drawCenterGuide(canvas, size);
      return;
    }

    final scaleX = size.width / f.imageSize.width;
    final scaleY = size.height / f.imageSize.height;

    Offset mapPoint(Offset p) {
      final sx = p.dx * scaleX;
      final sy = p.dy * scaleY;
      return Offset(mirrorHorizontally ? size.width - sx : sx, sy);
    }

    Rect mapRect(Rect r) {
      final p1 = mapPoint(r.topLeft);
      final p2 = mapPoint(r.bottomRight);
      return Rect.fromLTRB(
        p1.dx < p2.dx ? p1.dx : p2.dx,
        p1.dy < p2.dy ? p1.dy : p2.dy,
        p1.dx > p2.dx ? p1.dx : p2.dx,
        p1.dy > p2.dy ? p1.dy : p2.dy,
      );
    }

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
      ..strokeWidth = 3.0
      ..strokeCap = StrokeCap.round;

    final cornerLen = (box.width * 0.18).clamp(16.0, 34.0);
    _drawCornerBrackets(canvas, box, cornerLen, cornerPaint);

    // Malla 468 (submuestreada sutilmente para claridad visual en AMOLED 120Hz)
    if (showMesh && f.meshPoints.isNotEmpty) {
      final meshPaint = Paint()
        ..color = accentColor.withValues(alpha: 0.35)
        ..strokeWidth = 1.6
        ..strokeCap = StrokeCap.round;
      for (var i = 0; i < f.meshPoints.length; i += 3) {
        final pt = mapPoint(f.meshPoints[i]);
        canvas.drawCircle(pt, 0.9, meshPaint);
      }

      // Contornos de ojos y labios
      final contourPaint = Paint()
        ..color = Colors.white.withValues(alpha: 0.72)
        ..style = PaintingStyle.stroke
        ..strokeWidth = 1.25;
      _drawPolyline(canvas, f.leftEyeContour, mapPoint, contourPaint, closed: true);
      _drawPolyline(canvas, f.rightEyeContour, mapPoint, contourPaint, closed: true);
      _drawPolyline(canvas, f.upperLipContour, mapPoint, contourPaint, closed: false);
      _drawPolyline(canvas, f.lowerLipContour, mapPoint, contourPaint, closed: false);
    }

    // Centros de iris (rastreo real de mirada)
    final irisPaint = Paint()
      ..color = const Color(0xFF69F0AE)
      ..style = PaintingStyle.fill;
    if (f.leftIrisCenter != null) {
      canvas.drawCircle(mapPoint(f.leftIrisCenter!), 3.5, irisPaint);
    }
    if (f.rightIrisCenter != null) {
      canvas.drawCircle(mapPoint(f.rightIrisCenter!), 3.5, irisPaint);
    }

    // Sub-ROIs cutáneas para rPPG POS (frente + ambas mejillas)
    if (showRppgRois && f.skinRoiSample != null) {
      final roi = f.skinRoiSample!;
      final roiFill = Paint()
        ..color = const Color(0xFF00E676).withValues(alpha: 0.14)
        ..style = PaintingStyle.fill;
      final roiStroke = Paint()
        ..color = const Color(0xFF00E676).withValues(alpha: 0.75)
        ..style = PaintingStyle.stroke
        ..strokeWidth = 1.2;

      for (final r in [roi.foreheadRect, roi.leftCheekRect, roi.rightCheekRect]) {
        final mapped = mapRect(r);
        canvas.drawRRect(
          RRect.fromRectAndRadius(mapped, const Radius.circular(6)),
          roiFill,
        );
        canvas.drawRRect(
          RRect.fromRectAndRadius(mapped, const Radius.circular(6)),
          roiStroke,
        );
      }
    }
  }

  void _drawCenterGuide(Canvas canvas, Size size) {
    final guidePaint = Paint()
      ..color = Colors.white.withValues(alpha: 0.28)
      ..style = PaintingStyle.stroke
      ..strokeWidth = 1.6;
    final oval = Rect.fromCenter(
      center: Offset(size.width * 0.5, size.height * 0.45),
      width: size.width * 0.56,
      height: size.height * 0.44,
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
      oldDelegate.mirrorHorizontally != mirrorHorizontally;
}
