import 'package:app_host/app_host.dart';
import 'package:flutter_web_plugins/flutter_web_plugins.dart';
import 'package:web/web.dart' as web;

import 'backend.dart';
import 'update_answer.dart';

/// A page that stays open for days: when the `version.json` beside it is no
/// longer the one it started with, loading it again brings the new version.
/// The manifest is not read.
final class WebSelfUpdate extends SelfUpdateBackend {
  /// [reload] is for tests.
  WebSelfUpdate({void Function()? reload})
      : _reload = reload ?? (() => web.window.location.reload());

  /// Called by Flutter.
  static void registerWith(Registrar registrar) =>
      SelfUpdateBackend.instance = WebSelfUpdate();

  final void Function() _reload;

  // A moment later: the other plugins are registered then.
  final Future<HostInfo> _started = Future<HostInfo>.microtask(AppHost.info);

  @override
  Future<UpdateAnswer> check(
    Uri manifest, {
    required bool force,
    required bool askStore,
    required String userAgent,
  }) async {
    final String own = (await _started).version;
    final String now = (await AppHost.info()).version;
    if (own.isEmpty || now.isEmpty) {
      return const UpdateAnswer(
        result: UpdateResult.error,
        why: 'version.json',
      );
    }
    return own == now
        ? const UpdateAnswer(result: UpdateResult.none)
        : UpdateAnswer(result: UpdateResult.inStore, version: now);
  }

  @override
  Future<({bool byApp, bool canInstall})> status() async =>
      (byApp: false, canInstall: false);

  @override
  Future<bool> requestPermission() async => false;

  @override
  Future<bool> openStore() async {
    _reload();
    return true;
  }
}
