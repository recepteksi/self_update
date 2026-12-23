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
}
