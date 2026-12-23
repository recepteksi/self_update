@TestOn('vm')
library;

import 'dart:convert';
import 'dart:io';

import 'package:app_host/app_host.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:self_update/self_update.dart';
import 'package:self_update/src/page_self_update.dart';
import 'package:self_update/src/versions.dart';

class _Host implements AppHostBackend {
  final List<Uri> opened = <Uri>[];

  @override
  Future<HostInfo> info() async =>
      const HostInfo(version: '1.9.0', id: 'com.example.app');

  @override
  Future<bool> openUrl(Uri url) async {
    opened.add(url);
    return true;
  }

  @override
  Object? noSuchMethod(Invocation i) => super.noSuchMethod(i);
}

void main() {
  final Uri url = Uri.parse('https://example.com/u.json');
  late _Host host;
  late List<Uri> asked;

  setUp(() {
    AppHostBackend.instance = host = _Host();
    asked = <Uri>[];
  });

  Future<(PageSelfUpdate, UpdateAnswer)> check(
    String platform,
    Object? manifest, {
    Object? store,
    bool askStore = true,
    Uri? at,
  }) async {
    final PageSelfUpdate u = PageSelfUpdate(
      platform: platform,
      country: 'tr',
      fetch: (Uri to, String _) async {
        asked.add(to);
        final Object? a = to.host == 'itunes.apple.com' ? store : manifest;
        if (a == null) throw const HttpException('http 404');
        return jsonEncode(a);
      },
    );
    return (
      u,
      await u.check(
        at ?? url,
        force: false,
        askStore: askStore,
        userAgent: 'x',
      ),
    );
  }

  Map<String, Object?> page(String version, [String scheme = 'https']) =>
      <String, Object?>{
        'versionCode': 9,
        'windows': <String, String>{
          'versionName': version,
          'url': '$scheme://example.com/get',
        },
      };

  test('a newer version on the page is found and opened', () async {
    final (PageSelfUpdate u, UpdateAnswer a) = await check(
      'windows',
      page('1.10.0'),
    );
    expect((a.result, a.version), (UpdateResult.inStore, '1.10.0'));
    expect(a.manifest['versionCode'], 9);
    expect(await u.openStore(), isTrue);
    expect(host.opened.single.path, '/get');
  });

  test('nothing newer, nothing for this platform: none', () async {
    expect(
        (await check('windows', page('1.9.0'))).$2.result, UpdateResult.none);
    final (PageSelfUpdate u, UpdateAnswer a) = await check(
      'linux',
      page('2.0.0'),
    );
    expect(a.result, UpdateResult.none);
    expect(await u.openStore(), isFalse);
  });

  test('the App Store is asked for the bundle id, a Mac for its own', () async {
    final Object store = <String, Object?>{
      'results': <Object?>[
        <String, String>{
          'version': '2.0',
          'trackViewUrl': 'https://apps.apple.com/app/id1',
        },
      ],
    };
    final UpdateAnswer a = (await check('macos', page('3'), store: store)).$2;
    expect((a.result, a.version), (UpdateResult.inStore, '2.0'));
    expect(asked.last.queryParameters, <String, String>{
      'bundleId': 'com.example.app',
      'country': 'tr',
      'entity': 'macSoftware',
    });
    expect(
      (await check('ios', page('3'), store: store, askStore: false)).$2.result,
      UpdateResult.none,
    );
    expect(
      (await check(
        'ios',
        page('3'),
        store: <String, Object?>{'results': <Object?>[]},
      ))
          .$2
          .result,
      UpdateResult.none,
    );
  });

  test('only https, and a failure is an answer', () async {
    expect(
      (await check('windows', page('2', 'http'))).$2.result,
      UpdateResult.error,
    );
    asked.clear();
    final UpdateAnswer a = (await check(
      'windows',
      page('2'),
      at: Uri.parse('http://example.com/u.json'),
    ))
        .$2;
    expect((a.result, a.why), (UpdateResult.error, 'not https'));
    expect(asked, isEmpty);
    expect((await check('windows', null)).$2.why, 'http 404');
  });

  test('versions are numbers, not text', () {
    expect(isNewer('1.10.0', '1.9.9'), isTrue);
    expect(isNewer('1.9', '1.9.0'), isFalse);
    expect(isNewer('1.9.0', '1.9'), isFalse);
    expect(isNewer('1.9.1', '1.9'), isTrue);
    expect(isNewer('1.9', '1.9.1'), isFalse);
    expect(isNewer('1.9', '1.8.7'), isTrue);
    expect(isNewer('1.9.0+12', '1.9.0+3'), isFalse);
    expect(isNewer('2.0.0-beta', '1.9.9'), isTrue);
  });
}
