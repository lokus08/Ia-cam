import 'dart:typed_data';
import 'dart:ui';

import 'package:flutter_test/flutter_test.dart';
import 'package:ia_cam/core/math/vector_math.dart';
import 'package:ia_cam/core/security/embedding_cipher.dart';
import 'package:ia_cam/data/local/biometric_database.dart';
import 'package:ia_cam/data/models/face_frame_analysis.dart';
import 'package:ia_cam/data/models/liveness_result.dart';
import 'package:ia_cam/services/biometric_auth_service.dart';
import 'package:ia_cam/services/biometric_inference_service.dart';
import 'package:sqflite_common_ffi/sqflite_ffi.dart';

class _FakeInferenceEngine implements BiometricInferenceEngine {
  List<double> nextProbs = const <double>[0.05, 0.92, 0.03];
  Float32List nextEmbedding = VectorMath.l2Normalize(
    List<double>.generate(192, (i) => i == 0 ? 1.0 : 0.05),
  );

  @override
  int get embeddingDimension => 192;

  @override
  bool get isReady => true;

  @override
  String? get lastError => null;

  @override
  String get miniFasNetBackend => 'Fake';

  @override
  String get mobileFaceNetBackend => 'Fake';

  @override
  Future<void> initialize() async {}

  @override
  Future<void> dispose() async {}

  @override
  Future<RawLivenessOutput> runAntiSpoofing(Float32List nchwBgr80x80) async {
    return RawLivenessOutput(
      classProbabilities: nextProbs,
      inferenceTimeMs: 0.9,
    );
  }

  @override
  Future<RawEmbeddingOutput> extractEmbedding(Float32List nhwcRgb112x112) async {
    return RawEmbeddingOutput(
      embedding: nextEmbedding,
      inferenceTimeMs: 1.5,
    );
  }
}

DetectedFaceFrame _fakeFace({
  double glare = 0.01,
  double blink = 0.05,
  double yaw = 0.0,
}) {
  return DetectedFaceFrame(
    imageSize: const Size(720, 1280),
    boundingBox: const Rect.fromLTWH(200, 300, 220, 260),
    confidence: 0.98,
    meshPoints: const <Offset>[],
    leftEyeContour: const <Offset>[],
    rightEyeContour: const <Offset>[],
    upperLipContour: const <Offset>[],
    lowerLipContour: const <Offset>[],
    faceOvalContour: const <Offset>[],
    fiveLandmarks: const <Offset>[],
    leftIrisCenter: null,
    rightIrisCenter: null,
    yawDeg: yaw,
    pitchDeg: 0,
    rollDeg: 0,
    blendshapes: <String, double>{
      'eyeBlinkLeft': blink,
      'eyeBlinkRight': blink,
    },
    isFrontCamera: true,
    quality: FaceQualityReport(
      passed: true,
      faceWidthPx: 220,
      meanLuminance: 130,
      blurVariance: 120,
      specularGlareRatio: glare,
      yawDeg: yaw,
      pitchDeg: 0,
      failureReasons: const <String>[],
    ),
    miniFasNetInput: Float32List(3 * 80 * 80),
    mobileFaceNetInput: Float32List(112 * 112 * 3),
  );
}

void main() {
  setUpAll(() => sqfliteFfiInit());

  group('BiometricAuthService (Anti-Spoofing Híbrido + 1:N Match)', () {
    late _FakeInferenceEngine engine;
    late BiometricDatabase db;
    late BiometricAuthService auth;

    setUp(() {
      engine = _FakeInferenceEngine();
      db = BiometricDatabase(
        cipher: EmbeddingCipher(keyStore: InMemoryMasterKeyStore()),
        customPath: inMemoryDatabasePath,
        databaseFactoryOverride: databaseFactoryFfi,
      );
      auth = BiometricAuthService(
        inferenceEngine: engine,
        database: db,
        cosineThreshold: 0.65,
      );
    });

    tearDown(() async => db.close());

    test('bloquea identificación cuando MiniFASNetV2 detecta spoof (foto/pantalla)', () async {
      engine.nextProbs = const <double>[0.85, 0.10, 0.05];
      final res = await auth.verifyFrame(_fakeFace());
      expect(res.spoofBlocked, isTrue);
      expect(res.matched, isFalse);
    });

    test('registro multi-muestra (3 capturas) e identificación 1:N exitosa', () async {
      final embA = VectorMath.l2Normalize(
        List<double>.generate(192, (i) => i < 96 ? 1.0 : 0.0),
      );
      engine.nextEmbedding = embA;

      final p1 = await auth.captureEnrollmentSample(
        userName: 'Carlos Méndez',
        face: _fakeFace(),
      );
      expect(p1.capturedCount, 1);
      expect(p1.isComplete, isFalse);

      final p2 = await auth.captureEnrollmentSample(
        userName: 'Carlos Méndez',
        face: _fakeFace(),
      );
      expect(p2.capturedCount, 2);

      final p3 = await auth.captureEnrollmentSample(
        userName: 'Carlos Méndez',
        face: _fakeFace(),
      );
      expect(p3.isComplete, isTrue);
      expect(p3.completedUser?.name, 'Carlos Méndez');

      // Verificar mismo sujeto -> match > 0.99
      final match = await auth.verifyFrame(_fakeFace());
      expect(match.matched, isTrue);
      expect(match.matchedUser?.name, 'Carlos Méndez');
      expect(match.similarity, greaterThan(0.95));

      // Verificar sujeto ortogonal diferente -> rechazado bajo umbral 0.65
      engine.nextEmbedding = VectorMath.l2Normalize(
        List<double>.generate(192, (i) => i >= 96 ? 1.0 : 0.0),
      );
      final noMatch = await auth.verifyFrame(_fakeFace());
      expect(noMatch.spoofBlocked, isFalse);
      expect(noMatch.matched, isFalse);
      expect(noMatch.similarity, lessThan(0.1));
    });

    test('desafío activo de parpadeo bloquea hasta completar cierre y apertura', () async {
      auth.setActiveChallenge(ActiveLivenessChallenge.blink);
      expect(auth.isChallengePassed, isFalse);

      // Ojos abiertos: todavía pendiente
      final r1 = await auth.evaluateLiveness(_fakeFace(blink: 0.05));
      expect(r1.isLive, isFalse);

      // Cierre de párpados
      auth.updateActiveChallengeState(_fakeFace(blink: 0.80));
      // Reapertura -> desafío superado
      final r2 = await auth.evaluateLiveness(_fakeFace(blink: 0.10));
      expect(r2.activeChallengePassed, isTrue);
      expect(r2.isLive, isTrue);
    });
  });
}
