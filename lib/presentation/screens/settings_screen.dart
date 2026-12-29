import 'package:material_ui/material_ui.dart';

import '../../data/models/liveness_result.dart';
import '../../services/biometric_inference_service.dart';
import '../../services/spanish_stt_service.dart';
import '../widgets/ethical_banner.dart';

/// Ajustes locales y diagnóstico de aceleración de hardware (Galaxy S25 Ultra Adreno 830 / Offline puro).
class SettingsScreen extends StatelessWidget {
  const SettingsScreen({
    super.key,
    required this.cosineThreshold,
    required this.livenessThreshold,
    required this.activeChallenge,
    required this.showMeshOverlay,
    required this.enableSpanishStt,
    required this.inferenceEngine,
    required this.sttService,
    required this.onCosineThresholdChanged,
    required this.onLivenessThresholdChanged,
    required this.onActiveChallengeChanged,
    required this.onShowMeshChanged,
    required this.onEnableSpanishSttChanged,
  });

  final double cosineThreshold;
  final double livenessThreshold;
  final ActiveLivenessChallenge activeChallenge;
  final bool showMeshOverlay;
  final bool enableSpanishStt;
  final BiometricInferenceEngine inferenceEngine;
  final SpanishSttService sttService;
  final ValueChanged<double> onCosineThresholdChanged;
  final ValueChanged<double> onLivenessThresholdChanged;
  final ValueChanged<ActiveLivenessChallenge> onActiveChallengeChanged;
  final ValueChanged<bool> onShowMeshChanged;
  final ValueChanged<bool> onEnableSpanishSttChanged;

  @override
  Widget build(BuildContext context) {
    return ListView(
      padding: const EdgeInsets.fromLTRB(14, 12, 14, 28),
      children: [
        const EthicalBanner(),
        const SizedBox(height: 12),

        // Insignia de privacidad 100% Offline Puro
        Container(
          padding: const EdgeInsets.all(14),
          decoration: BoxDecoration(
            color: const Color(0xFF0A1B14),
            borderRadius: BorderRadius.circular(14),
            border: Border.all(
              color: const Color(0xFF00E676).withValues(alpha: 0.45),
            ),
          ),
          child: const Row(
            children: [
              Icon(Icons.wifi_off_rounded, color: Color(0xFF00E676), size: 24),
              SizedBox(width: 12),
              Expanded(
                child: Column(
                  crossAxisAlignment: CrossAxisAlignment.start,
                  children: [
                    Text(
                      'Modo 100% Offline Puro (Costo \$0)',
                      style: TextStyle(
                        fontWeight: FontWeight.w700,
                        fontSize: 13.5,
                        color: Color(0xFF69F0AE),
                      ),
                    ),
                    SizedBox(height: 3),
                    Text(
                      'Sin SDKs cloud, sin API keys ni permiso INTERNET en APK release. '
                      'Todos los modelos corren localmente en tu Galaxy S25 Ultra / dispositivo.',
                      style: TextStyle(fontSize: 11.8, color: Colors.white70),
                    ),
                  ],
                ),
              ),
            ],
          ),
        ),
        const SizedBox(height: 14),

        _sectionCard(
          title: 'Umbrales Biométricos y Anti-Spoofing',
          children: [
            _sliderRow(
              label: 'Umbral de Similitud Coseno (MobileFaceNet)',
              valueLabel: cosineThreshold.toStringAsFixed(2),
              value: cosineThreshold,
              min: 0.40,
              max: 0.90,
              divisions: 50,
              onChanged: onCosineThresholdChanged,
            ),
            const Divider(color: Colors.white12),
            _sliderRow(
              label: 'Umbral Prueba de Vida (MiniFASNetV2)',
              valueLabel: '${(livenessThreshold * 100).round()}%',
              value: livenessThreshold,
              min: 0.50,
              max: 0.95,
              divisions: 45,
              onChanged: onLivenessThresholdChanged,
            ),
            const Divider(color: Colors.white12),
            const SizedBox(height: 4),
            const Text(
              'Desafío Activo Anti-Spoofing (Híbrido)',
              style: TextStyle(fontSize: 12.5, fontWeight: FontWeight.w600),
            ),
            const SizedBox(height: 6),
            SegmentedButton<ActiveLivenessChallenge>(
              segments: const [
                ButtonSegment(
                  value: ActiveLivenessChallenge.none,
                  label: Text('Pasivo', style: TextStyle(fontSize: 11.5)),
                ),
                ButtonSegment(
                  value: ActiveLivenessChallenge.blink,
                  label: Text('Parpadeo', style: TextStyle(fontSize: 11.5)),
                ),
                ButtonSegment(
                  value: ActiveLivenessChallenge.turnHead,
                  label: Text('Giro', style: TextStyle(fontSize: 11.5)),
                ),
              ],
              selected: {activeChallenge},
              onSelectionChanged: (set) {
                if (set.isNotEmpty) onActiveChallengeChanged(set.first);
              },
            ),
          ],
        ),
        const SizedBox(height: 12),

        _sectionCard(
          title: 'Visualización y Audio Offline',
          children: [
            SwitchListTile(
              contentPadding: EdgeInsets.zero,
              title: const Text('Mostrar Malla 468 puntos e Iris'),
              subtitle: const Text(
                'Overlay en vivo sobre el visor (aislado en RepaintBoundary)',
                style: TextStyle(fontSize: 11.5, color: Colors.white60),
              ),
              value: showMeshOverlay,
              onChanged: onShowMeshChanged,
            ),
            SwitchListTile(
              contentPadding: EdgeInsets.zero,
              title: const Text('Transcripción STT Español Offline'),
              subtitle: const Text(
                'Moonshine Base ES cuantizado vía sherpa_onnx (WPM + vacilaciones)',
                style: TextStyle(fontSize: 11.5, color: Colors.white60),
              ),
              value: enableSpanishStt,
              onChanged: onEnableSpanishSttChanged,
            ),
          ],
        ),
        const SizedBox(height: 12),

        _sectionCard(
          title: 'Diagnóstico de Hardware & Modelos On-Device',
          children: [
            _diagRow('MiniFASNetV2 (Anti-Spoof)', inferenceEngine.miniFasNetBackend),
            _diagRow(
              'MobileFaceNet (${inferenceEngine.embeddingDimension}D)',
              inferenceEngine.mobileFaceNetBackend,
            ),
            _diagRow(
              'STT Español (sherpa_onnx)',
              sttService.isReady
                  ? 'Moonshine Base ES activo (4 hilos CPU)'
                  : (sttService.lastError ?? 'Se carga al activar micrófono'),
            ),
            _diagRow('Cifrado SQLite local', 'AES-256-GCM + Keystore/Keychain'),
          ],
        ),
      ],
    );
  }

  Widget _sectionCard({
    required String title,
    required List<Widget> children,
  }) {
    return Container(
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: const Color(0xFF0C1017),
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: const Color(0xFF1E2634)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text(
            title,
            style: const TextStyle(
              fontWeight: FontWeight.w700,
              fontSize: 13.5,
              color: Color(0xFF00E5FF),
            ),
          ),
          const SizedBox(height: 10),
          ...children,
        ],
      ),
    );
  }

  Widget _sliderRow({
    required String label,
    required String valueLabel,
    required double value,
    required double min,
    required double max,
    required int divisions,
    required ValueChanged<double> onChanged,
  }) {
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Row(
          children: [
            Expanded(
              child: Text(label, style: const TextStyle(fontSize: 12.5)),
            ),
            Text(
              valueLabel,
              style: const TextStyle(
                fontWeight: FontWeight.w700,
                color: Color(0xFF00E5FF),
              ),
            ),
          ],
        ),
        Slider(
          value: value.clamp(min, max),
          min: min,
          max: max,
          divisions: divisions,
          onChanged: onChanged,
        ),
      ],
    );
  }

  Widget _diagRow(String k, String v) {
    return Padding(
      padding: const EdgeInsets.only(bottom: 6),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Expanded(
            flex: 4,
            child: Text(
              k,
              style: const TextStyle(fontSize: 12, color: Colors.white60),
            ),
          ),
          Expanded(
            flex: 6,
            child: Text(
              v,
              textAlign: TextAlign.right,
              style: const TextStyle(fontSize: 12, fontWeight: FontWeight.w600),
            ),
          ),
        ],
      ),
    );
  }
}
