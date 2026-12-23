import 'dart:convert';

import 'package:flutter/foundation.dart';

/// How a check ended.
enum UpdateResult {
  /// This is the newest version.
  none,

  /// A newer version was downloaded and verified and is being installed. The
  /// app is about to be closed.
  installing,

  /// There is a newer version, but "install unknown apps" is not allowed.
  needsPermission,

  /// There is a newer version, but this device forbids installing for good.
  blocked,

  /// There is a newer version in the store or on your page; the app cannot
  /// install it, `SelfUpdate.openStore` goes there.
  inStore,

  /// The check failed; see [UpdateAnswer.why].
  error,

  /// No implementation for this platform.
  unsupported,
}

/// What a check found.
final class UpdateAnswer {
  /// Normally made by `SelfUpdate.check`.
  const UpdateAnswer({
    required this.result,
    this.version = '',
    this.why = '',
    this.manifest = const <String, Object?>{},
  });

  /// Reads the platform's answer.
  factory UpdateAnswer.fromMap(Map<String, String> m) => UpdateAnswer(
        result:
            UpdateResult.values.asNameMap()[m['result']] ?? UpdateResult.error,
        version: m['version'] ?? '',
        why: m['why'] ?? '',
        manifest: _read(m['manifest']),
      );

  static Map<String, Object?> _read(String? text) {
    if (text == null) return const <String, Object?>{};
    try {
      final Object? m = jsonDecode(text);
      return m is Map<String, Object?> ? m : const <String, Object?>{};
    } on FormatException catch (e) {
      debugPrint('self_update: the manifest is no JSON: $e');
      return const <String, Object?>{};
    }
  }

  /// How it ended.
  final UpdateResult result;

  /// The newer version's name, when there is one.
  final String version;

  /// A short code for an error or a missing permission, to show or to log.
  final String why;

  /// The whole manifest as it was read, so it can carry settings of your own.
  final Map<String, Object?> manifest;

  @override
  String toString() =>
      'UpdateAnswer(${result.name}, version: $version, why: $why)';
}
