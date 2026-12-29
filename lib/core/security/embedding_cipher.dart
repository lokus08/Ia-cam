import 'dart:convert';
import 'dart:math' as math;
import 'dart:typed_data';

import 'package:cryptography/cryptography.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';

import '../math/vector_math.dart';

/// Abstracción para almacenar la clave maestra de 256 bits (Keystore/Keychain en móvil,
/// implementación en memoria para pruebas unitarias).
abstract interface class MasterKeyStore {
  Future<String?> readKey(String alias);
  Future<void> writeKey(String alias, String base64Key);
}

/// Almacén respaldado por Android Keystore (StrongBox en S25 Ultra) / iOS Keychain.
class SecureMasterKeyStore implements MasterKeyStore {
  SecureMasterKeyStore({FlutterSecureStorage? storage})
      : _storage = storage ??
            const FlutterSecureStorage(
              aOptions: AndroidOptions(),
              iOptions: IOSOptions(
                accessibility: KeychainAccessibility.first_unlock_this_device,
              ),
            );

  final FlutterSecureStorage _storage;

  @override
  Future<String?> readKey(String alias) => _storage.read(key: alias);

  @override
  Future<void> writeKey(String alias, String base64Key) =>
      _storage.write(key: alias, value: base64Key);
}

/// Almacén en memoria exclusivamente para pruebas unitarias sin plataforma nativa.
class InMemoryMasterKeyStore implements MasterKeyStore {
  final Map<String, String> _keys = <String, String>{};

  @override
  Future<String?> readKey(String alias) async => _keys[alias];

  @override
  Future<void> writeKey(String alias, String base64Key) async {
    _keys[alias] = base64Key;
  }
}

/// Paquete cifrado autenticado (AES-256-GCM) para guardar un embedding en SQLite.
class EncryptedEmbeddingPayload {
  const EncryptedEmbeddingPayload({
    required this.cipherText,
    required this.nonce,
    required this.mac,
  });

  final Uint8List cipherText;
  final Uint8List nonce;
  final Uint8List mac;
}

/// Cifrado autenticado AES-256-GCM para vectores biométricos locales.
/// Protege la base SQLite en reposo usando una clave maestra en Keystore/Keychain.
class EmbeddingCipher {
  EmbeddingCipher({
    MasterKeyStore? keyStore,
    this.keyAlias = 'ia_cam_biometric_master_key_v1',
  }) : _keyStore = keyStore ?? SecureMasterKeyStore();

  final MasterKeyStore _keyStore;
  final String keyAlias;
  final AesGcm _aesGcm = AesGcm.with256bits();
  SecretKey? _cachedKey;

  Future<SecretKey> _getOrCreateKey() async {
    if (_cachedKey != null) return _cachedKey!;
    final existing = await _keyStore.readKey(keyAlias);
    if (existing != null && existing.isNotEmpty) {
      final raw = base64Decode(existing);
      if (raw.length == 32) {
        _cachedKey = SecretKey(raw);
        return _cachedKey!;
      }
    }
    final random = math.Random.secure();
    final keyBytes = Uint8List.fromList(
      List<int>.generate(32, (_) => random.nextInt(256)),
    );
    await _keyStore.writeKey(keyAlias, base64Encode(keyBytes));
    _cachedKey = SecretKey(keyBytes);
    return _cachedKey!;
  }

  /// Cifra un embedding L2-normalizado con AES-256-GCM y un nonce aleatorio de 96 bits.
  Future<EncryptedEmbeddingPayload> encryptEmbedding(
    Float32List embedding, {
    List<int> associatedData = const <int>[],
  }) async {
    final key = await _getOrCreateKey();
    final plainBytes = VectorMath.float32ToBytes(embedding);
    final nonce = _aesGcm.newNonce();
    final secretBox = await _aesGcm.encrypt(
      plainBytes,
      secretKey: key,
      nonce: nonce,
      aad: associatedData,
    );
    return EncryptedEmbeddingPayload(
      cipherText: Uint8List.fromList(secretBox.cipherText),
      nonce: Uint8List.fromList(secretBox.nonce),
      mac: Uint8List.fromList(secretBox.mac.bytes),
    );
  }

  /// Descifra y verifica integridad (MAC) de un embedding almacenado en SQLite.
  Future<Float32List> decryptEmbedding(
    EncryptedEmbeddingPayload payload, {
    List<int> associatedData = const <int>[],
  }) async {
    final key = await _getOrCreateKey();
    final box = SecretBox(
      payload.cipherText,
      nonce: payload.nonce,
      mac: Mac(payload.mac),
    );
    final clearBytes = await _aesGcm.decrypt(
      box,
      secretKey: key,
      aad: associatedData,
    );
    return VectorMath.bytesToFloat32(Uint8List.fromList(clearBytes));
  }
}
