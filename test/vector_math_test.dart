import 'dart:typed_data';

import 'package:flutter_test/flutter_test.dart';
import 'package:ia_cam/core/math/vector_math.dart';

void main() {
  group('VectorMath', () {
    test('l2Normalize produce vector unitario y preserva dirección', () {
      final unit = VectorMath.l2Normalize([3.0, 4.0, 0.0]);
      expect(unit[0], closeTo(0.6, 1e-5));
      expect(unit[1], closeTo(0.8, 1e-5));
      expect(VectorMath.l2Norm(unit), closeTo(1.0, 1e-5));
    });

    test('cosineSimilarity distingue idénticos, ortogonales y opuestos', () {
      expect(VectorMath.cosineSimilarity([1, 2, 3], [2, 4, 6]), closeTo(1.0, 1e-6));
      expect(VectorMath.cosineSimilarity([1, 0, 0], [0, 1, 0]), closeTo(0.0, 1e-6));
      expect(VectorMath.cosineSimilarity([1, -2], [-1, 2]), closeTo(-1.0, 1e-6));
    });

    test('normalizedCentroid promedia y normaliza L2 múltiples capturas', () {
      final c = VectorMath.normalizedCentroid([
        [1.0, 0.0, 0.0],
        [0.0, 1.0, 0.0],
      ]);
      expect(c[0], closeTo(0.7071, 1e-3));
      expect(c[1], closeTo(0.7071, 1e-3));
      expect(VectorMath.l2Norm(c), closeTo(1.0, 1e-5));
    });

    test('serialización Float32List <-> Uint8List es exacta', () {
      final original = Float32List.fromList([-1.25, 0.0, 0.65, 3.14159]);
      final bytes = VectorMath.float32ToBytes(original);
      final restored = VectorMath.bytesToFloat32(bytes);
      for (var i = 0; i < original.length; i++) {
        expect(restored[i], closeTo(original[i], 1e-6));
      }
    });

    test('softmax es numéricamente estable con logits grandes', () {
      final probs = VectorMath.softmax([1000.0, 1002.0, 999.0]);
      final sum = probs.reduce((a, b) => a + b);
      expect(sum, closeTo(1.0, 1e-6));
      expect(probs[1], greaterThan(probs[0]));
      expect(probs[0], greaterThan(probs[2]));
    });
  });
}
