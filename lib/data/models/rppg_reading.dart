/// Lectura instantánea del estimador de pulso remoto sin contacto (rPPG POS RGB).
class RppgReading {
  const RppgReading({
    required this.bpm,
    required this.sqi,
    required this.snrRatio,
    required this.windowCoverage,
    required this.motionPaused,
    required this.waveform,
    required this.greenChannelMean,
    required this.algorithm,
  });

  /// Frecuencia cardíaca estimada en latidos por minuto (0 si aún no hay señal confiable).
  final double bpm;

  /// Signal Quality Index en [0.0, 1.0].
  final double sqi;

  /// Relación señal-ruido en banda cardíaca [0.75, 3.0] Hz.
  final double snrRatio;

  /// Fracción [0.0, 1.0] de la ventana deslizante de 10 s completada.
  final double windowCoverage;

  /// Verdadero cuando el Head-Motion Gate pausa la actualización por movimiento brusco.
  final bool motionPaused;

  /// Muestras recientes de la onda rPPG filtrada para graficar en vivo.
  final List<double> waveform;

  /// Intensidad media actual del canal verde en frente/mejillas.
  final double greenChannelMean;

  /// Método activo ('POS-RGB' o 'Green-Fallback').
  final String algorithm;

  bool get isReliable => bpm >= 45 && bpm <= 180 && sqi >= 0.22 && !motionPaused;

  static const RppgReading empty = RppgReading(
    bpm: 0,
    sqi: 0,
    snrRatio: 0,
    windowCoverage: 0,
    motionPaused: false,
    waveform: <double>[],
    greenChannelMean: 0,
    algorithm: 'POS-RGB',
  );
}
