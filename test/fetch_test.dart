@TestOn('linux || mac-os')
library;

import 'dart:convert';
import 'dart:io';

import 'package:app_host/app_host.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:self_update/self_update.dart';
import 'package:self_update/src/page_self_update.dart';

class _Host implements AppHostBackend {
  @override
  Future<HostInfo> info() async => const HostInfo(version: '1.0.0', id: 'x');

  @override
  Object? noSuchMethod(Invocation i) => super.noSuchMethod(i);
}

/// Trusts the test's own certificate, as a computer trusts a real one.
class _Trusting extends HttpOverrides {
  _Trusting(this.certificate);

  final List<int> certificate;

  @override
  HttpClient createHttpClient(SecurityContext? context) =>
      super.createHttpClient(
        SecurityContext()..setTrustedCertificatesBytes(certificate),
      );
}

/// The real way over the network, against an https server on this computer.
void main() {
  late HttpServer server;
  late HttpServer plain;
  final List<String?> agents = <String?>[];
  const Map<String, Object> newer = <String, Object>{
    'linux': <String, String>{
      'versionName': '2.0.0',
      'url': 'https://example.com/get',
    },
  };

  late List<int> certificate;
  late List<int> key;

  // Made for this run and thrown away: no key belongs in a repository.
  setUpAll(() async {
    final Directory dir = Directory.systemTemp.createTempSync('tls');
    final ProcessResult r = await Process.run('openssl', <String>[
      'req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-days', '2', //
      '-subj', '/CN=localhost', '-addext', 'subjectAltName=DNS:localhost',
      '-addext', 'extendedKeyUsage=serverAuth', // a Mac insists
      '-keyout', '${dir.path}/key.pem', '-out', '${dir.path}/cert.pem',
    ]);
    expect(r.exitCode, 0, reason: '${r.stderr}');
    certificate = File('${dir.path}/cert.pem').readAsBytesSync();
    key = File('${dir.path}/key.pem').readAsBytesSync();
    dir.deleteSync(recursive: true);
  });

  setUp(() async {
    AppHostBackend.instance = _Host();
    agents.clear();
    plain = await HttpServer.bind('localhost', 0);
    plain.listen((HttpRequest r) async {
      r.response.write(jsonEncode(newer));
      await r.response.close();
    });
    server = await HttpServer.bindSecure(
      'localhost',
      0,
      SecurityContext()
        ..useCertificateChainBytes(certificate)
        ..usePrivateKeyBytes(key),
    );
    server.listen((HttpRequest r) async {
      agents.add(r.headers.value('user-agent'));
      switch (r.uri.path) {
        case '/u.json':
          r.response.write(jsonEncode(newer));
        case '/moved':
          await r.response.redirect(Uri.parse('/u.json'));
          return;
        case '/plain':
          await r.response
              .redirect(Uri.parse('http://localhost:${plain.port}/u.json'));
          return;
        case '/huge':
          r.response.write('x' * ((1 << 20) + 1));
        case '/list':
          r.response.write('[]');
        case '/html':
          r.response.write('<html>');
        case _:
          r.response.statusCode = HttpStatus.notFound;
      }
      await r.response.close();
    });
  });
  tearDown(() async {
    await server.close(force: true);
    await plain.close(force: true);
  });

  Future<UpdateAnswer> ask(String path, {bool trusted = true}) {
    Future<UpdateAnswer> go() => PageSelfUpdate(platform: 'linux').check(
          Uri.parse('https://localhost:${server.port}$path'),
          force: false,
          askStore: true,
          userAgent: 'board/1',
        );
    return trusted
        ? HttpOverrides.runWithHttpOverrides(go, _Trusting(certificate))
        : go();
  }

  test('a manifest is read, also after a redirect', () async {
    expect((await ask('/u.json')).result, UpdateResult.inStore);
    expect(agents, <String>['board/1']);
    expect((await ask('/moved')).version, '2.0.0');
  });

  test('a redirect out of https is refused', () async {
    final UpdateAnswer a = await ask('/plain');
    expect((a.result, a.why), (UpdateResult.error, 'not https'));
  });

  test('every bad answer is an error with its reason', () async {
    for (final (String path, String why) in <(String, String)>[
      ('/none', 'http 404'),
      ('/huge', 'too long'),
      ('/list', 'manifest'),
      ('/html', 'FormatException'),
    ]) {
      final UpdateAnswer a = await ask(path);
      expect((a.result, a.why), (UpdateResult.error, why), reason: path);
    }
  });

  test('a certificate nobody vouches for is refused', () async {
    final UpdateAnswer a = await ask('/u.json', trusted: false);
    expect((a.result, a.why), (UpdateResult.error, 'HandshakeException'));
    expect(agents, isEmpty);
  });

  test('no server is an error, not a crash', () async {
    final UpdateAnswer a = await HttpOverrides.runWithHttpOverrides(
      () => PageSelfUpdate(platform: 'linux').check(
        Uri.parse('https://localhost:1/u.json'),
        force: false,
        askStore: true,
        userAgent: 'board/1',
      ),
      _Trusting(certificate),
    );
    expect((a.result, a.why), (UpdateResult.error, 'SocketException'));
    expect('$a', 'UpdateAnswer(error, version: , why: SocketException)');
  });

  test('outside Android nothing is installed, so nothing is allowed', () async {
    PageSelfUpdate.registerWith();
    expect(await SelfUpdate.requestPermission(), isFalse);
    expect(
      await SelfUpdate.status(),
      (byApp: false, canInstall: false),
    );
  });
}
