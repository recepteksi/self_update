import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:self_update/self_update.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final List<MethodCall> calls = <MethodCall>[];
  final Uri url = Uri.parse('https://example.com/u.json');
  Map<String, String> answer = <String, String>{};

  setUp(() {
    calls.clear();
    debugDefaultTargetPlatformOverride = TargetPlatform.android;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(const MethodChannel('self_update'), (
      MethodCall c,
    ) async {
      calls.add(c);
      return switch (c.method) {
        'check' => answer,
        'status' => <String, bool>{'byApp': true, 'canInstall': false},
        _ => true,
      };
    });
  });
  tearDown(() => debugDefaultTargetPlatformOverride = null);

  test('an answer is read, with the settings the manifest carries', () async {
    answer = <String, String>{
      'result': 'installing',
      'version': '2.0',
      'manifest': '{"versionCode": 6, "rule": "winter"}',
    };
    final UpdateAnswer a = await SelfUpdate.check(url, force: true);
    expect((a.result, a.version), (UpdateResult.installing, '2.0'));
    expect(a.manifest['rule'], 'winter');
    expect(calls.single.arguments, <String, Object>{
      'url': '$url',
      'force': true,
      'askStore': true,
      'agent': 'self_update',
    });
  });

  test('an unknown answer or a broken manifest is no crash', () async {
    answer = <String, String>{'result': '?', 'manifest': '<html>'};
    final UpdateAnswer a = await SelfUpdate.check(url);
    expect(a.result, UpdateResult.error);
    expect(a.manifest, isEmpty);
  });

  test('status, the permission page and the store', () async {
    final ({bool byApp, bool canInstall}) s = await SelfUpdate.status();
    expect((s.byApp, s.canInstall), (true, false));
    expect(await SelfUpdate.requestPermission(), isTrue);
    expect(await SelfUpdate.openStore(), isTrue);
  });

  test('without a registered platform it says so', () async {
    debugDefaultTargetPlatformOverride = TargetPlatform.iOS;
    expect((await SelfUpdate.check(url)).result, UpdateResult.unsupported);
    expect((await SelfUpdate.status()).byApp, isFalse);
    expect(await SelfUpdate.openStore(), isFalse);
    expect(calls, isEmpty);
  });

  test('nobody asked, so nothing is forced', () async {
    answer = <String, String>{'result': 'none'};
    await SelfUpdate.check(url);
    expect((calls.single.arguments as Map<Object?, Object?>)['force'], isFalse);
  });

  test('without an answer nothing may be installed and nothing opened',
      () async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(
            const MethodChannel('self_update'), (_) async => null);
    expect(await SelfUpdate.status(), (byApp: false, canInstall: false));
    expect(await SelfUpdate.requestPermission(), isFalse);
    expect(await SelfUpdate.openStore(), isFalse);
    expect((await SelfUpdate.check(url)).result, UpdateResult.error);
  });
}
