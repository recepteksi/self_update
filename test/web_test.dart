@TestOn('browser')
library;

import 'package:app_host/app_host.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_web_plugins/flutter_web_plugins.dart';
import 'package:self_update/self_update.dart';
import 'package:self_update/src/web_self_update.dart';

class _Host implements AppHostBackend {
  String version = '1.0';

  @override
  Future<HostInfo> info() async => HostInfo(version: version);

  @override
  Object? noSuchMethod(Invocation i) => super.noSuchMethod(i);
}

void main() {
  test('a new version beside the open page is found', () async {
    final _Host host = _Host();
    AppHostBackend.instance = host;
    WebSelfUpdate.registerWith(webPluginRegistrar);
    final Uri any = Uri.parse('https://example.com/u.json');
    expect((await SelfUpdate.check(any)).result, UpdateResult.none);
    host.version = '1.1';
    final UpdateAnswer a = await SelfUpdate.check(any);
    expect((a.result, a.version), (UpdateResult.inStore, '1.1'));
    host.version = '';
    expect((await SelfUpdate.check(any)).result, UpdateResult.error);
  });

  test('the new version comes by loading the page again', () async {
    AppHostBackend.instance = _Host();
    int reloads = 0;
    SelfUpdateBackend.instance = WebSelfUpdate(reload: () => reloads++);
    expect(await SelfUpdate.openStore(), isTrue);
    expect(reloads, 1);
    expect(await SelfUpdate.status(), (byApp: false, canInstall: false));
    expect(await SelfUpdate.requestPermission(), isFalse);
  });

  test('a page that never knew its version cannot tell', () async {
    AppHostBackend.instance = _Host()..version = '';
    WebSelfUpdate.registerWith(webPluginRegistrar);
    final UpdateAnswer a =
        await SelfUpdate.check(Uri.parse('https://example.com/u.json'));
    expect((a.result, a.why), (UpdateResult.error, 'version.json'));
  });
}
