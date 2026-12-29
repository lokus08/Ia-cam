import 'dart:math' as math;

/// Resultado del análisis espectral sobre una señal fisiológica (rPPG).
class SpectralPeakResult {
  const SpectralPeakResult({
    required this.dominantFreqHz,
    required this.bpm,
    required this.snrRatio,
    required this.sqi,
    required this.filteredSignal,
  });

  final double dominantFreqHz;
  final double bpm;

  /// Relación potencia pico / potencia restante en la banda cardíaca.
  final double snrRatio;

  /// Signal Quality Index normalizado en [0.0, 1.0].
  final double sqi;

  /// Onda filtrada y normalizada lista para graficar en vivo.
  final List<double> filteredSignal;
}

/// Procesamiento digital de señales (DSP) 100% puro en Dart para rPPG POS y prosodia vocal.
abstract final class SignalProcessing {
  /// Remuestrea una serie temporal irregular (timestamps en segundos) a frecuencia uniforme.
  static List<double> resampleUniform(
    List<double> timestampsSec,
    List<double> values,
    double targetHz,
  ) {
    if (timestampsSec.length < 2 || timestampsSec.length != values.length) {
      return List<double>.from(values);
    }
    final tStart = timestampsSec.first;
    final tEnd = timestampsSec.last;
    final duration = tEnd - tStart;
    if (duration <= 0.05) {
      return List<double>.from(values);
    }

    final n = math.max(2, (duration * targetHz).round() + 1);
    final dt = duration / (n - 1);
    final out = List<double>.filled(n, 0.0);

    var j = 0;
    for (var i = 0; i < n; i++) {
      final t = tStart + i * dt;
      while (j < timestampsSec.length - 2 && timestampsSec[j + 1] < t) {
        j++;
      }
      final t0 = timestampsSec[j];
      final t1 = timestampsSec[j + 1];
      if ((t1 - t0).abs() <= 1e-9) {
        out[i] = values[j];
      } else {
        final alpha = ((t - t0) / (t1 - t0)).clamp(0.0, 1.0);
        out[i] = values[j] + alpha * (values[j + 1] - values[j]);
      }
    }
    return out;
  }

  /// Elimina tendencia lineal (mínimos cuadrados) para remover deriva lenta de iluminación.
  static List<double> detrendLinear(List<double> x) {
    final n = x.length;
    if (n < 3) return List<double>.from(x);
    final meanT = (n - 1) / 2.0;
    var meanX = 0.0;
    for (final v in x) {
      meanX += v;
    }
    meanX /= n;

    var num = 0.0;
    var den = 0.0;
    for (var i = 0; i < n; i++) {
      final dt = i - meanT;
      num += dt * (x[i] - meanX);
      den += dt * dt;
    }
    final slope = den > 1e-12 ? num / den : 0.0;
    final intercept = meanX - slope * meanT;
    return List<double>.generate(
      n,
      (i) => x[i] - (slope * i + intercept),
      growable: false,
    );
  }

  /// Algoritmo POS (Plane-Orthogonal-to-Skin, Wang et al. 2017) sobre canales RGB medios.
  /// Proyecta la señal RGB normalizada de manera ortogonal a reflexiones especulares,
  /// cancelando gran parte del ruido por movimiento e iluminación ambiental.
  static List<double> computePosPulseSignal({
    required List<double> r,
    required List<double> g,
    required List<double> b,
    required double sampleRateHz,
    double windowSec = 1.6,
  }) {
    final n = g.length;
    if (n < 8 || r.length != n || b.length != n) {
      return detrendLinear(g);
    }

    final winLen = math.max(8, (windowSec * sampleRateHz).round()).clamp(8, n);
    final pulse = List<double>.filled(n, 0.0);

    for (var start = 0; start <= n - winLen; start++) {
      final end = start + winLen;
      var meanR = 0.0;
      var meanG = 0.0;
      var meanB = 0.0;
      for (var i = start; i < end; i++) {
        meanR += r[i];
        meanG += g[i];
        meanB += b[i];
      }
      meanR = (meanR / winLen).abs() < 1e-6 ? 1.0 : meanR / winLen;
      meanG = (meanG / winLen).abs() < 1e-6 ? 1.0 : meanG / winLen;
      meanB = (meanB / winLen).abs() < 1e-6 ? 1.0 : meanB / winLen;

      final s1 = List<double>.filled(winLen, 0.0);
      final s2 = List<double>.filled(winLen, 0.0);
      for (var k = 0; k < winLen; k++) {
        final idx = start + k;
        final rn = r[idx] / meanR;
        final gn = g[idx] / meanG;
        final bn = b[idx] / meanB;
        s1[k] = gn - bn;
        s2[k] = gn + bn - 2.0 * rn;
      }

      final std1 = standardDeviation(s1);
      final std2 = standardDeviation(s2);
      final alpha = std2 > 1e-9 ? std1 / std2 : 0.0;

      // Overlap-add sobre la ventana deslizante
      var meanH = 0.0;
      final h = List<double>.filled(winLen, 0.0);
      for (var k = 0; k < winLen; k++) {
        final val = s1[k] + alpha * s2[k];
        h[k] = val;
        meanH += val;
      }
      meanH /= winLen;
      for (var k = 0; k < winLen; k++) {
        pulse[start + k] += (h[k] - meanH);
      }
    }

    return detrendLinear(pulse);
  }

  /// Filtro pasa-banda en cascada (1er orden HPF + 1er orden LPF, fase cero forward-backward)
  /// adecuado para la banda cardíaca [0.75 Hz, 3.0 Hz].
  static List<double> bandpassZeroPhase(
    List<double> signal, {
    required double sampleRateHz,
    required double lowCutHz,
    required double highCutHz,
  }) {
    if (signal.length < 6) return List<double>.from(signal);
    final dt = 1.0 / sampleRateHz;

    // Pasa-altas (elimina DC y deriva respiratoria lenta)
    final rcHigh = 1.0 / (2.0 * math.pi * lowCutHz);
    final alphaHigh = rcHigh / (rcHigh + dt);

    List<double> hpf(List<double> x) {
      final y = List<double>.filled(x.length, 0.0);
      for (var i = 1; i < x.length; i++) {
        y[i] = alphaHigh * (y[i - 1] + x[i] - x[i - 1]);
      }
      return y;
    }

    // Pasa-bajas (suaviza ruido de alta frecuencia > 3 Hz)
    final rcLow = 1.0 / (2.0 * math.pi * highCutHz);
    final alphaLow = dt / (rcLow + dt);

    List<double> lpf(List<double> x) {
      final y = List<double>.filled(x.length, 0.0);
      y[0] = x[0];
      for (var i = 1; i < x.length; i++) {
        y[i] = y[i - 1] + alphaLow * (x[i] - y[i - 1]);
      }
      return y;
    }

    // Aplicación forward-backward para fase cero
    var out = hpf(signal);
    out = hpf(out.reversed.toList()).reversed.toList();
    out = lpf(out);
    out = lpf(out.reversed.toList()).reversed.toList();
    return out;
  }

  /// Estima frecuencia cardíaca dominante y calidad de señal (SQI) mediante DFT con
  /// ventana de Hann e interpolación parabólica sobre la banda [minFreqHz, maxFreqHz].
  static SpectralPeakResult estimateHeartRateSpectrum(
    List<double> rawSignal, {
    required double sampleRateHz,
    double minFreqHz = 0.75,
    double maxFreqHz = 3.0,
    double freqStepHz = 0.025, // ~1.5 BPM de resolución antes de interpolación
  }) {
    final detrended = detrendLinear(rawSignal);
    final filtered = bandpassZeroPhase(
      detrended,
      sampleRateHz: sampleRateHz,
      lowCutHz: minFreqHz,
      highCutHz: maxFreqHz,
    );

    final n = filtered.length;
    if (n < 30) {
      return SpectralPeakResult(
        dominantFreqHz: 0,
        bpm: 0,
        snrRatio: 0,
        sqi: 0,
        filteredSignal: normalizeZeroMeanUnitStd(filtered),
      );
    }

    // Ventana de Hann para reducir fuga espectral
    final windowed = List<double>.generate(n, (i) {
      final w = 0.5 * (1.0 - math.cos((2.0 * math.pi * i) / (n - 1)));
      return filtered[i] * w;
    }, growable: false);

    final freqs = <double>[];
    final powers = <double>[];
    var totalPower = 0.0;
    var bestIdx = 0;
    var bestPower = -1.0;

    for (var f = minFreqHz; f <= maxFreqHz + 1e-9; f += freqStepHz) {
      var re = 0.0;
      var im = 0.0;
      final omega = 2.0 * math.pi * f / sampleRateHz;
      for (var i = 0; i < n; i++) {
        final angle = omega * i;
        re += windowed[i] * math.cos(angle);
        im -= windowed[i] * math.sin(angle);
      }
      final power = (re * re + im * im) / (n * n);
      freqs.add(f);
      powers.add(power);
      totalPower += power;
      if (power > bestPower) {
        bestPower = power;
        bestIdx = powers.length - 1;
      }
    }

    if (powers.isEmpty || totalPower <= 1e-12) {
      return SpectralPeakResult(
        dominantFreqHz: 0,
        bpm: 0,
        snrRatio: 0,
        sqi: 0,
        filteredSignal: normalizeZeroMeanUnitStd(filtered),
      );
    }

    // Interpolación parabólica para refinar el pico espectral
    var peakFreq = freqs[bestIdx];
    if (bestIdx > 0 && bestIdx < powers.length - 1) {
      final pL = powers[bestIdx - 1];
      final pC = powers[bestIdx];
      final pR = powers[bestIdx + 1];
      final denom = (pL - 2.0 * pC + pR);
      if (denom.abs() > 1e-12) {
        final delta = 0.5 * (pL - pR) / denom;
        peakFreq += delta.clamp(-0.5, 0.5) * freqStepHz;
      }
    }

    // Potencia concentrada en el lóbulo del pico (±0.15 Hz) vs resto de la banda
    var signalBandPower = 0.0;
    for (var i = 0; i < freqs.length; i++) {
      if ((freqs[i] - peakFreq).abs() <= 0.15) {
        signalBandPower += powers[i];
      }
    }
    final noisePower = math.max(1e-12, totalPower - signalBandPower);
    final snr = signalBandPower / noisePower;
    // Mapeo suave de SNR a SQI [0, 1]
    final sqi = (snr / (snr + 1.5)).clamp(0.0, 1.0);

    return SpectralPeakResult(
      dominantFreqHz: peakFreq,
      bpm: peakFreq * 60.0,
      snrRatio: snr,
      sqi: sqi,
      filteredSignal: normalizeZeroMeanUnitStd(filtered),
    );
  }

  /// Calcula amplitud RMS en dBFS sobre muestras PCM normalizadas en [-1.0, 1.0].
  static double computeRmsDbfs(List<double> samples) {
    if (samples.isEmpty) return -96.0;
    var sumSq = 0.0;
    for (final s in samples) {
      sumSq += s * s;
    }
    final rms = math.sqrt(sumSq / samples.length);
    if (rms <= 1e-6) return -96.0;
    return (20.0 * math.log(rms) / math.ln10).clamp(-96.0, 0.0);
  }

  /// Estimador ligero de frecuencia fundamental vocal F0 (algoritmo YIN simplificado)
  /// 100% offline sobre PCM 16 kHz. Devuelve `null` en silencio o segmentos no sonoros.
  static double? estimatePitchYinHz(
    List<double> samples, {
    int sampleRate = 16000,
    double minFreqHz = 75.0,
    double maxFreqHz = 360.0,
    double threshold = 0.20,
  }) {
    final maxTau = (sampleRate / minFreqHz).floor();
    final minTau = math.max(2, (sampleRate / maxFreqHz).floor());
    if (samples.length < maxTau * 2) return null;

    // Descartar silencio / ruido muy bajo
    if (computeRmsDbfs(samples) < -45.0) return null;

    final windowSize = samples.length - maxTau;
    final diff = List<double>.filled(maxTau + 1, 0.0);
    for (var tau = 1; tau <= maxTau; tau++) {
      var sum = 0.0;
      for (var i = 0; i < windowSize; i++) {
        final d = samples[i] - samples[i + tau];
        sum += d * d;
      }
      diff[tau] = sum;
    }

    // Cumulative mean normalized difference function (CMNDF)
    final cmndf = List<double>.filled(maxTau + 1, 1.0);
    var runningSum = 0.0;
    for (var tau = 1; tau <= maxTau; tau++) {
      runningSum += diff[tau];
      cmndf[tau] = runningSum > 1e-12 ? diff[tau] * tau / runningSum : 1.0;
    }

    // Buscar primer mínimo local bajo el umbral
    var bestTau = -1;
    for (var tau = minTau; tau < maxTau; tau++) {
      if (cmndf[tau] < threshold) {
        while (tau + 1 < maxTau && cmndf[tau + 1] < cmndf[tau]) {
          tau++;
        }
        bestTau = tau;
        break;
      }
    }

    if (bestTau <= 0) return null;

    // Interpolación parabólica alrededor de bestTau
    var refinedTau = bestTau.toDouble();
    if (bestTau > 1 && bestTau < maxTau) {
      final s0 = cmndf[bestTau - 1];
      final s1 = cmndf[bestTau];
      final s2 = cmndf[bestTau + 1];
      final denom = 2.0 * (s0 - 2.0 * s1 + s2);
      if (denom.abs() > 1e-12) {
        refinedTau += ((s0 - s2) / denom).clamp(-0.5, 0.5);
      }
    }

    final freq = sampleRate / refinedTau;
    if (freq < minFreqHz || freq > maxFreqHz) return null;
    return freq;
  }

  static double mean(List<double> values) {
    if (values.isEmpty) return 0.0;
    var sum = 0.0;
    for (final v in values) {
      sum += v;
    }
    return sum / values.length;
  }

  static double standardDeviation(List<double> values) {
    if (values.length < 2) return 0.0;
    final m = mean(values);
    var sumSq = 0.0;
    for (final v in values) {
      final d = v - m;
      sumSq += d * d;
    }
    return math.sqrt(sumSq / values.length);
  }

  static List<double> normalizeZeroMeanUnitStd(List<double> values) {
    if (values.isEmpty) return const [];
    final m = mean(values);
    final sd = standardDeviation(values);
    if (sd <= 1e-9) {
      return List<double>.filled(values.length, 0.0);
    }
    return List<double>.generate(
      values.length,
      (i) => ((values[i] - m) / sd).clamp(-3.5, 3.5),
      growable: false,
    );
  }
}
