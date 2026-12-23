import 'package:material_ui/material_ui.dart';
import 'package:self_update/self_update.dart';

void main() => runApp(const MaterialApp(home: UpdatePage()));

/// Where your update.json is:
/// `flutter run --dart-define=MANIFEST=https://example.com/update.json`.
const String _manifest = String.fromEnvironment(
  'MANIFEST',
  defaultValue: 'https://example.com/update.json',
);

/// "Check for updates", with every way it can end.
class UpdatePage extends StatefulWidget {
  /// The only screen.
  const UpdatePage({super.key});

  @override
  State<UpdatePage> createState() => _UpdatePageState();
}

class _UpdatePageState extends State<UpdatePage> {
  UpdateAnswer? _answer;
  bool _busy = false;

  Future<void> _check() async {
    setState(() => _busy = true);
    final UpdateAnswer a = await SelfUpdate.check(
      Uri.parse(_manifest),
      force: true, // somebody pressed the button
    );
    if (!mounted) return;
    setState(() {
      _busy = false;
      _answer = a;
    });
  }

  String get _text => switch (_answer) {
    null => '',
    UpdateAnswer(
      :final UpdateResult result,
      :final String version,
      why: final String why,
    ) =>
      switch (result) {
        UpdateResult.none => 'This is the newest version.',
        UpdateResult.installing => 'Installing $version…',
        UpdateResult.needsPermission => 'Allow this app to install $version.',
        UpdateResult.blocked => 'This device does not allow installing.',
        UpdateResult.inStore => 'Version $version is there.',
        UpdateResult.error => 'The check failed: $why',
        UpdateResult.unsupported => 'Not possible on this platform.',
      },
  };

  @override
  Widget build(BuildContext context) => Scaffold(
    appBar: AppBar(title: const Text('self_update')),
    body: Center(
      child: Column(
        mainAxisSize: MainAxisSize.min,
        spacing: 16,
        children: <Widget>[
          FilledButton(
            onPressed: _busy ? null : _check,
            child: Text(_busy ? 'Checking…' : 'Check for updates'),
          ),
          Text(_text),
          if (_answer?.result == UpdateResult.needsPermission)
            const TextButton(
              onPressed: SelfUpdate.requestPermission,
              child: Text('Open the permission page'),
            ),
          if (_answer?.result == UpdateResult.inStore)
            const TextButton(
              onPressed: SelfUpdate.openStore,
              child: Text('Get it'),
            ),
        ],
      ),
    ),
  );
}
