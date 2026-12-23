# self_update

Keeps an app up to date without a store: TVs, car units, boards, anything installed from an APK. The
same app from Google Play is updated by Play.

## Install
```sh
flutter pub add self_update
```
```dart
import 'package:self_update/self_update.dart';
```

## Quick start
1. Put a file on your server:
   ```json
   {"versionCode": 9, "versionName": "1.5.0", "apk": "https://example.com/app.apk", "sha256": "…"}
   ```
2. Check it, at start or when somebody presses a button:
   ```dart
   final answer = await SelfUpdate.check(Uri.parse('https://example.com/update.json'));
   switch (answer.result) {
     case UpdateResult.needsPermission: await SelfUpdate.requestPermission();
     case UpdateResult.inStore:         await SelfUpdate.openStore();
     case _:                            // none, installing, blocked, error, unsupported
   }
   ```
3. For Android add the permissions below.

Other platforms go in the same file, where you want them; any other key comes back in
`answer.manifest`:
```json
{"windows": {"versionName": "1.5.0", "url": "https://example.com/download"}, "linux": {…}}
```

## Platforms
| | A newer version is found in | Then |
|---|---|---|
| Android 7+, from an APK | your manifest | downloaded, verified, installed |
| Android, from Google Play | Play | `openStore`: Play's update screen |
| iOS, macOS | your manifest, else the App Store | `openStore`: its page |
| Windows, Linux | your manifest | `openStore`: your download page |
| Web | the `version.json` beside the page | `openStore`: loads the page again |

Installing by itself is Android only. For that on desktops see
[`auto_updater`](https://pub.dev/packages/auto_updater) or
[`desktop_updater`](https://pub.dev/packages/desktop_updater).

## Android: in your app's manifest
```xml
<uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />
<!-- Android 12+: later updates install without a question. -->
<uses-permission android:name="android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION" />
```
**Leave both out of a build for Google Play**: its policy forbids an app to update itself. Such a
build, and any copy Play installed, only asks Play.

## Know before use
- Android installs an update only over the same package name and the same signing key.
- `sha256` is optional; give it. Addresses must be https, redirects too.
- To open the app again after its own update, use `open_on_wake` with
  `AFTER_UPDATE` = `self_update/updating`.
- The app is closed while it is replaced: do not check while the user is in the middle of something.

## Tested
Every push runs all tests on Linux, Windows, macOS, a browser and Android 7 to 16, and fails when a line of
Dart, Kotlin or Swift was not run. (Browser code cannot be measured; it has a test for each way through it.)
Also by hand: a TV emulator with Android 14: found, downloaded, verified, installed and opened again. Google Play is
Google's own stand-in in the tests; its real answer to a real newer version has not been seen yet.

## Example
[`example/`](example) is a small app to run and copy from.

## Licence
MIT
