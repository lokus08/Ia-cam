import 'dart:math' as math;
import 'dart:typed_data';

/// Operaciones vectoriales de alta precisión para embeddings faciales (192D / 512D).
abstract final class VectorMath {
  /// Norma euclidiana L2 de un vector.
  static double l2Norm(List<double> vector) {
    var sumSquares = 0.0;
    for (var i = 0; i < vector.length; i++) {
      final v = vector[i];
      sumSquares += v * v;
    }
    return math.sqrt(sumSquares);
  }

  /// Normaliza un vector a longitud unitaria (L2 = 1.0).
  static Float32List l2Normalize(List<double> vector) {
    final result = Float32List(vector.length);
    final norm = l2Norm(vector);
    if (norm <= 1e-12) {
      return result;
    }
    final invNorm = 1.0 / norm;
    for (var i = 0; i < vector.length; i++) {
      result[i] = (vector[i] * invNorm);
    }
    return result;
  }

  /// Similitud coseno en rango [-1.0, 1.0].
  /// Dos vectores idénticos producen 1.0; vectores ortogonales producen 0.0.
  static double cosineSimilarity(List<double> a, List<double> b) {
    if (a.isEmpty || a.length != b.length) {
      throw ArgumentError(
        'Los embeddings deben tener la misma dimensión no vacía (${a.length} vs ${b.length}).',
      );
    }
    var dot = 0.0;
    var normA = 0.0;
    var normB = 0.0;
    for (var i = 0; i < a.length; i++) {
      final va = a[i];
      final vb = b[i];
      dot += va * vb;
      normA += va * va;
      normB += vb * vb;
    }
    final denom = math.sqrt(normA * normB);
    if (denom <= 1e-12) {
      return 0.0;
    }
    return (dot / denom).clamp(-1.0, 1.0);
  }

  /// Calcula el centroide normalizado L2 a partir de múltiples capturas biométricas.
  static Float32List normalizedCentroid(List<List<double>> embeddings) {
    if (embeddings.isEmpty) {
      throw ArgumentError('Se requiere al menos un embedding para calcular el centroide.');
    }
    final dim = embeddings.first.length;
    final sum = Float64List(dim);
    for (final emb in embeddings) {
      if (emb.length != dim) {
        throw ArgumentError('Dimensión inconsistente en embeddings del centroide.');
      }
      final unit = l2Normalize(emb);
      for (var i = 0; i < dim; i++) {
        sum[i] += unit[i];
      }
    }
    final avg = List<double>.generate(
      dim,
      (i) => sum[i] / embeddings.length,
      growable: false,
    );
    return l2Normalize(avg);
  }

  /// Serializa un Float32List en bytes little-endian para cifrado y persistencia.
  static Uint8List float32ToBytes(Float32List values) {
    final byteData = ByteData(values.length * 4);
    for (var i = 0; i < values.length; i++) {
      byteData.setFloat32(i * 4, values[i], Endian.little);
    }
    return byteData.buffer.asUint8List();
  }

  /// Reconstruye un Float32List desde bytes little-endian.
  static Float32List bytesToFloat32(Uint8List bytes) {
    if (bytes.length % 4 != 0) {
      throw ArgumentError('Longitud de bytes inválida para Float32List: ${bytes.length}');
    }
    final count = bytes.length ~/ 4;
    final byteData = ByteData.sublistView(bytes);
    final result = Float32List(count);
    for (var i = 0; i < count; i++) {
      result[i] = byteData.getFloat32(i * 4, Endian.little);
    }
    return result;
  }

  /// Softmax numéricamente estable para salidas de clasificación (ej. MiniFASNetV2).
  static List<double> softmax(List<double> logits) {
    if (logits.isEmpty) return const [];
    var maxLogit = logits.first;
    for (var i = 1; i < logits.length; i++) {
      if (logits[i] > maxLogit) maxLogit = logits[i];
    }
    var sumExp = 0.0;
    final exps = List<double>.filled(logits.length, 0.0);
    for (var i = 0; i < logits.length; i++) {
      final e = math.exp(logits[i] - maxLogit);
      exps[i] = e;
      sumExp += e;
    }
    if (sumExp <= 1e-12) {
      return List<double>.filled(logits.length, 1.0 / logits.length);
    }
    return List<double>.generate(logits.length, (i) => exps[i] / sumExp);
  }
}
