import 'dart:async';
import 'dart:isolate';
import 'dart:typed_data';
import 'dart:ui';

import '../../data/models/face_frame_analysis.dart';
import 'image_preprocessing.dart';

/// Solicitud serializable enviada al [VisionWorkerIsolate] sin bloquear el UI thread.
class VisionFrameRequest {
  const VisionFrameRequest({
    required this.width,
    required this.height,
    required this.rotationDeg,
    required this.isBgra,
    required this.planes,
    required this.rowStrides,
    required this.pixelStrides,
    required this.faceBox,
    required this.fiveLandmarks,
    required this.yawDeg,
    required this.pitchDeg,
    required this.extractBiometricTensors,
  });

  final int width;
  final int height;
  final int rotationDeg;
  final bool isBgra;
  final List<Uint8List> planes;
  final List<int> rowStrides;
  final List<int> pixelStrides;
  final Rect faceBox;
  final List<Offset> fiveLandmarks;
  final double yawDeg;
  final double pitchDeg;
  final bool extractBiometricTensors;
}

/// Resultado procesado fuera del hilo principal por [VisionWorkerIsolate].
class VisionFrameResult {
  const VisionFrameResult({
    required this.quality,
    required this.skinRoi,
    this.miniFasNetInput,
    this.mobileFaceNetInput,
  });

  final FaceQualityReport quality;
  final SkinRoiRgbSample skinRoi;
  final Float32List? miniFasNetInput;
  final Float32List? mobileFaceNetInput;
}

/// Worker Isolate persistente con backpressure (descarta frames si está ocupado)
/// para mantener la interfaz fluida a 30-120 FPS en Galaxy S25 Ultra.
class VisionWorkerIsolate {
  Isolate? _isolate;
  SendPort? _workerPort;
  ReceivePort? _mainPort;
  StreamSubscription<dynamic>? _mainSub;
  final Map<int, Completer<VisionFrameResult>> _pending = {};
  int _nextId = 1;
  bool _busy = false;
  bool _disposed = false;

  bool get isReady => _workerPort != null && !_disposed;
  bool get isBusy => _busy;

  Future<void> start() async {
    if (_isolate != null || _disposed) return;
    final handshake = Completer<SendPort>();
    _mainPort = ReceivePort();
    _mainSub = _mainPort!.listen((dynamic message) {
      if (message is SendPort && !handshake.isCompleted) {
        handshake.complete(message);
        return;
      }
      if (message is Map<String, dynamic>) {
        final id = message['id'] as int?;
        if (id == null) return;
        final completer = _pending.remove(id);
        _busy = _pending.isNotEmpty;
        if (completer == null) return;
        if (message['error'] != null) {
          completer.completeError(StateError(message['error'] as String));
        } else {
          completer.complete(_deserializeResult(message));
        }
      }
    });

    _isolate = await Isolate.spawn<SendPort>(
      _isolateEntryPoint,
      _mainPort!.sendPort,
      debugName: 'ia_cam_vision_worker',
    );
    _workerPort = await handshake.future;
  }

  /// Procesa un frame en el Isolate. Devuelve `null` si el worker está ocupado
  /// (política drop-frame para latencia mínima y cero acumulación de cola).
  Future<VisionFrameResult?> processFrame(VisionFrameRequest request) {
    if (!isReady || _busy) {
      return Future<VisionFrameResult?>.value(null);
    }
    _busy = true;
    final id = _nextId++;
    final completer = Completer<VisionFrameResult>();
    _pending[id] = completer;

    final transferPlanes = request.planes
        .map((p) => TransferableTypedData.fromList(<Uint8List>[p]))
        .toList(growable: false);

    _workerPort!.send(<String, dynamic>{
      'id': id,
      'width': request.width,
      'height': request.height,
      'rotationDeg': request.rotationDeg,
      'isBgra': request.isBgra,
      'planes': transferPlanes,
      'rowStrides': request.rowStrides,
      'pixelStrides': request.pixelStrides,
      'faceBox': <double>[
        request.faceBox.left,
        request.faceBox.top,
        request.faceBox.right,
        request.faceBox.bottom,
      ],
      'landmarks': <double>[
        for (final pt in request.fiveLandmarks) ...[pt.dx, pt.dy],
      ],
      'yawDeg': request.yawDeg,
      'pitchDeg': request.pitchDeg,
      'extractBiometricTensors': request.extractBiometricTensors,
    });

    return completer.future;
  }

  Future<void> dispose() async {
    if (_disposed) return;
    _disposed = true;
    for (final c in _pending.values) {
      if (!c.isCompleted) {
        c.completeError(StateError('VisionWorkerIsolate cerrado'));
      }
    }
    _pending.clear();
    _workerPort?.send(null);
    await _mainSub?.cancel();
    _mainPort?.close();
    _isolate?.kill(priority: Isolate.immediate);
    _isolate = null;
    _workerPort = null;
  }

  static VisionFrameResult _deserializeResult(Map<String, dynamic> map) {
    final q = map['quality'] as Map<String, dynamic>;
    final s = map['skinRoi'] as Map<String, dynamic>;
    final fh = (s['forehead'] as List<dynamic>).cast<double>();
    final lc = (s['leftCheek'] as List<dynamic>).cast<double>();
    final rc = (s['rightCheek'] as List<dynamic>).cast<double>();

    final miniTransfer = map['miniFasNet'] as TransferableTypedData?;
    final mfnTransfer = map['mobileFaceNet'] as TransferableTypedData?;

    return VisionFrameResult(
      quality: FaceQualityReport(
        passed: q['passed'] as bool,
        faceWidthPx: q['faceWidthPx'] as double,
        meanLuminance: q['meanLuminance'] as double,
        blurVariance: q['blurVariance'] as double,
        specularGlareRatio: q['specularGlareRatio'] as double,
        yawDeg: q['yawDeg'] as double,
        pitchDeg: q['pitchDeg'] as double,
        failureReasons: (q['failureReasons'] as List<dynamic>).cast<String>(),
      ),
      skinRoi: SkinRoiRgbSample(
        r: s['r'] as double,
        g: s['g'] as double,
        b: s['b'] as double,
        pixelCount: s['pixelCount'] as int,
        foreheadRect: Rect.fromLTRB(fh[0], fh[1], fh[2], fh[3]),
        leftCheekRect: Rect.fromLTRB(lc[0], lc[1], lc[2], lc[3]),
        rightCheekRect: Rect.fromLTRB(rc[0], rc[1], rc[2], rc[3]),
      ),
      miniFasNetInput: miniTransfer?.materialize().asFloat32List(),
      mobileFaceNetInput: mfnTransfer?.materialize().asFloat32List(),
    );
  }
}

void _isolateEntryPoint(SendPort mainSendPort) {
  final port = ReceivePort();
  mainSendPort.send(port.sendPort);

  port.listen((dynamic message) {
    if (message == null) {
      port.close();
      return;
    }
    if (message is! Map<String, dynamic>) return;
    final id = message['id'] as int;
    try {
      final width = message['width'] as int;
      final height = message['height'] as int;
      final rotationDeg = message['rotationDeg'] as int;
      final isBgra = message['isBgra'] as bool;
      final transferPlanes =
          (message['planes'] as List<dynamic>).cast<TransferableTypedData>();
      final planes = transferPlanes
          .map((t) => t.materialize().asUint8List())
          .toList(growable: false);
      final rowStrides = (message['rowStrides'] as List<dynamic>).cast<int>();
      final pixelStrides = (message['pixelStrides'] as List<dynamic>).cast<int>();
      final fb = (message['faceBox'] as List<dynamic>).cast<double>();
      final faceBox = Rect.fromLTRB(fb[0], fb[1], fb[2], fb[3]);
      final rawLms = (message['landmarks'] as List<dynamic>).cast<double>();
      final fiveLandmarks = <Offset>[
        for (var i = 0; i + 1 < rawLms.length; i += 2)
          Offset(rawLms[i], rawLms[i + 1]),
      ];
      final yawDeg = message['yawDeg'] as double;
      final pitchDeg = message['pitchDeg'] as double;
      final extractTensors = message['extractBiometricTensors'] as bool;

      final FaceQualityReport quality;
      final SkinRoiRgbSample skinRoi;
      Float32List? miniFasNet;
      Float32List? mobileFaceNet;

      if (!extractTensors) {
        // Ruta rápida (~90× menos píxeles): muestrea directamente las sub-ROIs rPPG
        // y grilla de calidad 48x48 sobre YUV420/BGRA sin decodificar el frame completo.
        quality = ImagePreprocessing.evaluateFaceQualityFromPlanes(
          rawWidth: width,
          rawHeight: height,
          rotationDeg: rotationDeg,
          isBgra: isBgra,
          planes: planes,
          rowStrides: rowStrides,
          pixelStrides: pixelStrides,
          faceBox: faceBox,
          yawDeg: yawDeg,
          pitchDeg: pitchDeg,
        );
        skinRoi = ImagePreprocessing.extractSkinRoiRgbFromPlanes(
          rawWidth: width,
          rawHeight: height,
          rotationDeg: rotationDeg,
          isBgra: isBgra,
          planes: planes,
          rowStrides: rowStrides,
          pixelStrides: pixelStrides,
          faceBox: faceBox,
        );
      } else {
        final RgbFrame rgbFrame;
        if (isBgra || planes.length == 1) {
          rgbFrame = ImagePreprocessing.convertBgra8888ToRgb(
            width: width,
            height: height,
            bgraBytes: planes[0],
            bytesPerRow: rowStrides[0],
            rotationDeg: rotationDeg,
          );
        } else {
          final uPlane = planes[1];
          final vPlane = planes.length >= 3 ? planes[2] : planes[1];
          final uvRowStride = rowStrides.length > 1 ? rowStrides[1] : width;
          final uvPixelStride = pixelStrides.length > 1 ? pixelStrides[1] : 1;
          rgbFrame = ImagePreprocessing.convertYuv420ToRgb(
            width: width,
            height: height,
            yBytes: planes[0],
            yRowStride: rowStrides[0],
            uBytes: uPlane,
            vBytes: vPlane,
            uvRowStride: uvRowStride,
            uvPixelStride: uvPixelStride,
            rotationDeg: rotationDeg,
          );
        }

        quality = ImagePreprocessing.evaluateFaceQuality(
          frame: rgbFrame,
          faceBox: faceBox,
          yawDeg: yawDeg,
          pitchDeg: pitchDeg,
        );
        skinRoi = ImagePreprocessing.extractSkinRoiRgb(
          frame: rgbFrame,
          faceBox: faceBox,
        );
        miniFasNet = ImagePreprocessing.prepareMiniFasNetTensor(
          frame: rgbFrame,
          faceBox: faceBox,
        );
        mobileFaceNet = ImagePreprocessing.prepareMobileFaceNetTensor(
          frame: rgbFrame,
          faceBox: faceBox,
          fiveLandmarks: fiveLandmarks,
        );
      }

      mainSendPort.send(<String, dynamic>{
        'id': id,
        'quality': <String, dynamic>{
          'passed': quality.passed,
          'faceWidthPx': quality.faceWidthPx,
          'meanLuminance': quality.meanLuminance,
          'blurVariance': quality.blurVariance,
          'specularGlareRatio': quality.specularGlareRatio,
          'yawDeg': quality.yawDeg,
          'pitchDeg': quality.pitchDeg,
          'failureReasons': quality.failureReasons,
        },
        'skinRoi': <String, dynamic>{
          'r': skinRoi.r,
          'g': skinRoi.g,
          'b': skinRoi.b,
          'pixelCount': skinRoi.pixelCount,
          'forehead': <double>[
            skinRoi.foreheadRect.left,
            skinRoi.foreheadRect.top,
            skinRoi.foreheadRect.right,
            skinRoi.foreheadRect.bottom,
          ],
          'leftCheek': <double>[
            skinRoi.leftCheekRect.left,
            skinRoi.leftCheekRect.top,
            skinRoi.leftCheekRect.right,
            skinRoi.leftCheekRect.bottom,
          ],
          'rightCheek': <double>[
            skinRoi.rightCheekRect.left,
            skinRoi.rightCheekRect.top,
            skinRoi.rightCheekRect.right,
            skinRoi.rightCheekRect.bottom,
          ],
        },
        if (miniFasNet != null)
          'miniFasNet': TransferableTypedData.fromList(<Uint8List>[
            miniFasNet.buffer.asUint8List(
              miniFasNet.offsetInBytes,
              miniFasNet.lengthInBytes,
            ),
          ]),
        if (mobileFaceNet != null)
          'mobileFaceNet': TransferableTypedData.fromList(<Uint8List>[
            mobileFaceNet.buffer.asUint8List(
              mobileFaceNet.offsetInBytes,
              mobileFaceNet.lengthInBytes,
            ),
          ]),
      });
    } catch (e) {
      mainSendPort.send(<String, dynamic>{'id': id, 'error': e.toString()});
    }
  });
}
