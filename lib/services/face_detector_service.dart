import 'dart:ui';

import 'package:camera/camera.dart';
import 'package:face_detection_tflite/face_detection_tflite_native.dart';
import 'package:flutter/foundation.dart';

import '../core/constants/model_constants.dart';
import '../data/models/face_frame_analysis.dart';

/// Servicio 100% offline de detección facial MediaPipe 468 3D Mesh + Iris + 52 Blendshapes
/// ejecutado en Isolate nativo con aceleración GPU Adreno 830 (FP32) + fallback CPU.
class FaceDetectorService {
  FaceDetector? _detector;
  FaceDetectionModel _activeModel = FaceDetectionModel.frontCamera;
  bool _initialized = false;
  String? _lastError;

  bool get isReady => _initialized && (_detector?.isReady ?? false);
  String? get lastError => _lastError;

  Future<void> initialize({bool isFrontCamera = true}) async {
    final targetModel = isFrontCamera
        ? FaceDetectionModel.frontCamera
        : FaceDetectionModel.backCamera;

    if (_initialized && _activeModel == targetModel && (_detector?.isReady ?? false)) {
      return;
    }

    await dispose();
    _activeModel = targetModel;
    _lastError = null;

    try {
      // FaceModels.bundled() garantiza 100% offline (cero accesos a red).
      // useCompiledModel: true + Precision.fp32 aprovecha Adreno 830 del S25 Ultra con fallback CPU.
      _detector = await FaceDetector.create(
        model: targetModel,
        models: FaceModels.bundled(
          directory: ModelConstants.faceDetectionModelsDir,
        ),
        useCompiledModel: true,
        accelerators: const {Accelerator.gpu, Accelerator.cpu},
        precision: Precision.fp32,
        enableTracking: true,
        minScore: 0.55,
      );
      _initialized = true;
    } catch (e) {
      // Fallback directo a intérprete CPU XNNPACK si GPU falla en emuladores o drivers antiguos
      try {
        _detector = await FaceDetector.create(
          model: targetModel,
          models: FaceModels.bundled(
            directory: ModelConstants.faceDetectionModelsDir,
          ),
          useCompiledModel: false,
          enableTracking: true,
          minScore: 0.55,
        );
        _initialized = true;
      } catch (e2) {
        _lastError = 'No se pudieron cargar los modelos locales de Face Mesh: $e2';
        debugPrint('[FaceDetectorService] $_lastError (GPU err: $e)');
        _initialized = false;
      }
    }
  }

  /// Ejecuta detección completa (468 mesh + 76 iris + 52 blendshapes) sobre [CameraImage]
  /// en el Isolate interno de `face_detection_tflite`.
  Future<DetectedFaceFrame?> detectPrimaryFace({
    required CameraImage cameraImage,
    required int sensorOrientationDeg,
    required bool isFrontCamera,
  }) async {
    if (!isReady || _detector == null) return null;

    final rotation = _rotationFromDegrees(sensorOrientationDeg);
    final faces = await _detector!.detectFacesFromCameraImage(
      cameraImage,
      mode: FaceDetectionMode.full,
      rotation: rotation,
    );
    if (faces.isEmpty) return null;

    // Seleccionar el rostro más grande/prominente en escena
    Face primary = faces.first;
    var bestArea = _bboxArea(primary.boundingBox);
    for (var i = 1; i < faces.length; i++) {
      final area = _bboxArea(faces[i].boundingBox);
      if (area > bestArea) {
        bestArea = area;
        primary = faces[i];
      }
    }

    return _mapToDetectedFaceFrame(primary, isFrontCamera: isFrontCamera);
  }

  void resetTracking() => _detector?.resetTracking();

  Future<void> dispose() async {
    _initialized = false;
    final det = _detector;
    _detector = null;
    if (det != null) {
      await det.dispose();
    }
  }

  static CameraFrameRotation? _rotationFromDegrees(int deg) {
    final normalized = ((deg % 360) + 360) % 360;
    return switch (normalized) {
      90 => CameraFrameRotation.cw90,
      180 => CameraFrameRotation.cw180,
      270 => CameraFrameRotation.cw270,
      _ => null,
    };
  }

  static double _bboxArea(BoundingBox b) =>
      (b.bottomRight.x - b.topLeft.x).abs() * (b.bottomRight.y - b.topLeft.y).abs();

  static DetectedFaceFrame _mapToDetectedFaceFrame(
    Face face, {
    required bool isFrontCamera,
  }) {
    final bb = face.boundingBox;
    final rect = Rect.fromLTRB(
      bb.topLeft.x,
      bb.topLeft.y,
      bb.bottomRight.x,
      bb.bottomRight.y,
    );

    final mesh = face.mesh?.points ?? const <Point>[];
    final meshOffsets = <Offset>[
      for (final p in mesh) Offset(p.x, p.y),
    ];

    List<Offset> contourOffsets(FaceContourType type) {
      final pts = face.getContour(type);
      if (pts == null) return const <Offset>[];
      return <Offset>[for (final p in pts) Offset(p.x, p.y)];
    }

    // 5 puntos canónicos ArcFace:
    // [ojoIzqImagen, ojoDerImagen, puntaNariz, comisuraIzqImagen, comisuraDerImagen]
    final fiveLandmarks = _extractFiveArcFacePoints(face, meshOffsets);

    final leftIris = face.eyes?.leftEye?.irisCenter;
    final rightIris = face.eyes?.rightEye?.irisCenter;

    final bs = face.blendshapes;
    final blendMap = <String, double>{
      if (bs != null) ...{
        'eyeBlinkLeft': bs[Blendshape.eyeBlinkLeft],
        'eyeBlinkRight': bs[Blendshape.eyeBlinkRight],
        'eyeLookInLeft': bs[Blendshape.eyeLookInLeft],
        'eyeLookOutLeft': bs[Blendshape.eyeLookOutLeft],
        'eyeLookUpLeft': bs[Blendshape.eyeLookUpLeft],
        'eyeLookDownLeft': bs[Blendshape.eyeLookDownLeft],
        'eyeLookInRight': bs[Blendshape.eyeLookInRight],
        'eyeLookOutRight': bs[Blendshape.eyeLookOutRight],
        'eyeLookUpRight': bs[Blendshape.eyeLookUpRight],
        'eyeLookDownRight': bs[Blendshape.eyeLookDownRight],
        'eyeSquintLeft': bs[Blendshape.eyeSquintLeft],
        'eyeSquintRight': bs[Blendshape.eyeSquintRight],
        'eyeWideLeft': bs[Blendshape.eyeWideLeft],
        'eyeWideRight': bs[Blendshape.eyeWideRight],
        'browDownLeft': bs[Blendshape.browDownLeft],
        'browDownRight': bs[Blendshape.browDownRight],
        'browInnerUp': bs[Blendshape.browInnerUp],
        'browOuterUpLeft': bs[Blendshape.browOuterUpLeft],
        'browOuterUpRight': bs[Blendshape.browOuterUpRight],
        'cheekSquintLeft': bs[Blendshape.cheekSquintLeft],
        'cheekSquintRight': bs[Blendshape.cheekSquintRight],
        'noseSneerLeft': bs[Blendshape.noseSneerLeft],
        'noseSneerRight': bs[Blendshape.noseSneerRight],
        'mouthClose': bs[Blendshape.mouthClose],
        'mouthFunnel': bs[Blendshape.mouthFunnel],
        'mouthPressLeft': bs[Blendshape.mouthPressLeft],
        'mouthPressRight': bs[Blendshape.mouthPressRight],
        'mouthPucker': bs[Blendshape.mouthPucker],
        'mouthRollLower': bs[Blendshape.mouthRollLower],
        'mouthRollUpper': bs[Blendshape.mouthRollUpper],
        'mouthShrugLower': bs[Blendshape.mouthShrugLower],
        'mouthShrugUpper': bs[Blendshape.mouthShrugUpper],
        'mouthFrownLeft': bs[Blendshape.mouthFrownLeft],
        'mouthFrownRight': bs[Blendshape.mouthFrownRight],
        'mouthStretchLeft': bs[Blendshape.mouthStretchLeft],
        'mouthStretchRight': bs[Blendshape.mouthStretchRight],
        'jawOpen': bs[Blendshape.jawOpen],
        'jawForward': bs[Blendshape.jawForward],
        'jawLeft': bs[Blendshape.jawLeft],
        'jawRight': bs[Blendshape.jawRight],
      },
    };

    return DetectedFaceFrame(
      imageSize: face.originalSize,
      boundingBox: rect,
      confidence: face.score,
      trackingId: face.trackingId,
      isFrontCamera: isFrontCamera,
      meshPoints: meshOffsets,
      leftEyeContour: contourOffsets(FaceContourType.leftEye),
      rightEyeContour: contourOffsets(FaceContourType.rightEye),
      upperLipContour: contourOffsets(FaceContourType.upperLipTop),
      lowerLipContour: contourOffsets(FaceContourType.lowerLipBottom),
      faceOvalContour: contourOffsets(FaceContourType.face),
      fiveLandmarks: fiveLandmarks,
      leftIrisCenter: leftIris == null ? null : Offset(leftIris.x, leftIris.y),
      rightIrisCenter: rightIris == null ? null : Offset(rightIris.x, rightIris.y),
      yawDeg: face.headEulerAngleY ?? 0.0,
      pitchDeg: face.headEulerAngleX ?? 0.0,
      rollDeg: face.headEulerAngleZ ?? 0.0,
      blendshapes: blendMap,
    );
  }

  /// Ordena los 5 landmarks en convención de imagen (izquierda -> derecha)
  /// exactamente como espera la plantilla canónica ArcFace 112x112.
  static List<Offset> _extractFiveArcFacePoints(
    Face face,
    List<Offset> meshOffsets,
  ) {
    final lm = face.landmarks;
    final pEye1 = face.eyes?.leftEye?.irisCenter ?? lm.leftEye;
    final pEye2 = face.eyes?.rightEye?.irisCenter ?? lm.rightEye;
    if (pEye1 == null || pEye2 == null) return const <Offset>[];

    final e1 = Offset(pEye1.x, pEye1.y);
    final e2 = Offset(pEye2.x, pEye2.y);
    final imgLeftEye = e1.dx <= e2.dx ? e1 : e2;
    final imgRightEye = e1.dx <= e2.dx ? e2 : e1;

    // MediaPipe Face Mesh: índice 1 = punta de nariz, 61 & 291 = comisuras labiales
    if (meshOffsets.length >= 468) {
      final nose = meshOffsets[1];
      final m1 = meshOffsets[61];
      final m2 = meshOffsets[291];
      final imgLeftMouth = m1.dx <= m2.dx ? m1 : m2;
      final imgRightMouth = m1.dx <= m2.dx ? m2 : m1;
      return <Offset>[
        imgLeftEye,
        imgRightEye,
        nose,
        imgLeftMouth,
        imgRightMouth,
      ];
    }

    return <Offset>[imgLeftEye, imgRightEye];
  }
}
