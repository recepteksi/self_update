import 'dart:convert';
import 'dart:io';

import 'package:app_host/app_host.dart';
import 'package:flutter/foundation.dart';

import 'backend.dart';
import 'update_answer.dart';
import 'versions.dart';

/// Reads an https address; replaced in tests.
typedef Fetch = Future<String> Function(Uri url, String userAgent);

/// iOS, macOS, Windows and Linux: finds a newer version and opens its page.
///
/// The manifest may carry an entry for the platform,
/// `"windows": {"versionName": "1.5.0", "url": "https://…"}`. Without one,
/// Apple's App Store is asked for the app's bundle id.
final class PageSelfUpdate extends SelfUpdateBackend {
  /// The arguments are for tests.
  PageSelfUpdate({Fetch? fetch, String? platform, String? country})
      : _fetch = fetch ?? _get,
        _platform = platform ?? Platform.operatingSystem,
        _country =
            country ?? PlatformDispatcher.instance.locale.countryCode ?? 'us';

  /// Called by Flutter.
  static void registerWith() => SelfUpdateBackend.instance = PageSelfUpdate();

  static const Duration _patience = Duration(seconds: 15);
  static const int _most = 1 << 20;

  final Fetch _fetch;
  final String _platform;
  final String _country;
  Uri? _page;

  static Future<String> _get(Uri url, String userAgent) async {
    final HttpClient client = HttpClient()
      ..connectionTimeout = _patience
      ..userAgent = userAgent;
    try {
      return await () async {
        final HttpClientResponse r = await (await client.getUrl(url)).close();
        // A redirect may not leave https either.
        if (r.redirects.any((RedirectInfo i) => i.location.isScheme('http'))) {
          throw const HttpException('not https');
        }
        if (r.statusCode != HttpStatus.ok) {
          throw HttpException('http ${r.statusCode}');
        }
        final StringBuffer text = StringBuffer();
        await for (final String part in r.transform(utf8.decoder)) {
          text.write(part);
          if (text.length > _most) throw const HttpException('too long');
        }
        return '$text';
      }()
          .timeout(_patience);
    } finally {
      client.close(force: true);
    }
  }

  @override
  Future<UpdateAnswer> check(
    Uri manifest, {
    required bool force,
    required bool askStore,
    required String userAgent,
  }) async {
    if (!manifest.isScheme('https')) return _error('not https');
    _page = null;
    try {
      final HostInfo own = await AppHost.info();
      final Object? read = jsonDecode(await _fetch(manifest, userAgent));
      if (read is! Map<String, Object?>) return _error('manifest');
      final ({String version, Uri page})? there = switch (read[_platform]) {
        {'versionName': final String v, 'url': final String u} => (
            version: v,
            page: Uri.parse(u),
          ),
        _ when askStore && (_platform == 'ios' || _platform == 'macos') =>
          await _appStore(own.id, userAgent),
        _ => null,
      };
      if (there == null ||
          own.version.isEmpty ||
          !isNewer(there.version, own.version)) {
        return UpdateAnswer(result: UpdateResult.none, manifest: read);
      }
      if (!there.page.isScheme('https')) return _error('not https');
      _page = there.page;
      return UpdateAnswer(
        result: UpdateResult.inStore,
        version: there.version,
        manifest: read,
      );
    } on Exception catch (e) {
      debugPrint('self_update: $e');
      return _error(e is HttpException ? e.message : '${e.runtimeType}');
    }
  }

  // Apple's public lookup; it can be up to a day behind.
  Future<({String version, Uri page})?> _appStore(
    String id,
    String userAgent,
  ) async {
    final Object? read = jsonDecode(
      await _fetch(
        Uri.https('itunes.apple.com', '/lookup', <String, String>{
          'bundleId': id,
          'country': _country,
          if (_platform == 'macos') 'entity': 'macSoftware',
        }),
        userAgent,
      ),
    );
    return switch (read) {
      {
        'results': [
          {'version': final String v, 'trackViewUrl': final String u},
          ...,
        ],
      } =>
        (version: v, page: Uri.parse(u)),
      _ => null,
    };
  }

  static UpdateAnswer _error(String why) =>
      UpdateAnswer(result: UpdateResult.error, why: why);

  @override
  Future<({bool byApp, bool canInstall})> status() async =>
      (byApp: false, canInstall: false);

  @override
  Future<bool> requestPermission() async => false;

  @override
  Future<bool> openStore() async {
    final Uri? page = _page;
    return page != null && await AppHost.openUrl(page);
  }
}
