import 'dart:async';
import 'dart:io';

import 'package:camera/camera.dart';
import 'package:flutter/foundation.dart';

import '../core/utils/vision_isolate.dart';
import '../data/models/face_frame_analysis.dart';
import 'face_detector_service.dart';

/// Orquestador de cámara optimizado para Galaxy S25 Ultra (Frontal 12MP + Trasera 1x/2x/3x,
/// bloqueo AE/AF para rPPG y pipeline dual-rate con VisionWorkerIsolate).
class CameraStreamService {
  CameraStreamService({
    required FaceDetectorService faceDetector,
    required VisionWorkerIsolate visionIsolate,
  })  : _detector = faceDetector,
        _worker = visionIsolate;

  final FaceDetectorService _detector;
  final VisionWorkerIsolate _worker;

  List<CameraDescription> _cameras = const <CameraDescription>[];
  CameraController? _controller;
  CameraDescription? _currentCamera;

  bool _isFrontCamera = true;
  bool _aeAfLocked = false;
  double _currentZoom = 1.0;
  double _minZoom = 1.0;
  double _maxZoom = 1.0;

  bool _streaming = false;
  bool _processingFrame = false;
  bool _biometricExtractionEnabled = false;
  DateTime _lastBiometricExtract = DateTime.fromMillisecondsSinceEpoch(0);
  DateTime _lastFpsTick = DateTime.now();
  int _fpsCounter = 0;
  double _measuredFps = 0.0;

  final StreamController<DetectedFaceFrame?> _frameController =
      StreamController<DetectedFaceFrame?>.broadcast();

  CameraController? get controller => _controller;
  bool get isInitialized => _controller?.value.isInitialized ?? false;
  bool get isFrontCamera => _isFrontCamera;
  bool get isAeAfLocked => _aeAfLocked;
  double get currentZoom => _currentZoom;
  double get minZoom => _minZoom;
  double get maxZoom => _maxZoom;
  double get measuredFps => _measuredFps;
  Stream<DetectedFaceFrame?> get frameStream => _frameController.stream;

  /// Activa o desactiva la extracción de tensores 80x80 y 112x112 (dual-rate 4-5 Hz).
  void setBiometricExtractionEnabled(bool enabled) {
    _biometricExtractionEnabled = enabled;
  }

  Future<void> initialize({bool preferFrontCamera = true}) async {
    _cameras = await availableCameras();
    if (_cameras.isEmpty) {
      throw StateError('No se detectaron cámaras disponibles en este dispositivo.');
    }
    await _worker.start();
    _isFrontCamera = preferFrontCamera;
    await _openSelectedCamera();
  }

  Future<void> toggleCamera() async {
    if (_cameras.length < 2) return;
    _isFrontCamera = !_isFrontCamera;
    _currentZoom = 1.0;
    _aeAfLocked = false;
    await _openSelectedCamera();
  }

  /// Cambia zoom óptico (1x / 2x / 3x ideal en la cámara trasera del Galaxy S25 Ultra).
  Future<void> setZoomLevel(double requestedZoom) async {
    final ctrl = _controller;
    if (ctrl == null || !ctrl.value.isInitialized) return;
    final clamped = requestedZoom.clamp(_minZoom, _maxZoom);
    try {
      await ctrl.setZoomLevel(clamped);
      _currentZoom = clamped;
    } catch (e) {
      debugPrint('[CameraStreamService] Error ajustando zoom: $e');
    }
  }

  /// Bloquea o desbloquea exposición y enfoque (AE/AF Lock) para evitar que el ISP
  /// de Samsung contamine la señal rPPG cuadro a cuadro.
  Future<bool> setAeAfLock(bool lock) async {
    final ctrl = _controller;
    if (ctrl == null || !ctrl.value.isInitialized) return false;
    try {
      await ctrl.setExposureMode(
        lock ? ExposureMode.locked : ExposureMode.auto,
      );
      await ctrl.setFocusMode(
        lock ? FocusMode.locked : FocusMode.auto,
      );
      _aeAfLocked = lock;
      return true;
    } catch (e) {
      debugPrint('[CameraStreamService] AE/AF lock no soportado en esta cámara: $e');
      _aeAfLocked = false;
      return false;
    }
  }

  Future<void> _openSelectedCamera() async {
    await stopStream();
    await _controller?.dispose();
    _controller = null;

    final desiredLens =
        _isFrontCamera ? CameraLensDirection.front : CameraLensDirection.back;
    _currentCamera = _cameras.firstWhere(
      (c) => c.lensDirection == desiredLens,
      orElse: () => _cameras.first,
    );
    _isFrontCamera = _currentCamera!.lensDirection == CameraLensDirection.front;

    // 720p (high) en Galaxy S25 Ultra brinda máxima nitidez de iris y piel manteniendo 30 FPS.
    final formatGroup = Platform.isIOS
        ? ImageFormatGroup.bgra8888
        : ImageFormatGroup.yuv420;

    final ctrl = CameraController(
      _currentCamera!,
      ResolutionPreset.high,
      enableAudio: false, // El audio PCM 16kHz se captura independientemente con `record`
      imageFormatGroup: formatGroup,
    );

    await ctrl.initialize();
    _minZoom = await ctrl.getMinZoomLevel();
    _maxZoom = await ctrl.getMaxZoomLevel();
    _currentZoom = _minZoom.clamp(1.0, _maxZoom);
    _controller = ctrl;

    await _detector.initialize(isFrontCamera: _isFrontCamera);
    _detector.resetTracking();
    await startStream();
  }

  Future<void> startStream() async {
    final ctrl = _controller;
    if (ctrl == null || !ctrl.value.isInitialized || _streaming) return;
    _streaming = true;
    await ctrl.startImageStream(_onCameraImage);
  }

  Future<void> stopStream() async {
    final ctrl = _controller;
    if (ctrl != null && _streaming && ctrl.value.isStreamingImages) {
      try {
        await ctrl.stopImageStream();
      } catch (_) {}
    }
    _streaming = false;
  }

  Future<void> _onCameraImage(CameraImage image) async {
    // Política drop-frame estricta: nunca encolar frames antiguos si el pipeline está ocupado
    if (_processingFrame || !_streaming || _currentCamera == null) return;
    _processingFrame = true;

    try {
      final sensorDeg = _currentCamera!.sensorOrientation;
      final detected = await _detector.detectPrimaryFace(
        cameraImage: image,
        sensorOrientationDeg: sensorDeg,
        isFrontCamera: _isFrontCamera,
      );

      _fpsCounter++;
      final now = DateTime.now();
      final elapsedMs = now.difference(_lastFpsTick).inMilliseconds;
      if (elapsedMs >= 1000) {
        _measuredFps = (_fpsCounter * 1000.0) / elapsedMs;
        _fpsCounter = 0;
        _lastFpsTick = now;
      }

      if (detected == null) {
        if (!_frameController.isClosed) _frameController.add(null);
        return;
      }

      // Pipeline Dual-Rate: extraer tensores 80x80 + 112x112 a ~4-5 Hz para cuidar batería/térmica
      final shouldExtractTensors = _biometricExtractionEnabled &&
          now.difference(_lastBiometricExtract).inMilliseconds >= 220;
      if (shouldExtractTensors) {
        _lastBiometricExtract = now;
      }

      final isBgra = Platform.isIOS || image.planes.length == 1;
      final planeBytes = <Uint8List>[
        for (final p in image.planes) Uint8List.fromList(p.bytes),
      ];
      final rowStrides = <int>[for (final p in image.planes) p.bytesPerRow];
      final pixelStrides = <int>[
        for (final p in image.planes) p.bytesPerPixel ?? 1,
      ];

      final workerResult = await _worker.processFrame(
        VisionFrameRequest(
          width: image.width,
          height: image.height,
          rotationDeg: Platform.isIOS ? 0 : sensorDeg,
          isBgra: isBgra,
          planes: planeBytes,
          rowStrides: rowStrides,
          pixelStrides: pixelStrides,
          faceBox: detected.boundingBox,
          fiveLandmarks: detected.fiveLandmarks,
          yawDeg: detected.yawDeg,
          pitchDeg: detected.pitchDeg,
          extractBiometricTensors: shouldExtractTensors,
        ),
      );

      final enriched = DetectedFaceFrame(
        imageSize: detected.imageSize,
        boundingBox: detected.boundingBox,
        confidence: detected.confidence,
        trackingId: detected.trackingId,
        isFrontCamera: detected.isFrontCamera,
        meshPoints: detected.meshPoints,
        leftEyeContour: detected.leftEyeContour,
        rightEyeContour: detected.rightEyeContour,
        upperLipContour: detected.upperLipContour,
        lowerLipContour: detected.lowerLipContour,
        faceOvalContour: detected.faceOvalContour,
        fiveLandmarks: detected.fiveLandmarks,
        leftIrisCenter: detected.leftIrisCenter,
        rightIrisCenter: detected.rightIrisCenter,
        yawDeg: detected.yawDeg,
        pitchDeg: detected.pitchDeg,
        rollDeg: detected.rollDeg,
        blendshapes: detected.blendshapes,
        quality: workerResult?.quality,
        skinRoiSample: workerResult?.skinRoi,
        miniFasNetInput: workerResult?.miniFasNetInput,
        mobileFaceNetInput: workerResult?.mobileFaceNetInput,
      );

      if (!_frameController.isClosed) {
        _frameController.add(enriched);
      }
    } catch (e) {
      debugPrint('[CameraStreamService] Error procesando frame: $e');
    } finally {
      _processingFrame = false;
    }
  }

  Future<void> dispose() async {
    await stopStream();
    await _controller?.dispose();
    _controller = null;
    await _frameController.close();
  }
}
