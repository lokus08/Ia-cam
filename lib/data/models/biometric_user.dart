import 'dart:typed_data';

/// Usuario registrado localmente en la base biométrica cifrada (SQLite + AES-256-GCM).
class BiometricUser {
  const BiometricUser({
    required this.id,
    required this.name,
    required this.embedding,
    required this.createdAt,
    this.samplesCount = 1,
    this.notes = '',
  });

  final int id;
  final String name;
  final Float32List embedding;
  final DateTime createdAt;
  final int samplesCount;
  final String notes;

  int get embeddingDim => embedding.length;
}
