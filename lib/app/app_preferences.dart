import 'package:shared_preferences/shared_preferences.dart';

import '../core/constants/model_constants.dart';
import '../data/models/liveness_result.dart';

/// Preferencias locales persistentes 100% offline (umbral biométrico, desafío activo,
/// consentimiento informado y preferencias del panel).
class AppPreferences {
  AppPreferences._(this._prefs);

  final SharedPreferences _prefs;

  static const _kConsentAccepted = 'ia_cam_consent_accepted_v1';
  static const _kCosineThreshold = 'ia_cam_cosine_threshold';
  static const _kLivenessThreshold = 'ia_cam_liveness_threshold';
  static const _kActiveChallenge = 'ia_cam_active_challenge';
  static const _kShowMeshOverlay = 'ia_cam_show_mesh_overlay';
  static const _kEnableSpanishStt = 'ia_cam_enable_spanish_stt';

  static Future<AppPreferences> load() async {
    final prefs = await SharedPreferences.getInstance();
    return AppPreferences._(prefs);
  }

  bool get consentAccepted => _prefs.getBool(_kConsentAccepted) ?? false;
  Future<void> setConsentAccepted(bool value) =>
      _prefs.setBool(_kConsentAccepted, value);

  double get cosineThreshold =>
      _prefs.getDouble(_kCosineThreshold) ?? ModelConstants.defaultCosineThreshold;
  Future<void> setCosineThreshold(double value) =>
      _prefs.setDouble(_kCosineThreshold, value.clamp(0.40, 0.90));

  double get livenessThreshold =>
      _prefs.getDouble(_kLivenessThreshold) ??
      ModelConstants.defaultLivenessThreshold;
  Future<void> setLivenessThreshold(double value) =>
      _prefs.setDouble(_kLivenessThreshold, value.clamp(0.50, 0.95));

  ActiveLivenessChallenge get activeChallenge {
    final idx = _prefs.getInt(_kActiveChallenge) ?? 0;
    if (idx < 0 || idx >= ActiveLivenessChallenge.values.length) {
      return ActiveLivenessChallenge.none;
    }
    return ActiveLivenessChallenge.values[idx];
  }

  Future<void> setActiveChallenge(ActiveLivenessChallenge value) =>
      _prefs.setInt(_kActiveChallenge, value.index);

  bool get showMeshOverlay => _prefs.getBool(_kShowMeshOverlay) ?? true;
  Future<void> setShowMeshOverlay(bool value) =>
      _prefs.setBool(_kShowMeshOverlay, value);

  bool get enableSpanishStt => _prefs.getBool(_kEnableSpanishStt) ?? true;
  Future<void> setEnableSpanishStt(bool value) =>
      _prefs.setBool(_kEnableSpanishStt, value);
}
