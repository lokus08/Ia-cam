import 'package:material_ui/material_ui.dart';

/// Diálogo obligatorio de consentimiento informado antes de activar cámara y micrófono.
class ConsentDisclaimerDialog extends StatefulWidget {
  const ConsentDisclaimerDialog({super.key});

  static Future<bool> show(BuildContext context) async {
    final result = await showDialog<bool>(
      context: context,
      barrierDismissible: false,
      builder: (_) => const ConsentDisclaimerDialog(),
    );
    return result ?? false;
  }

  @override
  State<ConsentDisclaimerDialog> createState() =>
      _ConsentDisclaimerDialogState();
}

class _ConsentDisclaimerDialogState extends State<ConsentDisclaimerDialog> {
  bool _accepted = false;

  @override
  Widget build(BuildContext context) {
    return AlertDialog(
      backgroundColor: const Color(0xFF10151E),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(18),
        side: const BorderSide(color: Color(0xFF263245)),
      ),
      title: const Row(
        children: [
          Icon(Icons.verified_user_outlined, color: Color(0xFF00E5FF)),
          SizedBox(width: 10),
          Expanded(
            child: Text(
              'Consentimiento Informado',
              style: TextStyle(fontSize: 18, fontWeight: FontWeight.w700),
            ),
          ),
        ],
      ),
      content: SingleChildScrollView(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            _bullet(
              Icons.wifi_off_rounded,
              'Procesamiento 100% Offline en tu dispositivo',
              'IA-Cam ejecuta toda la visión por computadora, biometría facial y transcripción de voz en español localmente, sin internet ni servidores externos.',
            ),
            const SizedBox(height: 10),
            _bullet(
              Icons.lock_outline_rounded,
              'Embeddings biométricos cifrados',
              'Los vectores faciales registrados se cifran con AES-256-GCM en SQLite local con clave en Keystore/Keychain. Puedes eliminarlos en cualquier momento.',
            ),
            const SizedBox(height: 10),
            _bullet(
              Icons.science_outlined,
              'Alcance experimental (no es detector de mentiras)',
              'El "Índice de Tensión / Carga Cognitiva" (EAR, micro-gestos, rPPG y prosodia vocal) es estrictamente orientativo. Nunca debe usarse como prueba de mentira, evaluación forense ni diagnóstico clínico.',
            ),
            const SizedBox(height: 10),
            _bullet(
              Icons.record_voice_over_outlined,
              'Consentimiento de terceros',
              'Si evalúas a otra persona con la cámara trasera o el micrófono, debes informarle previamente y contar con su autorización explícita.',
            ),
            const SizedBox(height: 14),
            CheckboxListTile(
              contentPadding: EdgeInsets.zero,
              controlAffinity: ListTileControlAffinity.leading,
              activeColor: const Color(0xFF00E5FF),
              value: _accepted,
              onChanged: (v) => setState(() => _accepted = v ?? false),
              title: const Text(
                'Comprendo que el índice de estrés es experimental/orientativo y cuento con consentimiento para usar cámara y micrófono.',
                style: TextStyle(fontSize: 12.5, height: 1.3),
              ),
            ),
          ],
        ),
      ),
      actions: [
        FilledButton(
          onPressed: _accepted ? () => Navigator.of(context).pop(true) : null,
          child: const Text('Aceptar y Continuar'),
        ),
      ],
    );
  }

  Widget _bullet(IconData icon, String title, String body) {
    return Row(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Icon(icon, size: 18, color: const Color(0xFF69F0AE)),
        const SizedBox(width: 8),
        Expanded(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              Text(
                title,
                style: const TextStyle(
                  fontWeight: FontWeight.w600,
                  fontSize: 13,
                  color: Colors.white,
                ),
              ),
              const SizedBox(height: 2),
              Text(
                body,
                style: TextStyle(
                  fontSize: 12,
                  height: 1.32,
                  color: Colors.white.withValues(alpha: 0.78),
                ),
              ),
            ],
          ),
        ),
      ],
    );
  }
}
