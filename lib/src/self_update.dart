import 'backend.dart';
import 'update_answer.dart';

/// Updates the app from a manifest on your server:
/// `{"versionCode": 9, "versionName": "1.5.0", "apk": "https://…", "sha256": "…"}`.
///
/// Only Android lets an app install its own update. Elsewhere a newer version
/// is found and [openStore] takes the user to it.
///
/// A copy that Google Play installed, or a build without the install
/// permission, is never updated by the app itself: Play is asked instead.
abstract final class SelfUpdate {
  static SelfUpdateBackend get _b => SelfUpdateBackend.instance;

  /// Looks for a newer version and, on Android, installs it. [force]:
  /// somebody asked for it, so try even when Android reports the permission as
  /// missing (some firmware reports it wrongly). [askStore] false: a copy from
  /// a store answers [UpdateResult.none] at once, without any request to it.
  static Future<UpdateAnswer> check(
    Uri manifest, {
    bool force = false,
    bool askStore = true,
    String userAgent = 'self_update',
  }) =>
      _b.check(
        manifest,
        force: force,
        askStore: askStore,
        userAgent: userAgent,
      );

  /// Whether the app updates this copy itself (not a store), and whether it
  /// may install now.
  static Future<({bool byApp, bool canInstall})> status() => _b.status();

  /// Opens the system's page for "install unknown apps"; true when it opened.
  static Future<bool> requestPermission() => _b.requestPermission();

  /// After [UpdateResult.inStore]: opens the place where the newer version is
  /// (Play, the App Store, your download page); on the web, loads the page
  /// again. True when it opened.
  static Future<bool> openStore() => _b.openStore();
}
