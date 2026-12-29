import 'package:material_ui/material_ui.dart';

import '../../data/models/biometric_user.dart';

/// Pantalla de administración de perfiles biométricos almacenados localmente (SQLite + AES-256-GCM).
class EnrolledUsersScreen extends StatelessWidget {
  const EnrolledUsersScreen({
    super.key,
    required this.users,
    required this.onDeleteUser,
    required this.onClearAll,
  });

  final List<BiometricUser> users;
  final ValueChanged<BiometricUser> onDeleteUser;
  final VoidCallback onClearAll;

  @override
  Widget build(BuildContext context) {
    if (users.isEmpty) {
      return const Center(
        child: Padding(
          padding: EdgeInsets.all(28),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Icon(Icons.lock_person_outlined, size: 52, color: Colors.white38),
              SizedBox(height: 12),
              Text(
                'Sin perfiles biométricos locales',
                style: TextStyle(fontSize: 16, fontWeight: FontWeight.w700),
              ),
              SizedBox(height: 6),
              Text(
                'Registra un rostro desde la pestaña "Biometría". '
                'Los embeddings se cifran con AES-256-GCM y clave en Android Keystore / iOS Keychain.',
                textAlign: TextAlign.center,
                style: TextStyle(fontSize: 12.5, color: Colors.white60),
              ),
            ],
          ),
        ),
      );
    }

    return ListView(
      padding: const EdgeInsets.fromLTRB(14, 12, 14, 24),
      children: [
        Row(
          children: [
            Text(
              'Perfiles cifrados (${users.length})',
              style: const TextStyle(fontSize: 15, fontWeight: FontWeight.w700),
            ),
            const Spacer(),
            TextButton.icon(
              onPressed: () => _confirmClearAll(context),
              icon: const Icon(Icons.delete_sweep_outlined, color: Color(0xFFFF5252)),
              label: const Text(
                'Borrar todos',
                style: TextStyle(color: Color(0xFFFF5252)),
              ),
            ),
          ],
        ),
        const SizedBox(height: 8),
        for (final u in users)
          Card(
            color: const Color(0xFF0C1017),
            shape: RoundedRectangleBorder(
              borderRadius: BorderRadius.circular(14),
              side: const BorderSide(color: Color(0xFF1E2634)),
            ),
            margin: const EdgeInsets.only(bottom: 10),
            child: ListTile(
              leading: CircleAvatar(
                backgroundColor: const Color(0xFF00E5FF).withValues(alpha: 0.16),
                child: Text(
                  u.name.isNotEmpty ? u.name[0].toUpperCase() : '?',
                  style: const TextStyle(
                    color: Color(0xFF00E5FF),
                    fontWeight: FontWeight.w700,
                  ),
                ),
              ),
              title: Text(
                u.name,
                style: const TextStyle(fontWeight: FontWeight.w700),
              ),
              subtitle: Text(
                'Embedding ${u.embeddingDim}D · ${u.samplesCount} muestras · AES-256-GCM\n'
                'Registrado: ${u.createdAt.toLocal().toString().split('.').first}',
                style: const TextStyle(fontSize: 11.5, color: Colors.white60),
              ),
              isThreeLine: true,
              trailing: IconButton(
                tooltip: 'Eliminar perfil',
                icon: const Icon(Icons.delete_outline, color: Color(0xFFFF8A80)),
                onPressed: () => onDeleteUser(u),
              ),
            ),
          ),
      ],
    );
  }

  Future<void> _confirmClearAll(BuildContext context) async {
    final ok = await showDialog<bool>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: const Color(0xFF10151E),
        title: const Text('¿Eliminar todos los perfiles?'),
        content: const Text(
          'Esta acción borra permanentemente todos los vectores biométricos locales.',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(false),
            child: const Text('Cancelar'),
          ),
          FilledButton(
            style: FilledButton.styleFrom(
              backgroundColor: const Color(0xFFC62828),
            ),
            onPressed: () => Navigator.of(ctx).pop(true),
            child: const Text('Eliminar todo'),
          ),
        ],
      ),
    );
    if (ok == true) onClearAll();
  }
}
