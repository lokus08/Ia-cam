import 'dart:async';

import 'package:material_ui/material_ui.dart';
import 'package:permission_handler/permission_handler.dart';

import '../../app/app_preferences.dart';
import '../../core/utils/vision_isolate.dart';
import '../../data/local/biometric_database.dart';
import '../../data/models/biometric_user.dart';
import '../../data/models/face_frame_analysis.dart';
import '../../data/models/liveness_result.dart';
import '../../data/models/recognition_result.dart';
import '../../data/models/stress_metrics.dart';
import '../../services/audio_prosody_service.dart';
import '../../services/biometric_auth_service.dart';
import '../../services/biometric_inference_service.dart';
import '../../services/camera_stream_service.dart';
import '../../services/face_detector_service.dart';
import '../../services/session_export_service.dart';
import '../../services/spanish_stt_service.dart';
import '../../services/stress_analyzer_service.dart';
import '../widgets/consent_disclaimer_dialog.dart';
import 'biometric_screen.dart';
import 'enrolled_users_screen.dart';
import 'settings_screen.dart';
import 'stress_dashboard_screen.dart';

/// Contenedor principal de 4 pestañas que comparte de forma eficiente la cámara,
/// el Worker Isolate y los servicios 100% offline.
class HomeShellScreen extends StatefulWidget {
  const HomeShellScreen({super.key});

  @override
  State<HomeShellScreen> createState() => _HomeShellScreenState();
}

class _HomeShellScreenState extends State<HomeShellScreen>
    with WidgetsBindingObserver {
  int _tabIndex = 0;
  bool _permissionsGranted = false;
  bool _bootstrapping = true;
  String? _bootError;

  AppPreferences? _prefs;
  late final VisionWorkerIsolate _visionIsolate;
  late final FaceDetectorService _faceDetector;
  late final CameraStreamService _cameraService;
  late final BiometricDatabase _database;
  late final LiteRtBiometricInferenceService _inferenceEngine;
  late final BiometricAuthService _authService;
  late final StressAnalyzerService _stressAnalyzer;
  late final SpanishSttService _sttService;
  late final AudioProsodyService _audioProsody;
  final SessionExportService _exportService = SessionExportService();

  StreamSubscription<DetectedFaceFrame?>? _frameSub;
  StreamSubscription<VocalSpeechMetrics>? _vocalSub;

  DetectedFaceFrame? _latestFace;
  RecognitionResult? _latestRecognition;
  StressMetricsSnapshot _latestMetrics = StressMetricsSnapshot.initial();
  VocalSpeechMetrics _latestVocal = VocalSpeechMetrics.empty;
  List<BiometricUser> _users = const <BiometricUser>[];

  bool _biometricVerifyBusy = false;
  bool _showMeshOverlay = true;
  bool _enableSpanishStt = true;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);

    _visionIsolate = VisionWorkerIsolate();
    _faceDetector = FaceDetectorService();
    _cameraService = CameraStreamService(
      faceDetector: _faceDetector,
      visionIsolate: _visionIsolate,
    );
    _database = BiometricDatabase();
    _inferenceEngine = LiteRtBiometricInferenceService();
    _authService = BiometricAuthService(
      inferenceEngine: _inferenceEngine,
      database: _database,
    );
    _stressAnalyzer = StressAnalyzerService();
    _sttService = SpanishSttService();
    _audioProsody = AudioProsodyService(sttService: _sttService);

    WidgetsBinding.instance.addPostFrameCallback((_) => _bootstrap());
  }

  Future<void> _bootstrap() async {
    try {
      final prefs = await AppPreferences.load();
      _prefs = prefs;
      _authService.cosineThreshold = prefs.cosineThreshold;
      _authService.livenessThreshold = prefs.livenessThreshold;
      _authService.setActiveChallenge(prefs.activeChallenge);
      _showMeshOverlay = prefs.showMeshOverlay;
      _enableSpanishStt = prefs.enableSpanishStt;

      // 1. Consentimiento informado obligatorio antes de abrir sensores
      if (!prefs.consentAccepted && mounted) {
        final accepted = await ConsentDisclaimerDialog.show(context);
        if (!accepted) {
          setState(() {
            _bootstrapping = false;
            _bootError =
                'Es necesario aceptar el consentimiento informado para activar cámara y micrófono.';
          });
          return;
        }
        await prefs.setConsentAccepted(true);
      }

      // 2. Permisos nativos de cámara y micrófono
      final statuses = await <Permission>[
        Permission.camera,
        Permission.microphone,
      ].request();

      final camOk = statuses[Permission.camera]?.isGranted ?? false;
      if (!camOk) {
        setState(() {
          _permissionsGranted = false;
          _bootstrapping = false;
          _bootError =
              'Permiso de cámara denegado. Habilítalo en los ajustes del sistema para usar IA-Cam.';
        });
        return;
      }

      _permissionsGranted = true;

      // 3. Cargar perfiles locales cifrados + modelos LiteRT + cámara en paralelo seguro
      await _authService.refreshUsersCache();
      _users = _authService.cachedUsers;

      await _inferenceEngine.initialize();
      await _cameraService.initialize(preferFrontCamera: true);
      _cameraService.setBiometricExtractionEnabled(_tabIndex == 0);

      _vocalSub = _audioProsody.metricsStream.listen((v) {
        _latestVocal = v;
      });
      _frameSub = _cameraService.frameStream.listen(_onFaceFrame);

      if (mounted) {
        setState(() {
          _bootstrapping = false;
          _bootError = null;
        });
      }
    } catch (e) {
      if (mounted) {
        setState(() {
          _bootstrapping = false;
          _bootError = 'Error al inicializar IA-Cam offline: $e';
        });
      }
    }
  }

  void _onFaceFrame(DetectedFaceFrame? face) {
    if (!mounted) return;
    _latestFace = face;

    if (face != null) {
      if (_tabIndex == 0) {
        // Actualizar desafío activo en cada frame y ejecutar inferencia biométrica cuando haya tensores
        _authService.updateActiveChallengeState(face);
        if (face.miniFasNetInput != null &&
            !_biometricVerifyBusy &&
            _inferenceEngine.isReady) {
          _runBiometricVerification(face);
        }
      } else if (_tabIndex == 1) {
        _latestMetrics = _stressAnalyzer.processFrame(
          face: face,
          vocal: _latestVocal,
        );
      }
    }

    setState(() {});
  }

  Future<void> _runBiometricVerification(DetectedFaceFrame face) async {
    _biometricVerifyBusy = true;
    try {
      final res = await _authService.verifyFrame(face);
      if (mounted) {
        setState(() => _latestRecognition = res);
      }
    } finally {
      _biometricVerifyBusy = false;
    }
  }

  void _onTabSelected(int index) {
    setState(() {
      _tabIndex = index;
      _cameraService.setBiometricExtractionEnabled(index == 0);
    });
    if (index == 2) {
      _refreshUsers();
    }
  }

  Future<void> _refreshUsers() async {
    await _authService.refreshUsersCache();
    if (mounted) {
      setState(() => _users = _authService.cachedUsers);
    }
  }

  Future<void> _toggleCamera() async {
    await _cameraService.toggleCamera();
    _stressAnalyzer.resetSession();
    if (mounted) setState(() {});
  }

  Future<void> _selectZoom(double zoom) async {
    await _cameraService.setZoomLevel(zoom);
    if (mounted) setState(() {});
  }

  Future<void> _toggleAeAfLock() async {
    final target = !_cameraService.isAeAfLocked;
    final ok = await _cameraService.setAeAfLock(target);
    if (!mounted) return;
    setState(() {});
    ScaffoldMessenger.of(context).showSnackBar(
      SnackBar(
        content: Text(
          ok
              ? (target
                  ? 'Exposición y enfoque bloqueados (AE/AF Lock) para estabilizar rPPG.'
                  : 'AE/AF devuelto a modo automático.')
              : 'Esta lente no soporta bloqueo AE/AF manual.',
        ),
        duration: const Duration(seconds: 2),
      ),
    );
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (!_permissionsGranted) return;
    if (state == AppLifecycleState.paused || state == AppLifecycleState.inactive) {
      unawaited(_cameraService.stopStream());
      unawaited(_audioProsody.stop());
    } else if (state == AppLifecycleState.resumed) {
      unawaited(_cameraService.startStream());
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    unawaited(_frameSub?.cancel());
    unawaited(_vocalSub?.cancel());
    unawaited(_cameraService.dispose());
    unawaited(_faceDetector.dispose());
    unawaited(_visionIsolate.dispose());
    unawaited(_inferenceEngine.dispose());
    unawaited(_audioProsody.dispose());
    _sttService.dispose();
    unawaited(_database.close());
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        backgroundColor: const Color(0xFF06080C),
        title: const Row(
          children: [
            Icon(Icons.remove_red_eye_outlined, color: Color(0xFF00E5FF), size: 22),
            SizedBox(width: 8),
            Text(
              'IA-Cam',
              style: TextStyle(fontWeight: FontWeight.w800, letterSpacing: 0.4),
            ),
            SizedBox(width: 8),
            DecoratedBox(
              decoration: BoxDecoration(
                color: Color(0xFF0D261D),
                borderRadius: BorderRadius.all(Radius.circular(12)),
              ),
              child: Padding(
                padding: EdgeInsets.symmetric(horizontal: 8, vertical: 2),
                child: Text(
                  'OFFLINE',
                  style: TextStyle(
                    fontSize: 10,
                    fontWeight: FontWeight.w700,
                    color: Color(0xFF69F0AE),
                  ),
                ),
              ),
            ),
          ],
        ),
      ),
      body: _buildBody(),
      bottomNavigationBar: NavigationBar(
        backgroundColor: const Color(0xFF0A0E15),
        indicatorColor: const Color(0xFF00E5FF).withValues(alpha: 0.18),
        selectedIndex: _tabIndex,
        onDestinationSelected: _onTabSelected,
        destinations: const [
          NavigationDestination(
            icon: Icon(Icons.verified_user_outlined),
            selectedIcon: Icon(Icons.verified_user, color: Color(0xFF00E5FF)),
            label: 'Biometría',
          ),
          NavigationDestination(
            icon: Icon(Icons.monitor_heart_outlined),
            selectedIcon: Icon(Icons.monitor_heart, color: Color(0xFF00E5FF)),
            label: 'Estrés & rPPG',
          ),
          NavigationDestination(
            icon: Icon(Icons.people_outline),
            selectedIcon: Icon(Icons.people, color: Color(0xFF00E5FF)),
            label: 'Perfiles',
          ),
          NavigationDestination(
            icon: Icon(Icons.tune_outlined),
            selectedIcon: Icon(Icons.tune, color: Color(0xFF00E5FF)),
            label: 'Ajustes',
          ),
        ],
      ),
    );
  }

  Widget _buildBody() {
    if (_bootstrapping) {
      return const Center(
        child: Column(
          mainAxisSize: MainAxisSize.min,
          children: [
            CircularProgressIndicator(color: Color(0xFF00E5FF)),
            SizedBox(height: 14),
            Text(
              'Inicializando pipeline LiteRT & Face Mesh 100% offline...',
              style: TextStyle(color: Colors.white70, fontSize: 13),
            ),
          ],
        ),
      );
    }

    if (_bootError != null) {
      return Center(
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              const Icon(Icons.error_outline, size: 48, color: Color(0xFFFFB74D)),
              const SizedBox(height: 12),
              Text(
                _bootError!,
                textAlign: TextAlign.center,
                style: const TextStyle(fontSize: 13.5, color: Colors.white70),
              ),
              const SizedBox(height: 16),
              FilledButton.icon(
                onPressed: () {
                  setState(() {
                    _bootstrapping = true;
                    _bootError = null;
                  });
                  _bootstrap();
                },
                icon: const Icon(Icons.refresh),
                label: const Text('Reintentar'),
              ),
            ],
          ),
        ),
      );
    }

    return IndexedStack(
      index: _tabIndex,
      children: [
        BiometricScreen(
          cameraService: _cameraService,
          authService: _authService,
          inferenceEngine: _inferenceEngine,
          latestFace: _latestFace,
          latestRecognition: _latestRecognition,
          showMesh: _showMeshOverlay,
          onToggleCamera: _toggleCamera,
          onSelectZoom: _selectZoom,
          onUsersChanged: _refreshUsers,
        ),
        StressDashboardScreen(
          cameraService: _cameraService,
          stressAnalyzer: _stressAnalyzer,
          audioProsody: _audioProsody,
          exportService: _exportService,
          latestFace: _latestFace,
          latestMetrics: _latestMetrics,
          showMesh: _showMeshOverlay,
          enableSpanishStt: _enableSpanishStt,
          onToggleCamera: _toggleCamera,
          onSelectZoom: _selectZoom,
          onToggleAeAfLock: _toggleAeAfLock,
        ),
        EnrolledUsersScreen(
          users: _users,
          onDeleteUser: (user) async {
            await _authService.deleteUser(user.id);
            await _refreshUsers();
          },
          onClearAll: () async {
            await _database.clearAllUsers();
            await _refreshUsers();
          },
        ),
        SettingsScreen(
          cosineThreshold: _authService.cosineThreshold,
          livenessThreshold: _authService.livenessThreshold,
          activeChallenge: _authService.activeChallenge,
          showMeshOverlay: _showMeshOverlay,
          enableSpanishStt: _enableSpanishStt,
          inferenceEngine: _inferenceEngine,
          sttService: _sttService,
          onCosineThresholdChanged: (v) {
            setState(() => _authService.cosineThreshold = v);
            unawaited(_prefs?.setCosineThreshold(v));
          },
          onLivenessThresholdChanged: (v) {
            setState(() => _authService.livenessThreshold = v);
            unawaited(_prefs?.setLivenessThreshold(v));
          },
          onActiveChallengeChanged: (ActiveLivenessChallenge c) {
            setState(() => _authService.setActiveChallenge(c));
            unawaited(_prefs?.setActiveChallenge(c));
          },
          onShowMeshChanged: (v) {
            setState(() => _showMeshOverlay = v);
            unawaited(_prefs?.setShowMeshOverlay(v));
          },
          onEnableSpanishSttChanged: (v) {
            setState(() => _enableSpanishStt = v);
            unawaited(_prefs?.setEnableSpanishStt(v));
          },
        ),
      ],
    );
  }
}
