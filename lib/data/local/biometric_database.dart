import 'dart:convert';
import 'dart:typed_data';

import 'package:path/path.dart' as p;
import 'package:sqflite/sqflite.dart';

import '../../core/security/embedding_cipher.dart';
import '../models/biometric_user.dart';

/// Base de datos SQLite 100% local para perfiles biométricos con embeddings
/// cifrados en reposo mediante AES-256-GCM ([EmbeddingCipher]).
class BiometricDatabase {
  BiometricDatabase({
    EmbeddingCipher? cipher,
    this.customPath,
    this.databaseFactoryOverride,
  }) : _cipher = cipher ?? EmbeddingCipher();

  final EmbeddingCipher _cipher;
  final String? customPath;
  final DatabaseFactory? databaseFactoryOverride;

  static const String _dbName = 'ia_cam_biometrics.db';
  static const String _tableUsers = 'biometric_users';

  Database? _db;

  Future<Database> _open() async {
    if (_db != null && _db!.isOpen) return _db!;
    final factory = databaseFactoryOverride ?? databaseFactory;
    final dbPath = customPath ?? p.join(await factory.getDatabasesPath(), _dbName);

    _db = await factory.openDatabase(
      dbPath,
      options: OpenDatabaseOptions(
        version: 1,
        onCreate: (db, version) async {
          await db.execute('''
            CREATE TABLE $_tableUsers (
              id INTEGER PRIMARY KEY AUTOINCREMENT,
              name TEXT NOT NULL,
              created_at TEXT NOT NULL,
              samples_count INTEGER NOT NULL DEFAULT 1,
              notes TEXT NOT NULL DEFAULT '',
              embedding_dim INTEGER NOT NULL,
              cipher_text BLOB NOT NULL,
              nonce BLOB NOT NULL,
              mac BLOB NOT NULL
            )
          ''');
        },
      ),
    );
    return _db!;
  }

  /// Inserta un nuevo usuario cifrando su vector embedding con AES-256-GCM.
  Future<BiometricUser> insertUser({
    required String name,
    required Float32List embedding,
    int samplesCount = 1,
    String notes = '',
  }) async {
    final db = await _open();
    final trimmedName = name.trim();
    if (trimmedName.isEmpty) {
      throw ArgumentError('El nombre de usuario no puede estar vacío.');
    }
    final createdAt = DateTime.now().toUtc();
    final aad = utf8.encode('$trimmedName|${embedding.length}');
    final encrypted = await _cipher.encryptEmbedding(
      embedding,
      associatedData: aad,
    );

    final id = await db.insert(_tableUsers, <String, Object?>{
      'name': trimmedName,
      'created_at': createdAt.toIso8601String(),
      'samples_count': samplesCount,
      'notes': notes,
      'embedding_dim': embedding.length,
      'cipher_text': encrypted.cipherText,
      'nonce': encrypted.nonce,
      'mac': encrypted.mac,
    });

    return BiometricUser(
      id: id,
      name: trimmedName,
      embedding: Float32List.fromList(embedding),
      createdAt: createdAt,
      samplesCount: samplesCount,
      notes: notes,
    );
  }

  /// Carga y descifra todos los perfiles biométricos almacenados localmente.
  Future<List<BiometricUser>> getAllUsers() async {
    final db = await _open();
    final rows = await db.query(
      _tableUsers,
      orderBy: 'created_at DESC',
    );
    final users = <BiometricUser>[];
    for (final row in rows) {
      final name = row['name'] as String;
      final dim = row['embedding_dim'] as int;
      final aad = utf8.encode('$name|$dim');
      final embedding = await _cipher.decryptEmbedding(
        EncryptedEmbeddingPayload(
          cipherText: row['cipher_text'] as Uint8List,
          nonce: row['nonce'] as Uint8List,
          mac: row['mac'] as Uint8List,
        ),
        associatedData: aad,
      );
      users.add(
        BiometricUser(
          id: row['id'] as int,
          name: name,
          embedding: embedding,
          createdAt: DateTime.parse(row['created_at'] as String),
          samplesCount: row['samples_count'] as int? ?? 1,
          notes: row['notes'] as String? ?? '',
        ),
      );
    }
    return users;
  }

  /// Elimina un perfil biométrico local por ID.
  Future<int> deleteUser(int id) async {
    final db = await _open();
    return db.delete(_tableUsers, where: 'id = ?', whereArgs: <Object?>[id]);
  }

  /// Borra todos los perfiles locales (reset seguro).
  Future<int> clearAllUsers() async {
    final db = await _open();
    return db.delete(_tableUsers);
  }

  Future<int> countUsers() async {
    final db = await _open();
    final res = await db.rawQuery('SELECT COUNT(*) AS cnt FROM $_tableUsers');
    return Sqflite.firstIntValue(res) ?? 0;
  }

  Future<void> close() async {
    final db = _db;
    _db = null;
    if (db != null && db.isOpen) {
      await db.close();
    }
  }
}
