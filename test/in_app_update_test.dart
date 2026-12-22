import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:in_app_update/in_app_update.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const methodChannel = MethodChannel('de.ffuf.in_app_update/methods');
  const eventChannel = EventChannel('de.ffuf.in_app_update/stateEvents');

  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

  // The plugin never closes the event stream, so the tests don't either.
  MockStreamHandlerEventSink? sink;

  Map<String, Object?> installStateEvent({
    required int status,
    int errorCode = 0,
    int bytesDownloaded = 0,
    int totalBytesToDownload = 0,
  }) => {
    'installStatus': status,
    'installErrorCode': errorCode,
    'bytesDownloaded': bytesDownloaded,
    'totalBytesToDownload': totalBytesToDownload,
    'packageName': 'com.example.app',
  };

  /// Listens to [stream], sends [events] from the platform side and returns
  /// what the stream emitted.
  Future<List<T>> collect<T>(Stream<T> stream, List<Object?> events) async {
    final received = <T>[];
    final subscription = stream.listen(received.add);
    await pumpEventQueue();
    for (final event in events) {
      sink!.success(event);
    }
    await pumpEventQueue();
    await subscription.cancel();
    return received;
  }

  setUp(() {
    messenger.setMockStreamHandler(
      eventChannel,
      MockStreamHandler.inline(onListen: (arguments, events) => sink = events),
    );
  });

  tearDown(() {
    sink = null;
    messenger.setMockStreamHandler(eventChannel, null);
    messenger.setMockMethodCallHandler(methodChannel, null);
  });

  group('installStateListener', () {
    test('emits status and download progress', () async {
      final states = await collect(InAppUpdate.installStateListener, [
        installStateEvent(status: 1),
        installStateEvent(
          status: 2,
          bytesDownloaded: 512,
          totalBytesToDownload: 2048,
        ),
        installStateEvent(
          status: 11,
          bytesDownloaded: 2048,
          totalBytesToDownload: 2048,
        ),
      ]);

      expect(states, const [
        InstallState(
          installStatus: InstallStatus.pending,
          installErrorCode: 0,
          bytesDownloaded: 0,
          totalBytesToDownload: 0,
          packageName: 'com.example.app',
        ),
        InstallState(
          installStatus: InstallStatus.downloading,
          installErrorCode: 0,
          bytesDownloaded: 512,
          totalBytesToDownload: 2048,
          packageName: 'com.example.app',
        ),
        InstallState(
          installStatus: InstallStatus.downloaded,
          installErrorCode: 0,
          bytesDownloaded: 2048,
          totalBytesToDownload: 2048,
          packageName: 'com.example.app',
        ),
      ]);
    });

    test('reports the install error code', () async {
      final states = await collect(InAppUpdate.installStateListener, [
        installStateEvent(status: 5, errorCode: -100),
      ]);

      expect(states.single.installStatus, InstallStatus.failed);
      expect(states.single.installErrorCode, -100);
    });

    test('maps an unknown status to InstallStatus.unknown', () async {
      final states = await collect(InAppUpdate.installStateListener, [
        installStateEvent(status: 42),
      ]);

      expect(states.single.installStatus, InstallStatus.unknown);
    });
  });

  group('installUpdateListener', () {
    test('still emits only the InstallStatus', () async {
      final statuses = await collect(InAppUpdate.installUpdateListener, [
        installStateEvent(status: 1),
        installStateEvent(
          status: 2,
          bytesDownloaded: 512,
          totalBytesToDownload: 2048,
        ),
        installStateEvent(status: 11),
        installStateEvent(status: 42),
      ]);

      expect(statuses, [
        InstallStatus.pending,
        InstallStatus.downloading,
        InstallStatus.downloaded,
        InstallStatus.unknown,
      ]);
    });
  });

  test('both listeners keep receiving events when used together', () async {
    final statuses = <InstallStatus>[];
    final states = <InstallState>[];
    final statusSubscription = InAppUpdate.installUpdateListener.listen(
      statuses.add,
    );
    final stateSubscription = InAppUpdate.installStateListener.listen(
      states.add,
    );
    await pumpEventQueue();

    sink!.success(installStateEvent(status: 1));
    await pumpEventQueue();
    await stateSubscription.cancel();
    sink!.success(installStateEvent(status: 2));
    await pumpEventQueue();
    await statusSubscription.cancel();

    expect(statuses, [InstallStatus.pending, InstallStatus.downloading]);
    expect(states.map((state) => state.installStatus), [InstallStatus.pending]);
  });

  test('can be listened to again after all listeners cancelled', () async {
    final first = await collect(InAppUpdate.installStateListener, [
      installStateEvent(status: 1),
    ]);
    sink = null;

    final second = await collect(InAppUpdate.installStateListener, [
      installStateEvent(status: 2),
    ]);

    expect(first.single.installStatus, InstallStatus.pending);
    expect(second.single.installStatus, InstallStatus.downloading);
  });

  test('platform errors reach both listeners', () async {
    final errors = <Object>[];
    final statusSubscription = InAppUpdate.installUpdateListener.listen(
      null,
      onError: errors.add,
    );
    final stateSubscription = InAppUpdate.installStateListener.listen(
      null,
      onError: errors.add,
    );
    await pumpEventQueue();

    sink!.error(code: 'ERROR', message: 'failed');
    await pumpEventQueue();
    await statusSubscription.cancel();
    await stateSubscription.cancel();

    expect(errors, [isA<PlatformException>(), isA<PlatformException>()]);
  });

  group('checkForUpdate', () {
    Map<String, Object?> updateInfo() => {
      'updateAvailability': 3,
      'immediateAllowed': false,
      'immediateAllowedPreconditions': <int>[],
      'flexibleAllowed': true,
      'flexibleAllowedPreconditions': <int>[],
      'availableVersionCode': 42,
      'installStatus': 2,
      'packageName': 'com.example.app',
      'clientVersionStalenessDays': 3,
      'updatePriority': 0,
    };

    test('includes the download progress', () async {
      messenger.setMockMethodCallHandler(methodChannel, (call) async {
        expect(call.method, 'checkForUpdate');
        return {
          ...updateInfo(),
          'bytesDownloaded': 1024,
          'totalBytesToDownload': 4096,
        };
      });

      final info = await InAppUpdate.checkForUpdate();

      expect(info.installStatus, InstallStatus.downloading);
      expect(info.bytesDownloaded, 1024);
      expect(info.totalBytesToDownload, 4096);
    });

    test('defaults the download progress to 0 when it is missing', () async {
      messenger.setMockMethodCallHandler(
        methodChannel,
        (call) async => updateInfo(),
      );

      final info = await InAppUpdate.checkForUpdate();

      expect(info.bytesDownloaded, 0);
      expect(info.totalBytesToDownload, 0);
    });
  });
}
