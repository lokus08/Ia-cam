/// Desafíos opcionales de micro-liveness activo 100% offline.
enum ActiveLivenessChallenge {
  none('Solo pasivo (MiniFASNetV2)'),
  blink('Parpadea naturalmente una vez'),
  turnHead('Gira levemente la cabeza hacia un lado');

  const ActiveLivenessChallenge(this.instruction);
  final String instruction;
}

/// Resultado de la verificación anti-spoofing (MiniFASNetV2 + fotometría + desafío activo).
class LivenessResult {
  const LivenessResult({
    required this.isLive,
    required this.liveScore,
    required this.smoothedLiveScore,
    required this.spoofClass0Score,
    required this.spoofClass2Score,
    required this.predictedClass,
    required this.specularGlareRatio,
    required this.activeChallengePassed,
    required this.inferenceTimeMs,
    this.reason = '',
  });

  final bool isLive;

  /// Probabilidad cruda de clase 1 (vivo) en el frame actual.
  final double liveScore;

  /// Promedio móvil temporal de liveScore sobre los últimos N frames.
  final double smoothedLiveScore;

  final double spoofClass0Score;
  final double spoofClass2Score;
  final int predictedClass;

  /// Fracción de píxeles saturados/especulares en el recorte facial (ayuda ante pantallas OLED).
  final double specularGlareRatio;

  final bool activeChallengePassed;
  final double inferenceTimeMs;
  final String reason;

  static const LivenessResult empty = LivenessResult(
    isLive: false,
    liveScore: 0,
    smoothedLiveScore: 0,
    spoofClass0Score: 0,
    spoofClass2Score: 0,
    predictedClass: 0,
    specularGlareRatio: 0,
    activeChallengePassed: false,
    inferenceTimeMs: 0,
    reason: 'Esperando rostro válido',
  );
}
