import 'channel_self_update.dart';
import 'update_answer.dart';

/// What a platform implements; `SelfUpdate` documents the methods.
abstract class SelfUpdateBackend {
  /// The one in use; Flutter registers the right one at start.
  static SelfUpdateBackend instance = ChannelSelfUpdate();

  /// See `SelfUpdate.check`.
  Future<UpdateAnswer> check(
    Uri manifest, {
    required bool force,
    required bool askStore,
    required String userAgent,
  });

  /// See `SelfUpdate.status`.
  Future<({bool byApp, bool canInstall})> status();

  /// See `SelfUpdate.requestPermission`.
  Future<bool> requestPermission();

  /// See `SelfUpdate.openStore`.
  Future<bool> openStore();
}
