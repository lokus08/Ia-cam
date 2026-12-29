import 'biometric_user.dart';
import 'liveness_result.dart';

/// Resultado de verificación facial 1:N offline (Anti-Spoofing -> Embedding -> Similitud Coseno).
class RecognitionResult {
  const RecognitionResult({
    required this.matched,
    required this.liveness,
    required this.similarity,
    required this.threshold,
    required this.inferenceTimeMs,
    this.matchedUser,
    this.message = '',
  });

  final bool matched;
  final LivenessResult liveness;
  final BiometricUser? matchedUser;
  final double similarity;
  final double threshold;
  final double inferenceTimeMs;
  final String message;

  bool get spoofBlocked => !liveness.isLive;
}
