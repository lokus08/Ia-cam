import 'dart:math' as math;

import 'package:camera/camera.dart';
import 'package:material_ui/material_ui.dart';

import '../../data/models/face_frame_analysis.dart';
import '../../data/models/liveness_result.dart';
import '../../services/camera_stream_service.dart';
import 'face_overlay_painter.dart';

/// Vista previa reutilizable de cámara optimizada para Samsung Galaxy S25 Ultra:
/// incluye cambio Frontal/Trasera, zoom óptico 1x/2x/3x, bloqueo AE/AF opcional y overlay 468 mesh.
class CameraPreviewCard extends StatelessWidget {
  const CameraPreviewCard({
    super.key,
    required this.cameraService,
    required this.face,
    required this.showMesh,
    required this.showRppgRois,
    required this.onToggleCamera,
    required this.onSelectZoom,
    this.liveness,
    this.onToggleAeAfLock,
    this.aspectRatio = 3 / 4,
  });

  final CameraStreamService cameraService;
  final DetectedFaceFrame? face;
  final LivenessResult? liveness;
  final bool showMesh;
  final bool showRppgRois;
  final VoidCallback onToggleCamera;
  final ValueChanged<double> onSelectZoom;
  final VoidCallback? onToggleAeAfLock;
  final double aspectRatio;

  @override
  Widget build(BuildContext context) {
    final controller = cameraService.controller;
    final initialized = controller != null && controller.value.isInitialized;
    final isFront = cameraService.isFrontCamera;
    final isPortrait = MediaQuery.orientationOf(context) == Orientation.portrait;

    double previewW = 720;
    double previewH = 1280;
    if (initialized && controller.value.previewSize != null) {
      final raw = controller.value.previewSize!;
      final longSide = math.max(raw.width, raw.height);
      final shortSide = math.min(raw.width, raw.height);
      previewW = isPortrait ? shortSide : longSide;
      previewH = isPortrait ? longSide : shortSide;
    }

    return ClipRRect(
      borderRadius: BorderRadius.circular(18),
      child: Container(
        color: Colors.black,
        child: AspectRatio(
          aspectRatio: aspectRatio,
          child: Stack(
            fit: StackFit.expand,
            children: [
              if (initialized)
                FittedBox(
                  fit: BoxFit.cover,
                  clipBehavior: Clip.hardEdge,
                  child: SizedBox(
                    width: previewW,
                    height: previewH,
                    // Montar el overlay dentro de CameraPreview.child garantiza que
                    // video y máscara compartan exactamente la misma transformación
                    // de escala y recorte centrado (cero desalineación vertical).
                    child: CameraPreview(
                      controller,
                      child: RepaintBoundary(
                        child: CustomPaint(
                          painter: FaceOverlayPainter(
                            face: face,
                            mirrorHorizontally: isFront,
                            liveness: liveness,
                            showMesh: showMesh,
                            showRppgRois: showRppgRois,
                            drawCenterGuideWhenEmpty: false,
                          ),
                        ),
                      ),
                    ),
                  ),
                )
              else
                const Center(
                  child: Column(
                    mainAxisSize: MainAxisSize.min,
                    children: [
                      CircularProgressIndicator(color: Color(0xFF00E5FF)),
                      SizedBox(height: 12),
                      Text(
                        'Inicializando cámara y modelos offline...',
                        style: TextStyle(fontSize: 12.5, color: Colors.white70),
                      ),
                    ],
                  ),
                ),

              // Guía ovalada centrada en el viewport visible solo cuando no hay rostro
              if (initialized && face == null)
                const Positioned.fill(
                  child: IgnorePointer(
                    child: CustomPaint(
                      painter: FaceOverlayPainter(
                        face: null,
                        mirrorHorizontally: false,
                        drawCenterGuideWhenEmpty: true,
                      ),
                    ),
                  ),
                ),

              // Barra superior: FPS, lente activo y botón AE/AF Lock
              Positioned(
                top: 10,
                left: 10,
                right: 10,
                child: Row(
                  children: [
                    _pill(
                      Icons.speed_rounded,
                      '${cameraService.measuredFps.toStringAsFixed(0)} FPS · ${isFront ? "Frontal" : "Trasera"}',
                      const Color(0xFF00E5FF),
                    ),
                    const Spacer(),
                    if (onToggleAeAfLock != null)
                      GestureDetector(
                        onTap: onToggleAeAfLock,
                        child: _pill(
                          cameraService.isAeAfLocked
                              ? Icons.lock_rounded
                              : Icons.lock_open_rounded,
                          cameraService.isAeAfLocked ? 'AE/AF Lock' : 'Auto AE',
                          cameraService.isAeAfLocked
                              ? const Color(0xFF00E676)
                              : Colors.white70,
                        ),
                      ),
                    const SizedBox(width: 6),
                    Material(
                      color: Colors.black.withValues(alpha: 0.62),
                      shape: const CircleBorder(),
                      child: IconButton(
                        tooltip: 'Cambiar cámara frontal/trasera',
                        icon: const Icon(
                          Icons.cameraswitch_rounded,
                          color: Colors.white,
                          size: 20,
                        ),
                        onPressed: onToggleCamera,
                      ),
                    ),
                  ],
                ),
              ),

              // Controles de zoom óptico 1x / 2x / 3x (cámara trasera S25 Ultra)
              if (!isFront && cameraService.maxZoom >= 2.0)
                Positioned(
                  bottom: 10,
                  left: 0,
                  right: 0,
                  child: Row(
                    mainAxisAlignment: MainAxisAlignment.center,
                    children: [
                      for (final z in const <double>[1.0, 2.0, 3.0])
                        if (z <= cameraService.maxZoom)
                          Padding(
                            padding: const EdgeInsets.symmetric(horizontal: 4),
                            child: ChoiceChip(
                              label: Text('${z.toStringAsFixed(0)}×'),
                              selected: (cameraService.currentZoom - z).abs() < 0.35,
                              onSelected: (_) => onSelectZoom(z),
                              visualDensity: VisualDensity.compact,
                              backgroundColor: Colors.black.withValues(alpha: 0.65),
                              selectedColor: const Color(0xFF00E5FF),
                              labelStyle: TextStyle(
                                fontSize: 11.5,
                                fontWeight: FontWeight.w700,
                                color: (cameraService.currentZoom - z).abs() < 0.35
                                    ? Colors.black
                                    : Colors.white,
                              ),
                            ),
                          ),
                    ],
                  ),
                ),
            ],
          ),
        ),
      ),
    );
  }

  Widget _pill(IconData icon, String text, Color accent) {
    return Container(
      padding: const EdgeInsets.symmetric(horizontal: 9, vertical: 5),
      decoration: BoxDecoration(
        color: Colors.black.withValues(alpha: 0.66),
        borderRadius: BorderRadius.circular(20),
        border: Border.all(color: accent.withValues(alpha: 0.45)),
      ),
      child: Row(
        mainAxisSize: MainAxisSize.min,
        children: [
          Icon(icon, size: 13, color: accent),
          const SizedBox(width: 5),
          Text(
            text,
            style: TextStyle(
              fontSize: 11,
              fontWeight: FontWeight.w600,
              color: accent,
            ),
          ),
        ],
      ),
    );
  }
}
