import 'dart:math' as math;
import 'dart:typed_data';
import 'dart:ui';

import '../../data/models/face_frame_analysis.dart';
import '../constants/model_constants.dart';

/// Imagen RGB compacta (3 bytes por píxel: R, G, B) lista para procesamiento en Isolate.
class RgbFrame {
  const RgbFrame({
    required this.width,
    required this.height,
    required this.bytes,
  });

  final int width;
  final int height;
  final Uint8List bytes;

  int pixelOffset(int x, int y) => (y * width + x) * 3;
}

/// Transformación de similitud 2D (escala + rotación + traslación) de destino -> origen:
/// srcX = a * dstX - b * dstY + tx
/// srcY = b * dstX + a * dstY + ty
class SimilarityTransform2D {
  const SimilarityTransform2D({
    required this.a,
    required this.b,
    required this.tx,
    required this.ty,
  });

  final double a;
  final double b;
  final double tx;
  final double ty;

  Offset apply(double x, double y) => Offset(a * x - b * y + tx, b * x + a * y + ty);
}

/// Utilidades puras de Computer Vision (ejecutables en Isolate y pruebas unitarias).
abstract final class ImagePreprocessing {
  /// Convierte planos YUV420 / NV21 de CameraX (Android) a RGB vertical rotado [rotationDeg].
  static RgbFrame convertYuv420ToRgb({
    required int width,
    required int height,
    required Uint8List yBytes,
    required int yRowStride,
    required Uint8List uBytes,
    required Uint8List vBytes,
    required int uvRowStride,
    required int uvPixelStride,
    required int rotationDeg,
  }) {
    final swapDims = rotationDeg == 90 || rotationDeg == 270;
    final outW = swapDims ? height : width;
    final outH = swapDims ? width : height;
    final out = Uint8List(outW * outH * 3);

    for (var y = 0; y < height; y++) {
      final yRowOffset = y * yRowStride;
      final uvRowOffset = (y >> 1) * uvRowStride;
      for (var x = 0; x < width; x++) {
        final yIndex = yRowOffset + x;
        final uvIndex = uvRowOffset + (x >> 1) * uvPixelStride;
        if (yIndex >= yBytes.length ||
            uvIndex >= uBytes.length ||
            uvIndex >= vBytes.length) {
          continue;
        }
        final yp = yBytes[yIndex];
        final up = uBytes[uvIndex] - 128;
        final vp = vBytes[uvIndex] - 128;

        // Conversión estándar BT.601 entero rápido
        var r = yp + ((1436 * vp) >> 10);
        var g = yp - ((352 * up + 731 * vp) >> 10);
        var b = yp + ((1815 * up) >> 10);

        if (r < 0) {
          r = 0;
        } else if (r > 255) {
          r = 255;
        }
        if (g < 0) {
          g = 0;
        } else if (g > 255) {
          g = 255;
        }
        if (b < 0) {
          b = 0;
        } else if (b > 255) {
          b = 255;
        }

        int dx;
        int dy;
        switch (rotationDeg) {
          case 90:
            dx = height - 1 - y;
            dy = x;
            break;
          case 180:
            dx = width - 1 - x;
            dy = height - 1 - y;
            break;
          case 270:
            dx = y;
            dy = width - 1 - x;
            break;
          default:
            dx = x;
            dy = y;
        }

        final dstIdx = (dy * outW + dx) * 3;
        out[dstIdx] = r;
        out[dstIdx + 1] = g;
        out[dstIdx + 2] = b;
      }
    }

    return RgbFrame(width: outW, height: outH, bytes: out);
  }

  /// Convierte un frame BGRA8888 (iOS) a RGB vertical rotado [rotationDeg].
  static RgbFrame convertBgra8888ToRgb({
    required int width,
    required int height,
    required Uint8List bgraBytes,
    required int bytesPerRow,
    required int rotationDeg,
  }) {
    final swapDims = rotationDeg == 90 || rotationDeg == 270;
    final outW = swapDims ? height : width;
    final outH = swapDims ? width : height;
    final out = Uint8List(outW * outH * 3);

    for (var y = 0; y < height; y++) {
      final rowOff = y * bytesPerRow;
      for (var x = 0; x < width; x++) {
        final srcOff = rowOff + x * 4;
        if (srcOff + 2 >= bgraBytes.length) continue;
        final b = bgraBytes[srcOff];
        final g = bgraBytes[srcOff + 1];
        final r = bgraBytes[srcOff + 2];

        int dx;
        int dy;
        switch (rotationDeg) {
          case 90:
            dx = height - 1 - y;
            dy = x;
            break;
          case 180:
            dx = width - 1 - x;
            dy = height - 1 - y;
            break;
          case 270:
            dx = y;
            dy = width - 1 - x;
            break;
          default:
            dx = x;
            dy = y;
        }

        final dstIdx = (dy * outW + dx) * 3;
        out[dstIdx] = r;
        out[dstIdx + 1] = g;
        out[dstIdx + 2] = b;
      }
    }

    return RgbFrame(width: outW, height: outH, bytes: out);
  }

  /// Calcula el recorte estilo Minivision `CropImage` con escala 2.7x alrededor del
  /// centro del rostro, acotando la escala si excede el frame y desplazando hacia adentro.
  static Rect computeMinivisionCropRect({
    required Rect faceBox,
    required int imageWidth,
    required int imageHeight,
    double scale = ModelConstants.antiSpoofCropScale,
  }) {
    final boxW = math.max(1.0, faceBox.width);
    final boxH = math.max(1.0, faceBox.height);
    final maxScale = math.min(
      (imageWidth - 1) / boxW,
      (imageHeight - 1) / boxH,
    );
    final effScale = math.min(scale, maxScale);
    final newW = boxW * effScale;
    final newH = boxH * effScale;

    final cx = faceBox.left + boxW * 0.5;
    final cy = faceBox.top + boxH * 0.5;

    var left = cx - newW * 0.5;
    var top = cy - newH * 0.5;
    var right = cx + newW * 0.5;
    var bottom = cy + newH * 0.5;

    if (left < 0) {
      right = math.min(imageWidth.toDouble(), right - left);
      left = 0;
    }
    if (top < 0) {
      bottom = math.min(imageHeight.toDouble(), bottom - top);
      top = 0;
    }
    if (right > imageWidth) {
      left = math.max(0.0, left - (right - imageWidth));
      right = imageWidth.toDouble();
    }
    if (bottom > imageHeight) {
      top = math.max(0.0, top - (bottom - imageHeight));
      bottom = imageHeight.toDouble();
    }

    return Rect.fromLTRB(
      left.clamp(0.0, imageWidth - 1.0),
      top.clamp(0.0, imageHeight - 1.0),
      right.clamp(left + 1.0, imageWidth.toDouble()),
      bottom.clamp(top + 1.0, imageHeight.toDouble()),
    );
  }

  /// Prepara el tensor de entrada para `MiniFASNetV2`:
  /// `[1, 3, 80, 80]` float32 en layout **NCHW**, orden **BGR**, valores crudos **0..255**.
  static Float32List prepareMiniFasNetTensor({
    required RgbFrame frame,
    required Rect faceBox,
    int targetSize = ModelConstants.antiSpoofInputSize,
    double scale = ModelConstants.antiSpoofCropScale,
  }) {
    final crop = computeMinivisionCropRect(
      faceBox: faceBox,
      imageWidth: frame.width,
      imageHeight: frame.height,
      scale: scale,
    );
    final planeSize = targetSize * targetSize;
    final tensor = Float32List(3 * planeSize);
    final cropW = crop.width;
    final cropH = crop.height;

    for (var y = 0; y < targetSize; y++) {
      final srcY = crop.top + ((y + 0.5) / targetSize) * cropH - 0.5;
      for (var x = 0; x < targetSize; x++) {
        final srcX = crop.left + ((x + 0.5) / targetSize) * cropW - 0.5;
        final rgb = _sampleBilinearRgb(frame, srcX, srcY);
        final idx = y * targetSize + x;
        // NCHW BGR crudo 0..255 (exacto según model card Silent-Face-Anti-Spoofing-LiteRT)
        tensor[idx] = rgb.$3; // B
        tensor[planeSize + idx] = rgb.$2; // G
        tensor[2 * planeSize + idx] = rgb.$1; // R
      }
    }
    return tensor;
  }

  /// Estima la transformación de similitud 2D (Umeyama/Procrustes) desde las
  /// coordenadas destino ArcFace 112x112 hacia los landmarks detectados en la imagen.
  static SimilarityTransform2D estimateSimilarityTransform({
    required List<Offset> srcLandmarks,
    List<List<double>> dstReference = ModelConstants.arcFaceReference5Points,
  }) {
    final count = math.min(srcLandmarks.length, dstReference.length);
    if (count < 2) {
      throw ArgumentError('Se requieren al menos 2 landmarks para alineación facial.');
    }

    // Queremos mapear dst (112x112) -> src (imagen original) para remuestreo inverso limpio.
    var dstMeanX = 0.0;
    var dstMeanY = 0.0;
    var srcMeanX = 0.0;
    var srcMeanY = 0.0;
    for (var i = 0; i < count; i++) {
      dstMeanX += dstReference[i][0];
      dstMeanY += dstReference[i][1];
      srcMeanX += srcLandmarks[i].dx;
      srcMeanY += srcLandmarks[i].dy;
    }
    dstMeanX /= count;
    dstMeanY /= count;
    srcMeanX /= count;
    srcMeanY /= count;

    var denom = 0.0;
    var sumA = 0.0;
    var sumB = 0.0;
    for (var i = 0; i < count; i++) {
      final dx = dstReference[i][0] - dstMeanX;
      final dy = dstReference[i][1] - dstMeanY;
      final sx = srcLandmarks[i].dx - srcMeanX;
      final sy = srcLandmarks[i].dy - srcMeanY;
      denom += dx * dx + dy * dy;
      sumA += dx * sx + dy * sy;
      sumB += dx * sy - dy * sx;
    }

    if (denom <= 1e-9) {
      return SimilarityTransform2D(a: 1, b: 0, tx: srcMeanX - dstMeanX, ty: srcMeanY - dstMeanY);
    }

    final a = sumA / denom;
    final b = sumB / denom;
    final tx = srcMeanX - (a * dstMeanX - b * dstMeanY);
    final ty = srcMeanY - (b * dstMeanX + a * dstMeanY);
    return SimilarityTransform2D(a: a, b: b, tx: tx, ty: ty);
  }

  /// Alinea el rostro a 112x112 usando transformación afín de 5 puntos ArcFace
  /// (o recorte normalizado si faltan landmarks) y empaqueta el tensor NHWC RGB [-1, 1]
  /// listo para `MobileFaceNet`.
  static Float32List prepareMobileFaceNetTensor({
    required RgbFrame frame,
    required Rect faceBox,
    List<Offset> fiveLandmarks = const <Offset>[],
    int targetSize = ModelConstants.faceEmbedInputSize,
  }) {
    final tensor = Float32List(targetSize * targetSize * 3);
    final hasLandmarks = fiveLandmarks.length >= 2;
    final transform = hasLandmarks
        ? estimateSimilarityTransform(srcLandmarks: fiveLandmarks)
        : null;

    var outIdx = 0;
    for (var y = 0; y < targetSize; y++) {
      for (var x = 0; x < targetSize; x++) {
        double srcX;
        double srcY;
        if (transform != null) {
          final p = transform.apply(x.toDouble(), y.toDouble());
          srcX = p.dx;
          srcY = p.dy;
        } else {
          srcX = faceBox.left + ((x + 0.5) / targetSize) * faceBox.width - 0.5;
          srcY = faceBox.top + ((y + 0.5) / targetSize) * faceBox.height - 0.5;
        }
        final rgb = _sampleBilinearRgb(frame, srcX, srcY);
        // Normalización estándar MobileFaceNet / ArcFace: (pixel - 127.5) / 128.0
        tensor[outIdx++] = (rgb.$1 - 127.5) / 128.0;
        tensor[outIdx++] = (rgb.$2 - 127.5) / 128.0;
        tensor[outIdx++] = (rgb.$3 - 127.5) / 128.0;
      }
    }
    return tensor;
  }

  /// Quality Gate previo a biometría: verifica tamaño, pose, iluminación, nitidez (Laplaciano)
  /// y razón de reflejo especular (útil contra pantallas OLED de alta luminosidad).
  static FaceQualityReport evaluateFaceQuality({
    required RgbFrame frame,
    required Rect faceBox,
    required double yawDeg,
    required double pitchDeg,
  }) {
    final failures = <String>[];
    final clamped = Rect.fromLTRB(
      faceBox.left.clamp(0.0, frame.width - 1.0),
      faceBox.top.clamp(0.0, frame.height - 1.0),
      faceBox.right.clamp(1.0, frame.width.toDouble()),
      faceBox.bottom.clamp(1.0, frame.height.toDouble()),
    );

    final faceW = clamped.width;
    if (faceW < ModelConstants.minFaceWidthPx) {
      failures.add('Acércate un poco más al lente');
    }
    if (yawDeg.abs() > ModelConstants.maxEnrollmentYawDeg) {
      failures.add('Mira de frente (giro lateral ${yawDeg.abs().toStringAsFixed(0)}°)');
    }
    if (pitchDeg.abs() > ModelConstants.maxEnrollmentPitchDeg) {
      failures.add('Centra la inclinación vertical (${pitchDeg.abs().toStringAsFixed(0)}°)');
    }

    // Muestrear grilla 48x48 sobre el rostro para luminancia, blur Laplaciano y reflejos
    const grid = 48;
    final gray = Float32List(grid * grid);
    var sumLum = 0.0;
    var specularCount = 0;

    for (var gy = 0; gy < grid; gy++) {
      final sy = (clamped.top + ((gy + 0.5) / grid) * clamped.height)
          .round()
          .clamp(0, frame.height - 1);
      for (var gx = 0; gx < grid; gx++) {
        final sx = (clamped.left + ((gx + 0.5) / grid) * clamped.width)
            .round()
            .clamp(0, frame.width - 1);
        final off = (sy * frame.width + sx) * 3;
        final r = frame.bytes[off].toDouble();
        final g = frame.bytes[off + 1].toDouble();
        final b = frame.bytes[off + 2].toDouble();
        final lum = 0.299 * r + 0.587 * g + 0.114 * b;
        gray[gy * grid + gx] = lum;
        sumLum += lum;
        if (r > 246 && g > 246 && b > 246) {
          specularCount++;
        }
      }
    }

    final totalPx = grid * grid;
    final meanLum = sumLum / totalPx;
    final specularRatio = specularCount / totalPx;

    // Varianza del operador Laplaciano 4-vecinos (indicador rápido de nitidez/enfoque)
    var lapSum = 0.0;
    var lapSqSum = 0.0;
    var lapCount = 0;
    for (var y = 1; y < grid - 1; y++) {
      for (var x = 1; x < grid - 1; x++) {
        final c = gray[y * grid + x];
        final lap = gray[(y - 1) * grid + x] +
            gray[(y + 1) * grid + x] +
            gray[y * grid + (x - 1)] +
            gray[y * grid + (x + 1)] -
            4.0 * c;
        lapSum += lap;
        lapSqSum += lap * lap;
        lapCount++;
      }
    }
    final lapMean = lapCount > 0 ? lapSum / lapCount : 0.0;
    final blurVar = lapCount > 0 ? (lapSqSum / lapCount) - (lapMean * lapMean) : 0.0;

    if (meanLum < ModelConstants.minMeanLuminance) {
      failures.add('Poca iluminación en el rostro');
    } else if (meanLum > ModelConstants.maxMeanLuminance) {
      failures.add('Exceso de luz / sobreexposición');
    }
    if (blurVar < ModelConstants.minBlurLaplacianVariance) {
      failures.add('Imagen borrosa o en movimiento');
    }

    return FaceQualityReport(
      passed: failures.isEmpty,
      faceWidthPx: faceW,
      meanLuminance: meanLum,
      blurVariance: blurVar,
      specularGlareRatio: specularRatio,
      yawDeg: yawDeg,
      pitchDeg: pitchDeg,
      failureReasons: failures,
    );
  }

  /// Extrae medias espaciales RGB sobre 3 sub-ROIs cutáneas (frente + ambas mejillas)
  /// filtrando píxeles no cutáneos (gafas/cabello/fondo) en espacio YCbCr para rPPG POS.
  static SkinRoiRgbSample extractSkinRoiRgb({
    required RgbFrame frame,
    required Rect faceBox,
  }) {
    final fw = faceBox.width;
    final fh = faceBox.height;

    final forehead = _clampRect(
      Rect.fromLTWH(
        faceBox.left + fw * 0.26,
        faceBox.top + fh * 0.08,
        fw * 0.48,
        fh * 0.16,
      ),
      frame.width,
      frame.height,
    );
    final leftCheek = _clampRect(
      Rect.fromLTWH(
        faceBox.left + fw * 0.14,
        faceBox.top + fh * 0.50,
        fw * 0.24,
        fh * 0.20,
      ),
      frame.width,
      frame.height,
    );
    final rightCheek = _clampRect(
      Rect.fromLTWH(
        faceBox.left + fw * 0.62,
        faceBox.top + fh * 0.50,
        fw * 0.24,
        fh * 0.20,
      ),
      frame.width,
      frame.height,
    );

    var sumR = 0.0;
    var sumG = 0.0;
    var sumB = 0.0;
    var skinCount = 0;

    var fallbackR = 0.0;
    var fallbackG = 0.0;
    var fallbackB = 0.0;
    var fallbackCount = 0;

    void accumulate(Rect roi) {
      final x0 = roi.left.floor().clamp(0, frame.width - 1);
      final x1 = roi.right.ceil().clamp(x0 + 1, frame.width);
      final y0 = roi.top.floor().clamp(0, frame.height - 1);
      final y1 = roi.bottom.ceil().clamp(y0 + 1, frame.height);
      // Submuestreo paso 2 para máxima velocidad en Isolate manteniendo miles de píxeles
      for (var y = y0; y < y1; y += 2) {
        final row = y * frame.width;
        for (var x = x0; x < x1; x += 2) {
          final off = (row + x) * 3;
          final r = frame.bytes[off].toDouble();
          final g = frame.bytes[off + 1].toDouble();
          final b = frame.bytes[off + 2].toDouble();

          fallbackR += r;
          fallbackG += g;
          fallbackB += b;
          fallbackCount++;

          // Filtro suave YCbCr para descartar cabello/sombras/reflejos saturados
          final cb = 128.0 - 0.168736 * r - 0.331264 * g + 0.5 * b;
          final cr = 128.0 + 0.5 * r - 0.418688 * g - 0.081312 * b;
          if (cb >= 75 && cb <= 135 && cr >= 130 && cr <= 180) {
            sumR += r;
            sumG += g;
            sumB += b;
            skinCount++;
          }
        }
      }
    }

    accumulate(forehead);
    accumulate(leftCheek);
    accumulate(rightCheek);

    if (skinCount >= 32) {
      return SkinRoiRgbSample(
        r: sumR / skinCount,
        g: sumG / skinCount,
        b: sumB / skinCount,
        pixelCount: skinCount,
        foreheadRect: forehead,
        leftCheekRect: leftCheek,
        rightCheekRect: rightCheek,
      );
    }

    final denom = math.max(1, fallbackCount);
    return SkinRoiRgbSample(
      r: fallbackR / denom,
      g: fallbackG / denom,
      b: fallbackB / denom,
      pixelCount: fallbackCount,
      foreheadRect: forehead,
      leftCheekRect: leftCheek,
      rightCheekRect: rightCheek,
    );
  }

  /// Versión rápida directa sobre planos YUV420/BGRA sin convertir todo el frame
  /// (evita ~921k conversiones y 2.76 MB por cuadro cuando no se requieren tensores biométricos).
  static FaceQualityReport evaluateFaceQualityFromPlanes({
    required int rawWidth,
    required int rawHeight,
    required int rotationDeg,
    required bool isBgra,
    required List<Uint8List> planes,
    required List<int> rowStrides,
    required List<int> pixelStrides,
    required Rect faceBox,
    required double yawDeg,
    required double pitchDeg,
  }) {
    final swapDims = rotationDeg == 90 || rotationDeg == 270;
    final outW = swapDims ? rawHeight : rawWidth;
    final outH = swapDims ? rawWidth : rawHeight;

    final failures = <String>[];
    final clamped = Rect.fromLTRB(
      faceBox.left.clamp(0.0, outW - 1.0),
      faceBox.top.clamp(0.0, outH - 1.0),
      faceBox.right.clamp(1.0, outW.toDouble()),
      faceBox.bottom.clamp(1.0, outH.toDouble()),
    );

    final faceW = clamped.width;
    if (faceW < ModelConstants.minFaceWidthPx) {
      failures.add('Acércate un poco más al lente');
    }
    if (yawDeg.abs() > ModelConstants.maxEnrollmentYawDeg) {
      failures.add('Mira de frente (giro lateral ${yawDeg.abs().toStringAsFixed(0)}°)');
    }
    if (pitchDeg.abs() > ModelConstants.maxEnrollmentPitchDeg) {
      failures.add('Centra la inclinación vertical (${pitchDeg.abs().toStringAsFixed(0)}°)');
    }

    const grid = 48;
    final gray = Float32List(grid * grid);
    var sumLum = 0.0;
    var specularCount = 0;

    for (var gy = 0; gy < grid; gy++) {
      final sy = (clamped.top + ((gy + 0.5) / grid) * clamped.height)
          .round()
          .clamp(0, outH - 1);
      for (var gx = 0; gx < grid; gx++) {
        final sx = (clamped.left + ((gx + 0.5) / grid) * clamped.width)
            .round()
            .clamp(0, outW - 1);
        final rgb = _sampleRotatedPlanesRgb(
          dx: sx,
          dy: sy,
          rawWidth: rawWidth,
          rawHeight: rawHeight,
          rotationDeg: rotationDeg,
          isBgra: isBgra,
          planes: planes,
          rowStrides: rowStrides,
          pixelStrides: pixelStrides,
        );
        final r = rgb.$1.toDouble();
        final g = rgb.$2.toDouble();
        final b = rgb.$3.toDouble();
        final lum = 0.299 * r + 0.587 * g + 0.114 * b;
        gray[gy * grid + gx] = lum;
        sumLum += lum;
        if (r > 246 && g > 246 && b > 246) {
          specularCount++;
        }
      }
    }

    final totalPx = grid * grid;
    final meanLum = sumLum / totalPx;
    final specularRatio = specularCount / totalPx;

    var lapSum = 0.0;
    var lapSqSum = 0.0;
    var lapCount = 0;
    for (var y = 1; y < grid - 1; y++) {
      for (var x = 1; x < grid - 1; x++) {
        final c = gray[y * grid + x];
        final lap = gray[(y - 1) * grid + x] +
            gray[(y + 1) * grid + x] +
            gray[y * grid + (x - 1)] +
            gray[y * grid + (x + 1)] -
            4.0 * c;
        lapSum += lap;
        lapSqSum += lap * lap;
        lapCount++;
      }
    }
    final lapMean = lapCount > 0 ? lapSum / lapCount : 0.0;
    final blurVar = lapCount > 0 ? (lapSqSum / lapCount) - (lapMean * lapMean) : 0.0;

    if (meanLum < ModelConstants.minMeanLuminance) {
      failures.add('Poca iluminación en el rostro');
    } else if (meanLum > ModelConstants.maxMeanLuminance) {
      failures.add('Exceso de luz / sobreexposición');
    }
    if (blurVar < ModelConstants.minBlurLaplacianVariance) {
      failures.add('Imagen borrosa o en movimiento');
    }

    return FaceQualityReport(
      passed: failures.isEmpty,
      faceWidthPx: faceW,
      meanLuminance: meanLum,
      blurVariance: blurVar,
      specularGlareRatio: specularRatio,
      yawDeg: yawDeg,
      pitchDeg: pitchDeg,
      failureReasons: failures,
    );
  }

  /// Extrae medias espaciales RGB de frente y mejillas para rPPG POS directamente
  /// desde planos YUV420/BGRA rotados sin materializar la imagen RGB completa (~90× menos píxeles).
  static SkinRoiRgbSample extractSkinRoiRgbFromPlanes({
    required int rawWidth,
    required int rawHeight,
    required int rotationDeg,
    required bool isBgra,
    required List<Uint8List> planes,
    required List<int> rowStrides,
    required List<int> pixelStrides,
    required Rect faceBox,
  }) {
    final swapDims = rotationDeg == 90 || rotationDeg == 270;
    final outW = swapDims ? rawHeight : rawWidth;
    final outH = swapDims ? rawWidth : rawHeight;
    final fw = faceBox.width;
    final fh = faceBox.height;

    final forehead = _clampRect(
      Rect.fromLTWH(
        faceBox.left + fw * 0.26,
        faceBox.top + fh * 0.08,
        fw * 0.48,
        fh * 0.16,
      ),
      outW,
      outH,
    );
    final leftCheek = _clampRect(
      Rect.fromLTWH(
        faceBox.left + fw * 0.14,
        faceBox.top + fh * 0.50,
        fw * 0.24,
        fh * 0.20,
      ),
      outW,
      outH,
    );
    final rightCheek = _clampRect(
      Rect.fromLTWH(
        faceBox.left + fw * 0.62,
        faceBox.top + fh * 0.50,
        fw * 0.24,
        fh * 0.20,
      ),
      outW,
      outH,
    );

    var sumR = 0.0;
    var sumG = 0.0;
    var sumB = 0.0;
    var skinCount = 0;

    var fallbackR = 0.0;
    var fallbackG = 0.0;
    var fallbackB = 0.0;
    var fallbackCount = 0;

    void accumulate(Rect roi) {
      final x0 = roi.left.floor().clamp(0, outW - 1);
      final x1 = roi.right.ceil().clamp(x0 + 1, outW);
      final y0 = roi.top.floor().clamp(0, outH - 1);
      final y1 = roi.bottom.ceil().clamp(y0 + 1, outH);
      for (var y = y0; y < y1; y += 2) {
        for (var x = x0; x < x1; x += 2) {
          final rgb = _sampleRotatedPlanesRgb(
            dx: x,
            dy: y,
            rawWidth: rawWidth,
            rawHeight: rawHeight,
            rotationDeg: rotationDeg,
            isBgra: isBgra,
            planes: planes,
            rowStrides: rowStrides,
            pixelStrides: pixelStrides,
          );
          final r = rgb.$1.toDouble();
          final g = rgb.$2.toDouble();
          final b = rgb.$3.toDouble();

          fallbackR += r;
          fallbackG += g;
          fallbackB += b;
          fallbackCount++;

          final cb = 128.0 - 0.168736 * r - 0.331264 * g + 0.5 * b;
          final cr = 128.0 + 0.5 * r - 0.418688 * g - 0.081312 * b;
          if (cb >= 75 && cb <= 135 && cr >= 130 && cr <= 180) {
            sumR += r;
            sumG += g;
            sumB += b;
            skinCount++;
          }
        }
      }
    }

    accumulate(forehead);
    accumulate(leftCheek);
    accumulate(rightCheek);

    if (skinCount >= 32) {
      return SkinRoiRgbSample(
        r: sumR / skinCount,
        g: sumG / skinCount,
        b: sumB / skinCount,
        pixelCount: skinCount,
        foreheadRect: forehead,
        leftCheekRect: leftCheek,
        rightCheekRect: rightCheek,
      );
    }

    final denom = math.max(1, fallbackCount);
    return SkinRoiRgbSample(
      r: fallbackR / denom,
      g: fallbackG / denom,
      b: fallbackB / denom,
      pixelCount: fallbackCount,
      foreheadRect: forehead,
      leftCheekRect: leftCheek,
      rightCheekRect: rightCheek,
    );
  }

  /// Muestrea un píxel RGB en coordenadas verticales rotadas `(dx, dy)` leyendo
  /// directamente la posición inversa en los planos YUV420 o BGRA originales.
  static (int, int, int) _sampleRotatedPlanesRgb({
    required int dx,
    required int dy,
    required int rawWidth,
    required int rawHeight,
    required int rotationDeg,
    required bool isBgra,
    required List<Uint8List> planes,
    required List<int> rowStrides,
    required List<int> pixelStrides,
  }) {
    int srcX;
    int srcY;
    switch (rotationDeg) {
      case 90:
        srcX = dy;
        srcY = rawHeight - 1 - dx;
        break;
      case 180:
        srcX = rawWidth - 1 - dx;
        srcY = rawHeight - 1 - dy;
        break;
      case 270:
        srcX = rawWidth - 1 - dy;
        srcY = dx;
        break;
      default:
        srcX = dx;
        srcY = dy;
    }

    if (srcX < 0) {
      srcX = 0;
    } else if (srcX >= rawWidth) {
      srcX = rawWidth - 1;
    }
    if (srcY < 0) {
      srcY = 0;
    } else if (srcY >= rawHeight) {
      srcY = rawHeight - 1;
    }

    if (isBgra || planes.length == 1) {
      final bgra = planes[0];
      final off = srcY * rowStrides[0] + srcX * 4;
      if (off + 2 >= bgra.length) return (0, 0, 0);
      return (bgra[off + 2], bgra[off + 1], bgra[off]);
    }

    final yBytes = planes[0];
    final uBytes = planes[1];
    final vBytes = planes.length >= 3 ? planes[2] : planes[1];
    final yRowStride = rowStrides[0];
    final uvRowStride = rowStrides.length > 1 ? rowStrides[1] : rawWidth;
    final uvPixelStride = pixelStrides.length > 1 ? pixelStrides[1] : 1;

    final yIndex = srcY * yRowStride + srcX;
    final uvIndex = (srcY >> 1) * uvRowStride + (srcX >> 1) * uvPixelStride;
    if (yIndex >= yBytes.length ||
        uvIndex >= uBytes.length ||
        uvIndex >= vBytes.length) {
      return (0, 0, 0);
    }

    final yp = yBytes[yIndex];
    final up = uBytes[uvIndex] - 128;
    final vp = vBytes[uvIndex] - 128;

    var r = yp + ((1436 * vp) >> 10);
    var g = yp - ((352 * up + 731 * vp) >> 10);
    var b = yp + ((1815 * up) >> 10);

    if (r < 0) {
      r = 0;
    } else if (r > 255) {
      r = 255;
    }
    if (g < 0) {
      g = 0;
    } else if (g > 255) {
      g = 255;
    }
    if (b < 0) {
      b = 0;
    } else if (b > 255) {
      b = 255;
    }
    return (r, g, b);
  }

  static Rect _clampRect(Rect r, int w, int h) {
    final left = r.left.clamp(0.0, (w - 2).toDouble());
    final top = r.top.clamp(0.0, (h - 2).toDouble());
    final right = r.right.clamp(left + 1.0, w.toDouble());
    final bottom = r.bottom.clamp(top + 1.0, h.toDouble());
    return Rect.fromLTRB(left, top, right, bottom);
  }

  static (double, double, double) _sampleBilinearRgb(
    RgbFrame frame,
    double x,
    double y,
  ) {
    final clampedX = x.clamp(0.0, (frame.width - 1).toDouble());
    final clampedY = y.clamp(0.0, (frame.height - 1).toDouble());
    final x0 = clampedX.floor();
    final y0 = clampedY.floor();
    final x1 = math.min(x0 + 1, frame.width - 1);
    final y1 = math.min(y0 + 1, frame.height - 1);
    final fx = clampedX - x0;
    final fy = clampedY - y0;

    final o00 = (y0 * frame.width + x0) * 3;
    final o10 = (y0 * frame.width + x1) * 3;
    final o01 = (y1 * frame.width + x0) * 3;
    final o11 = (y1 * frame.width + x1) * 3;

    final w00 = (1.0 - fx) * (1.0 - fy);
    final w10 = fx * (1.0 - fy);
    final w01 = (1.0 - fx) * fy;
    final w11 = fx * fy;

    final b = frame.bytes;
    final r = b[o00] * w00 + b[o10] * w10 + b[o01] * w01 + b[o11] * w11;
    final g = b[o00 + 1] * w00 + b[o10 + 1] * w10 + b[o01 + 1] * w01 + b[o11 + 1] * w11;
    final bl = b[o00 + 2] * w00 + b[o10 + 2] * w10 + b[o01 + 2] * w01 + b[o11 + 2] * w11;
    return (r, g, bl);
  }
}
