import 'dart:math' as math;
import 'dart:typed_data';
import 'dart:ui';

import 'package:flutter_test/flutter_test.dart';
import 'package:ia_cam/core/constants/model_constants.dart';
import 'package:ia_cam/core/utils/image_preprocessing.dart';

void main() {
  group('ImagePreprocessing', () {
    test('computeMinivisionCropRect aplica escala 2.7x y acota dentro de límites', () {
      const box = Rect.fromLTWH(200, 150, 100, 100);
      final crop = ImagePreprocessing.computeMinivisionCropRect(
        faceBox: box,
        imageWidth: 640,
        imageHeight: 480,
      );
      expect(crop.width, closeTo(270.0, 1e-3));
      expect(crop.height, closeTo(270.0, 1e-3));
      expect(crop.left, greaterThanOrEqualTo(0));
      expect(crop.right, lessThanOrEqualTo(640));

      // Caso pegado al borde izquierdo: debe desplazarse hacia adentro sin salirse
      const edgeBox = Rect.fromLTWH(5, 5, 100, 100);
      final edgeCrop = ImagePreprocessing.computeMinivisionCropRect(
        faceBox: edgeBox,
        imageWidth: 640,
        imageHeight: 480,
      );
      expect(edgeCrop.left, greaterThanOrEqualTo(0));
      expect(edgeCrop.top, greaterThanOrEqualTo(0));
      expect(edgeCrop.right, lessThanOrEqualTo(640));
    });

    test('prepareMiniFasNetTensor empaqueta [1,3,80,80] NCHW en orden BGR crudo 0..255', () {
      const w = 160;
      const h = 160;
      final bytes = Uint8List(w * h * 3);
      for (var i = 0; i < w * h; i++) {
        bytes[i * 3] = 210; // R
        bytes[i * 3 + 1] = 120; // G
        bytes[i * 3 + 2] = 45; // B
      }
      final frame = RgbFrame(width: w, height: h, bytes: bytes);
      final tensor = ImagePreprocessing.prepareMiniFasNetTensor(
        frame: frame,
        faceBox: const Rect.fromLTWH(40, 40, 80, 80),
      );

      const plane = 80 * 80;
      expect(tensor.length, 3 * plane);
      // Plano 0 = B (45), Plano 1 = G (120), Plano 2 = R (210)
      expect(tensor[0], closeTo(45.0, 1e-3));
      expect(tensor[plane], closeTo(120.0, 1e-3));
      expect(tensor[2 * plane], closeTo(210.0, 1e-3));
    });

    test('estimateSimilarityTransform recupera exactamente rotación+escala+traslación de 5 puntos ArcFace', () {
      const scale = 2.2;
      const angleRad = 0.25; // ~14.3°
      final cosA = math.cos(angleRad);
      final sinA = math.sin(angleRad);
      const tx = 140.0;
      const ty = 95.0;

      // Generar landmarks sintéticos aplicando la transformación directa sobre la plantilla ArcFace
      final srcPts = <Offset>[
        for (final ref in ModelConstants.arcFaceReference5Points)
          Offset(
            scale * (cosA * ref[0] - sinA * ref[1]) + tx,
            scale * (sinA * ref[0] + cosA * ref[1]) + ty,
          ),
      ];

      final est = ImagePreprocessing.estimateSimilarityTransform(
        srcLandmarks: srcPts,
      );

      for (var i = 0; i < srcPts.length; i++) {
        final ref = ModelConstants.arcFaceReference5Points[i];
        final mapped = est.apply(ref[0], ref[1]);
        expect(mapped.dx, closeTo(srcPts[i].dx, 1e-4));
        expect(mapped.dy, closeTo(srcPts[i].dy, 1e-4));
      }
    });

    test('prepareMobileFaceNetTensor normaliza a rango [-1, 1] NHWC RGB', () {
      const w = 120;
      const h = 120;
      final bytes = Uint8List(w * h * 3);
      for (var i = 0; i < w * h; i++) {
        bytes[i * 3] = 255; // R -> ~ +0.996
        bytes[i * 3 + 1] = 128; // G -> ~ +0.004
        bytes[i * 3 + 2] = 0; // B -> ~ -0.996
      }
      final frame = RgbFrame(width: w, height: h, bytes: bytes);
      final tensor = ImagePreprocessing.prepareMobileFaceNetTensor(
        frame: frame,
        faceBox: const Rect.fromLTWH(4, 4, 112, 112),
      );
      expect(tensor.length, 112 * 112 * 3);
      expect(tensor[0], closeTo((255 - 127.5) / 128.0, 1e-3));
      expect(tensor[1], closeTo((128 - 127.5) / 128.0, 1e-3));
      expect(tensor[2], closeTo((0 - 127.5) / 128.0, 1e-3));
    });

    test('evaluateFaceQuality rechaza rostro borroso o con ángulo extremo y aprueba rostro nítido', () {
      const w = 240;
      const h = 240;

      // Frame plano (sin textura -> blurVariance = 0)
      final flat = Uint8List.fromList(List<int>.filled(w * h * 3, 128));
      final bad = ImagePreprocessing.evaluateFaceQuality(
        frame: RgbFrame(width: w, height: h, bytes: flat),
        faceBox: const Rect.fromLTWH(40, 40, 150, 150),
        yawDeg: 32,
        pitchDeg: 0,
      );
      expect(bad.passed, isFalse);
      expect(bad.failureReasons.length, greaterThanOrEqualTo(2));

      // Frame con textura nítida tipo ajedrez de luminancia media (~130)
      final sharp = Uint8List(w * h * 3);
      for (var y = 0; y < h; y++) {
        for (var x = 0; x < w; x++) {
          final v = ((x ~/ 4) + (y ~/ 4)).isEven ? 175 : 95;
          final off = (y * w + x) * 3;
          sharp[off] = v;
          sharp[off + 1] = v;
          sharp[off + 2] = v;
        }
      }
      final good = ImagePreprocessing.evaluateFaceQuality(
        frame: RgbFrame(width: w, height: h, bytes: sharp),
        faceBox: const Rect.fromLTWH(40, 40, 150, 150),
        yawDeg: 4,
        pitchDeg: -3,
      );
      expect(good.passed, isTrue);
      expect(good.blurVariance, greaterThan(ModelConstants.minBlurLaplacianVariance));
    });

    test('evaluateFaceQualityFromPlanes y extractSkinRoiRgbFromPlanes coinciden exactamente con conversión YUV420 completa en 0°/90°/180°/270°', () {
      const rawW = 96;
      const rawH = 64;
      final yPlane = Uint8List(rawW * rawH);
      final uPlane = Uint8List((rawW ~/ 2) * (rawH ~/ 2));
      final vPlane = Uint8List((rawW ~/ 2) * (rawH ~/ 2));

      // Gradiente espacial tipo piel con textura para validar inversión de coordenadas
      for (var y = 0; y < rawH; y++) {
        for (var x = 0; x < rawW; x++) {
          yPlane[y * rawW + x] = (120 + ((x * 3 + y * 5) % 60)).clamp(0, 255);
        }
      }
      for (var cy = 0; cy < rawH ~/ 2; cy++) {
        for (var cx = 0; cx < rawW ~/ 2; cx++) {
          final idx = cy * (rawW ~/ 2) + cx;
          uPlane[idx] = (102 + (cx % 12)).clamp(0, 255);
          vPlane[idx] = (146 + (cy % 14)).clamp(0, 255);
        }
      }

      for (final rot in const <int>[0, 90, 180, 270]) {
        final fullRgb = ImagePreprocessing.convertYuv420ToRgb(
          width: rawW,
          height: rawH,
          yBytes: yPlane,
          yRowStride: rawW,
          uBytes: uPlane,
          vBytes: vPlane,
          uvRowStride: rawW ~/ 2,
          uvPixelStride: 1,
          rotationDeg: rot,
        );
        final faceBox = Rect.fromLTWH(
          fullRgb.width * 0.2,
          fullRgb.height * 0.15,
          fullRgb.width * 0.6,
          fullRgb.height * 0.7,
        );

        final fullQuality = ImagePreprocessing.evaluateFaceQuality(
          frame: fullRgb,
          faceBox: faceBox,
          yawDeg: 3.0,
          pitchDeg: -2.0,
        );
        final fastQuality = ImagePreprocessing.evaluateFaceQualityFromPlanes(
          rawWidth: rawW,
          rawHeight: rawH,
          rotationDeg: rot,
          isBgra: false,
          planes: <Uint8List>[yPlane, uPlane, vPlane],
          rowStrides: <int>[rawW, rawW ~/ 2, rawW ~/ 2],
          pixelStrides: const <int>[1, 1, 1],
          faceBox: faceBox,
          yawDeg: 3.0,
          pitchDeg: -2.0,
        );

        expect(fastQuality.meanLuminance, closeTo(fullQuality.meanLuminance, 1e-6));
        expect(fastQuality.blurVariance, closeTo(fullQuality.blurVariance, 1e-5));
        expect(
          fastQuality.specularGlareRatio,
          closeTo(fullQuality.specularGlareRatio, 1e-6),
        );

        final fullSkin = ImagePreprocessing.extractSkinRoiRgb(
          frame: fullRgb,
          faceBox: faceBox,
        );
        final fastSkin = ImagePreprocessing.extractSkinRoiRgbFromPlanes(
          rawWidth: rawW,
          rawHeight: rawH,
          rotationDeg: rot,
          isBgra: false,
          planes: <Uint8List>[yPlane, uPlane, vPlane],
          rowStrides: <int>[rawW, rawW ~/ 2, rawW ~/ 2],
          pixelStrides: const <int>[1, 1, 1],
          faceBox: faceBox,
        );

        expect(fastSkin.pixelCount, fullSkin.pixelCount);
        expect(fastSkin.r, closeTo(fullSkin.r, 1e-6));
        expect(fastSkin.g, closeTo(fullSkin.g, 1e-6));
        expect(fastSkin.b, closeTo(fullSkin.b, 1e-6));
        expect(fastSkin.foreheadRect, fullSkin.foreheadRect);
      }
    });
  });
}
