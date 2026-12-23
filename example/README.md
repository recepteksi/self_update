# self_update example

"Check for updates", with every way it can end. Give it your own file:
`flutter run --dart-define=MANIFEST=https://example.com/update.json`

```
cd example
flutter run            # or: flutter run -d chrome, -d macos, -d windows, -d linux
```
The code is one file: [`lib/main.dart`](lib/main.dart).
