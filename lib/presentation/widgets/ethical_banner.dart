import 'package:material_ui/material_ui.dart';

/// Aviso ético permanente en pantalla para evitar interpretaciones forenses o veredictos absolutos.
class EthicalBanner extends StatelessWidget {
  const EthicalBanner({super.key, this.compact = false});

  final bool compact;

  @override
  Widget build(BuildContext context) {
    return Container(
      width: double.infinity,
      padding: EdgeInsets.symmetric(
        horizontal: 12,
        vertical: compact ? 6 : 8,
      ),
      decoration: BoxDecoration(
        color: const Color(0xFF1F190D),
        border: Border.all(
          color: const Color(0xFFFFB74D).withValues(alpha: 0.45),
        ),
        borderRadius: BorderRadius.circular(10),
      ),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          const Padding(
            padding: EdgeInsets.only(top: 1),
            child: Icon(
              Icons.info_outline_rounded,
              size: 16,
              color: Color(0xFFFFB74D),
            ),
          ),
          const SizedBox(width: 8),
          Expanded(
            child: Text(
              compact
                  ? 'Indicador experimental de tensión/carga cognitiva · No es un detector de mentiras · 100% Offline'
                  : 'AVISO ORIENTATIVO (100% OFFLINE): Estas métricas estiman tensión fisiológica y carga cognitiva de forma experimental. Nunca constituyen un veredicto de veracidad o engaño ni un diagnóstico médico.',
              style: const TextStyle(
                fontSize: 11.5,
                height: 1.3,
                color: Color(0xFFFFE0B2),
              ),
            ),
          ),
        ],
      ),
    );
  }
}
