import 'dart:typed_data';
import 'dart:ui';

/// Evaluación de calidad de frame previa a inferencia biométrica.
class FaceQualityReport {
  const FaceQualityReport({
    required this.passed,
    required this.faceWidthPx,
    required this.meanLuminance,
    required this.blurVariance,
    required this.specularGlareRatio,
    required this.yawDeg,
    required this.pitchDeg,
    required this.failureReasons,
  });

  final bool passed;
  final double faceWidthPx;
  final double meanLuminance;
  final double blurVariance;
  final double specularGlareRatio;
  final double yawDeg;
  final double pitchDeg;
  final List<String> failureReasons;

  String get summary => passed
      ? 'Calidad óptima'
      : (failureReasons.isEmpty ? 'Frame no óptimo' : failureReasons.first);
}

/// Medias RGB espaciales extraídas de las 3 sub-ROIs cutáneas (frente + mejillas) para rPPG POS.
class SkinRoiRgbSample {
  const SkinRoiRgbSample({
    required this.r,
    required this.g,
    required this.b,
    required this.pixelCount,
    required this.foreheadRect,
    required this.leftCheekRect,
    required this.rightCheekRect,
  });

  final double r;
  final double g;
  final double b;
  final int pixelCount;
  final Rect foreheadRect;
  final Rect leftCheekRect;
  final Rect rightCheekRect;
}

/// Resumen liviano de un rostro detectado (468 mesh + iris + 52 blendshapes + ROI rPPG).
class DetectedFaceFrame {
  const DetectedFaceFrame({
    required this.imageSize,
    required this.boundingBox,
    required this.confidence,
    required this.meshPoints,
    required this.leftEyeContour,
    required this.rightEyeContour,
    required this.upperLipContour,
    required this.lowerLipContour,
    required this.faceOvalContour,
    required this.fiveLandmarks,
    required this.leftIrisCenter,
    required this.rightIrisCenter,
    required this.yawDeg,
    required this.pitchDeg,
    required this.rollDeg,
    required this.blendshapes,
    required this.isFrontCamera,
    this.trackingId,
    this.quality,
    this.skinRoiSample,
    this.miniFasNetInput,
    this.mobileFaceNetInput,
  });

  final Size imageSize;
  final Rect boundingBox;
  final double confidence;
  final int? trackingId;
  final bool isFrontCamera;

  /// 468 puntos 2D en espacio de imagen (para renderizado opcional y geometría).
  final List<Offset> meshPoints;
  final List<Offset> leftEyeContour;
  final List<Offset> rightEyeContour;
  final List<Offset> upperLipContour;
  final List<Offset> lowerLipContour;
  final List<Offset> faceOvalContour;

  /// 5 puntos canónicos [ojoIzq, ojoDer, puntaNariz, comisuraIzq, comisuraDer].
  final List<Offset> fiveLandmarks;
  final Offset? leftIrisCenter;
  final Offset? rightIrisCenter;

  final double yawDeg;
  final double pitchDeg;
  final double rollDeg;

  /// Coeficientes MediaPipe Blendshape V2 relevantes (0..1).
  final Map<String, double> blendshapes;

  final FaceQualityReport? quality;
  final SkinRoiRgbSample? skinRoiSample;

  /// Tensor [1, 3, 80, 80] NCHW BGR 0..255 preparado en el Isolate (solo cuando se solicita).
  final Float32List? miniFasNetInput;

  /// Tensor [1, 112, 112, 3] NHWC RGB [-1, 1] alineado 5 puntos en el Isolate.
  final Float32List? mobileFaceNetInput;
}
