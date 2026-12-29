import 'dart:typed_data';

import 'package:cryptography/cryptography.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:ia_cam/core/math/vector_math.dart';
import 'package:ia_cam/core/security/embedding_cipher.dart';
import 'package:ia_cam/data/local/biometric_database.dart';
import 'package:sqflite_common_ffi/sqflite_ffi.dart';

void main() {
  setUpAll(() {
    sqfliteFfiInit();
  });

  group('EmbeddingCipher + BiometricDatabase (AES-256-GCM + SQLite)', () {
    test('cifra y descifra un embedding 192D preservando exactitud', () async {
      final cipher = EmbeddingCipher(keyStore: InMemoryMasterKeyStore());
      final emb = VectorMath.l2Normalize(
        List<double>.generate(192, (i) => (i - 96) / 100.0),
      );

      final encrypted = await cipher.encryptEmbedding(
        emb,
        associatedData: 'Lucas|192'.codeUnits,
      );
      final decrypted = await cipher.decryptEmbedding(
        encrypted,
        associatedData: 'Lucas|192'.codeUnits,
      );

      expect(decrypted.length, 192);
      expect(VectorMath.cosineSimilarity(emb, decrypted), closeTo(1.0, 1e-6));
    });

    test('detecta manipulación del ciphertext o cambio de AAD (MAC inválido)', () async {
      final cipher = EmbeddingCipher(keyStore: InMemoryMasterKeyStore());
      final emb = Float32List.fromList([0.2, -0.4, 0.8, 0.1]);

      final encrypted = await cipher.encryptEmbedding(
        emb,
        associatedData: 'UsuarioA|4'.codeUnits,
      );

      // AAD diferente debe fallar autenticación GCM
      await expectLater(
        cipher.decryptEmbedding(
          encrypted,
          associatedData: 'UsuarioB|4'.codeUnits,
        ),
        throwsA(isA<SecretBoxAuthenticationError>()),
      );

      // Modificar 1 byte del ciphertext debe fallar MAC
      final tampered = Uint8List.fromList(encrypted.cipherText);
      tampered[0] ^= 0xFF;
      await expectLater(
        cipher.decryptEmbedding(
          EncryptedEmbeddingPayload(
            cipherText: tampered,
            nonce: encrypted.nonce,
            mac: encrypted.mac,
          ),
          associatedData: 'UsuarioA|4'.codeUnits,
        ),
        throwsA(isA<SecretBoxAuthenticationError>()),
      );
    });

    test('CRUD completo en SQLite local con embeddings cifrados', () async {
      final cipher = EmbeddingCipher(keyStore: InMemoryMasterKeyStore());
      final db = BiometricDatabase(
        cipher: cipher,
        customPath: inMemoryDatabasePath,
        databaseFactoryOverride: databaseFactoryFfi,
      );

      final emb1 = VectorMath.l2Normalize(
        List<double>.generate(192, (i) => i.isEven ? 0.5 : -0.25),
      );
      final saved = await db.insertUser(
        name: 'Ana García',
        embedding: emb1,
        samplesCount: 3,
      );

      expect(saved.id, greaterThan(0));
      expect(await db.countUsers(), 1);

      final users = await db.getAllUsers();
      expect(users.length, 1);
      expect(users.first.name, 'Ana García');
      expect(users.first.samplesCount, 3);
      expect(
        VectorMath.cosineSimilarity(users.first.embedding, emb1),
        closeTo(1.0, 1e-6),
      );

      await db.deleteUser(saved.id);
      expect(await db.countUsers(), 0);
      await db.close();
    });
  });
}
