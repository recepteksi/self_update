import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

import 'backend.dart';
import 'update_answer.dart';

/// Android (Kotlin).
final class ChannelSelfUpdate extends SelfUpdateBackend {
  static const MethodChannel _channel = MethodChannel('self_update');

  static bool get _supported =>
      !kIsWeb && defaultTargetPlatform == TargetPlatform.android;

  @override
  Future<UpdateAnswer> check(
    Uri manifest, {
    required bool force,
    required bool askStore,
    required String userAgent,
  }) async {
    if (!_supported) {
      return const UpdateAnswer(result: UpdateResult.unsupported);
    }
    final Map<String, String>? m = await _channel
        .invokeMapMethod<String, String>('check', <String, Object>{
      'url': '$manifest',
      'force': force,
      'askStore': askStore,
      'agent': userAgent,
    });
    return UpdateAnswer.fromMap(m ?? const <String, String>{});
  }

  @override
  Future<({bool byApp, bool canInstall})> status() async {
    final Map<String, bool>? m = _supported
        ? await _channel.invokeMapMethod<String, bool>('status')
        : null;
    return (byApp: m?['byApp'] ?? false, canInstall: m?['canInstall'] ?? false);
  }

  @override
  Future<bool> requestPermission() async =>
      _supported &&
      (await _channel.invokeMethod<bool>('requestPermission') ?? false);

  @override
  Future<bool> openStore() async =>
      _supported && (await _channel.invokeMethod<bool>('openStore') ?? false);
}
