import 'package:material_ui/material_ui.dart';

import '../../data/models/face_frame_analysis.dart';
import '../../data/models/liveness_result.dart';
import '../../data/models/recognition_result.dart';
import '../../services/biometric_auth_service.dart';
import '../../services/biometric_inference_service.dart';
import '../../services/camera_stream_service.dart';
import '../widgets/camera_preview_card.dart';

/// Pantalla de Identificación Biométrica 1:N + Anti-Spoofing Híbrido + Registro Multi-Muestra.
class BiometricScreen extends StatefulWidget {
  const BiometricScreen({
    super.key,
    required this.cameraService,
    required this.authService,
    required this.inferenceEngine,
    required this.latestFace,
    required this.latestRecognition,
    required this.showMesh,
    required this.onToggleCamera,
    required this.onSelectZoom,
    required this.onUsersChanged,
  });

  final CameraStreamService cameraService;
  final BiometricAuthService authService;
  final BiometricInferenceEngine inferenceEngine;
  final DetectedFaceFrame? latestFace;
  final RecognitionResult? latestRecognition;
  final bool showMesh;
  final VoidCallback onToggleCamera;
  final ValueChanged<double> onSelectZoom;
  final VoidCallback onUsersChanged;

  @override
  State<BiometricScreen> createState() => _BiometricScreenState();
}

class _BiometricScreenState extends State<BiometricScreen> {
  final TextEditingController _nameController = TextEditingController();
  bool _enrolling = false;
  bool _capturingSample = false;
  EnrollmentProgress? _enrollProgress;

  @override
  void dispose() {
    _nameController.dispose();
    super.dispose();
  }

  Future<void> _openEnrollDialog() async {
    _nameController.clear();
    final name = await showDialog<String>(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: const Color(0xFF10151E),
        title: const Text('Registrar Nuevo Perfil Facial'),
        content: Column(
          mainAxisSize: MainAxisSize.min,
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            const Text(
              'Se capturarán 3 muestras válidas (con prueba de vida y Quality Gate) '
              'para guardar un embedding cifrado con AES-256-GCM en SQLite local.',
              style: TextStyle(fontSize: 12.5, color: Colors.white70),
            ),
            const SizedBox(height: 12),
            TextField(
              controller: _nameController,
              autofocus: true,
              textCapitalization: TextCapitalization.words,
              decoration: const InputDecoration(
                labelText: 'Nombre o identificador',
                hintText: 'Ej. Lucas Pérez',
                border: OutlineInputBorder(),
              ),
            ),
          ],
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.of(ctx).pop(),
            child: const Text('Cancelar'),
          ),
          FilledButton(
            onPressed: () {
              final value = _nameController.text.trim();
              if (value.isNotEmpty) Navigator.of(ctx).pop(value);
            },
            child: const Text('Iniciar Registro'),
          ),
        ],
      ),
    );

    if (name != null && name.isNotEmpty && mounted) {
      widget.authService.resetEnrollmentBuffer();
      widget.authService.resetLivenessSession();
      setState(() {
        _nameController.text = name;
        _enrolling = true;
        _enrollProgress = const EnrollmentProgress(
          capturedCount: 0,
          requiredCount: 3,
          statusMessage: 'Centra el rostro y pulsa "Capturar muestra" (3 veces).',
        );
      });
    }
  }

  Future<void> _captureNextSample() async {
    final face = widget.latestFace;
    if (face == null || _capturingSample) return;

    setState(() => _capturingSample = true);
    try {
      final progress = await widget.authService.captureEnrollmentSample(
        userName: _nameController.text.trim(),
        face: face,
      );
      if (!mounted) return;
      setState(() {
        _enrollProgress = progress;
        if (progress.isComplete) {
          _enrolling = false;
        }
      });
      if (progress.isComplete) {
        widget.onUsersChanged();
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(
            content: Text(progress.statusMessage),
            backgroundColor: const Color(0xFF1B5E20),
          ),
        );
      }
    } finally {
      if (mounted) setState(() => _capturingSample = false);
    }
  }

  @override
  Widget build(BuildContext context) {
    final rec = widget.latestRecognition;
    final liveness = rec?.liveness;
    final quality = widget.latestFace?.quality;

    return ListView(
      padding: const EdgeInsets.fromLTRB(14, 10, 14, 24),
      children: [
        CameraPreviewCard(
          cameraService: widget.cameraService,
          face: widget.latestFace,
          liveness: liveness,
          showMesh: widget.showMesh,
          showRppgRois: false,
          onToggleCamera: widget.onToggleCamera,
          onSelectZoom: widget.onSelectZoom,
          aspectRatio: 3 / 4,
        ),
        const SizedBox(height: 12),

        // Aviso si los modelos LiteRT no están inicializados aún
        if (!widget.inferenceEngine.isReady)
          _warningCard(
            widget.inferenceEngine.lastError ??
                'Cargando MiniFASNetV2 y MobileFaceNet locales...',
          ),

        // Tarjeta de Prueba de Vida (Anti-Spoofing Híbrido)
        _buildLivenessCard(liveness, quality),
        const SizedBox(height: 10),

        // Tarjeta de Verificación 1:N o Flujo de Registro Multi-Muestra
        if (_enrolling)
          _buildEnrollmentCard()
        else
          _buildVerificationCard(rec),

        const SizedBox(height: 12),
        Row(
          children: [
            Expanded(
              flex: 11,
              child: FilledButton.icon(
                onPressed: widget.inferenceEngine.isReady ? _openEnrollDialog : null,
                style: FilledButton.styleFrom(
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 12),
                ),
                icon: const Icon(Icons.person_add_alt_1_rounded, size: 18),
                label: const Text(
                  'Registrar Rostro',
                  maxLines: 1,
                  softWrap: false,
                  overflow: TextOverflow.ellipsis,
                ),
              ),
            ),
            const SizedBox(width: 8),
            Expanded(
              flex: 10,
              child: OutlinedButton.icon(
                onPressed: () {
                  widget.authService.resetLivenessSession();
                  ScaffoldMessenger.of(context).showSnackBar(
                    const SnackBar(
                      content: Text('Sesión de desafío anti-spoofing reiniciada.'),
                      duration: Duration(seconds: 2),
                    ),
                  );
                },
                style: OutlinedButton.styleFrom(
                  padding: const EdgeInsets.symmetric(horizontal: 10, vertical: 12),
                ),
                icon: const Icon(Icons.refresh_rounded, size: 18),
                label: const Text(
                  'Reset Liveness',
                  maxLines: 1,
                  softWrap: false,
                  overflow: TextOverflow.ellipsis,
                ),
              ),
            ),
          ],
        ),
      ],
    );
  }

  Widget _buildLivenessCard(LivenessResult? liveness, FaceQualityReport? quality) {
    final hasLiveness = liveness != null && liveness.inferenceTimeMs > 0;
    final isLive = hasLiveness && liveness.isLive;
    final color = !hasLiveness
        ? Colors.white54
        : (isLive ? const Color(0xFF00E676) : const Color(0xFFFF5252));

    return Container(
      padding: const EdgeInsets.all(12),
      decoration: BoxDecoration(
        color: const Color(0xFF0C1017),
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: color.withValues(alpha: 0.45)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(
                isLive ? Icons.verified_user_rounded : Icons.gpp_maybe_rounded,
                color: color,
                size: 20,
              ),
              const SizedBox(width: 8),
              Expanded(
                child: Text(
                  !hasLiveness
                      ? 'Anti-Spoofing: esperando rostro'
                      : (isLive ? 'PRUEBA DE VIDA APROBADA' : 'POSIBLE SPOOF / DESAFÍO PENDIENTE'),
                  style: TextStyle(
                    fontWeight: FontWeight.w700,
                    fontSize: 13,
                    color: color,
                  ),
                ),
              ),
              if (hasLiveness)
                Text(
                  '${(liveness.smoothedLiveScore * 100).toStringAsFixed(0)}% · ${liveness.inferenceTimeMs.toStringAsFixed(1)} ms',
                  style: const TextStyle(fontSize: 11.5, color: Colors.white70),
                ),
            ],
          ),
          const SizedBox(height: 6),
          Text(
            hasLiveness
                ? liveness.reason
                : 'Coloca un rostro frontal en el visor para validar con MiniFASNetV2.',
            style: const TextStyle(fontSize: 12, color: Colors.white70),
          ),
          if (quality != null) ...[
            const SizedBox(height: 6),
            Text(
              'Quality Gate: ${quality.summary} · Nitidez ${quality.blurVariance.toStringAsFixed(0)} · Luz ${quality.meanLuminance.toStringAsFixed(0)} · Reflejo ${(quality.specularGlareRatio * 100).toStringAsFixed(1)}%',
              style: TextStyle(
                fontSize: 11,
                color: quality.passed
                    ? const Color(0xFF69F0AE)
                    : const Color(0xFFFFAB40),
              ),
            ),
          ],
        ],
      ),
    );
  }

  Widget _buildVerificationCard(RecognitionResult? rec) {
    final matched = rec != null && rec.matched;
    final color = matched ? const Color(0xFF00E5FF) : const Color(0xFF2B3548);

    return Container(
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: const Color(0xFF0C1017),
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: color),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              Icon(
                matched ? Icons.face_retouching_natural : Icons.fingerprint,
                color: matched ? const Color(0xFF00E5FF) : Colors.white60,
              ),
              const SizedBox(width: 8),
              Expanded(
                child: Text(
                  matched
                      ? rec.matchedUser!.name
                      : 'Verificación 1:N (${widget.authService.cachedUsers.length} perfiles locales)',
                  style: const TextStyle(
                    fontWeight: FontWeight.w700,
                    fontSize: 15,
                  ),
                ),
              ),
              if (rec != null && !rec.spoofBlocked)
                Text(
                  '${(rec.similarity * 100).toStringAsFixed(1)}%',
                  style: TextStyle(
                    fontWeight: FontWeight.w800,
                    fontSize: 15,
                    color: matched ? const Color(0xFF00E676) : Colors.white70,
                  ),
                ),
            ],
          ),
          const SizedBox(height: 6),
          Text(
            rec?.message ??
                'Apunta la cámara al rostro para identificar contra los perfiles cifrados en dispositivo.',
            style: const TextStyle(fontSize: 12.5, color: Colors.white70),
          ),
          if (rec != null && rec.inferenceTimeMs > 0) ...[
            const SizedBox(height: 6),
            Text(
              'MobileFaceNet (${widget.inferenceEngine.embeddingDimension}D) · Umbral ${(rec.threshold * 100).toStringAsFixed(0)}% · Latencia total ${rec.inferenceTimeMs.toStringAsFixed(1)} ms',
              style: const TextStyle(fontSize: 11, color: Colors.white54),
            ),
          ],
        ],
      ),
    );
  }

  Widget _buildEnrollmentCard() {
    final p = _enrollProgress;
    return Container(
      padding: const EdgeInsets.all(14),
      decoration: BoxDecoration(
        color: const Color(0xFF0E1A24),
        borderRadius: BorderRadius.circular(14),
        border: Border.all(color: const Color(0xFF00E5FF)),
      ),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Row(
            children: [
              const Icon(Icons.camera_enhance_rounded, color: Color(0xFF00E5FF)),
              const SizedBox(width: 8),
              Expanded(
                child: Text(
                  'Registrando: ${_nameController.text}',
                  style: const TextStyle(fontWeight: FontWeight.w700, fontSize: 14.5),
                ),
              ),
              Text(
                '${p?.capturedCount ?? 0}/${p?.requiredCount ?? 3}',
                style: const TextStyle(
                  fontWeight: FontWeight.w700,
                  color: Color(0xFF00E5FF),
                ),
              ),
            ],
          ),
          const SizedBox(height: 8),
          LinearProgressIndicator(
            value: p?.fraction ?? 0,
            backgroundColor: Colors.white12,
            color: const Color(0xFF00E5FF),
            minHeight: 6,
            borderRadius: BorderRadius.circular(4),
          ),
          const SizedBox(height: 8),
          Text(
            p?.statusMessage ?? '',
            style: const TextStyle(fontSize: 12, color: Colors.white70),
          ),
          const SizedBox(height: 10),
          Row(
            children: [
              Expanded(
                child: FilledButton.icon(
                  onPressed: _capturingSample ? null : _captureNextSample,
                  icon: const Icon(Icons.add_a_photo_rounded, size: 18),
                  label: Text(_capturingSample ? 'Capturando...' : 'Capturar Muestra'),
                ),
              ),
              const SizedBox(width: 8),
              TextButton(
                onPressed: () {
                  widget.authService.resetEnrollmentBuffer();
                  setState(() => _enrolling = false);
                },
                child: const Text('Cancelar'),
              ),
            ],
          ),
        ],
      ),
    );
  }

  Widget _warningCard(String msg) {
    return Container(
      margin: const EdgeInsets.only(bottom: 10),
      padding: const EdgeInsets.all(10),
      decoration: BoxDecoration(
        color: const Color(0xFF261212),
        borderRadius: BorderRadius.circular(10),
        border: Border.all(color: const Color(0xFFFF5252).withValues(alpha: 0.6)),
      ),
      child: Text(
        msg,
        style: const TextStyle(fontSize: 12, color: Color(0xFFFFCDD2)),
      ),
    );
  }
}
