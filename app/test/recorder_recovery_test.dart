import 'package:drift/native.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:scribegoblin_flutter/data/database.dart';
import 'package:scribegoblin_flutter/recording/recorder_controller.dart';
import 'package:scribegoblin_flutter/screens/recording_screen.dart';
import 'package:scribegoblin_flutter/store/store.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test(
    'recovered native segment counts its session once without Stop',
    () async {
      FlutterSecureStorage.setMockInitialValues({});
      final db = AppDatabase.forTesting(NativeDatabase.memory());
      final id = await db.createSession('Recovered');
      const methods = MethodChannel('sg_recorder/methods');
      const events = EventChannel('sg_recorder/segments');
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(methods, (call) async {
        if (call.method == 'recover') {
          return [
            {
              'sessionId': id,
              'index': 0,
              'path': '/private/recovered.m4a',
              'startOffsetMs': 0,
              'durationMs': 1200,
            },
          ];
        }
        return null;
      });
      messenger.setMockStreamHandler(
        events,
        const MockStreamHandler.inline(onListen: _ignoreListen),
      );
      final store = EntitlementStore(
        const FlutterSecureStorage(),
        FakePurchaseGateway(),
      );
      final recorder = NativeRecorderController(
        db,
        store.reconcileRecordedSessions,
      );

      await recorder.start(id);
      expect(await store.recordedSessions, 1);
      expect(await db.select(db.segments).get(), hasLength(1));
      expect(await store.recordedSessions, 1);

      await recorder.dispose();
      await db.close();
      await store.dispose();
    },
  );

  test(
    'recording gate waits for recovered sessions before checking access',
    () async {
      FlutterSecureStorage.setMockInitialValues({});
      final db = AppDatabase.forTesting(NativeDatabase.memory());
      await db.createSession('Recovered one');
      await db.createSession('Recovered two');
      const methods = MethodChannel('sg_recorder/methods');
      const events = EventChannel('sg_recorder/segments');
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(methods, (call) async {
        if (call.method == 'recover') {
          final id = (call.arguments as Map)['sessionId'] as int;
          return [
            {
              'sessionId': id,
              'index': 0,
              'path': '/private/recovered-$id.m4a',
              'startOffsetMs': 0,
              'durationMs': 1200,
            },
          ];
        }
        return null;
      });
      messenger.setMockStreamHandler(
        events,
        const MockStreamHandler.inline(onListen: _ignoreListen),
      );
      final store = EntitlementStore(
        const FlutterSecureStorage(),
        FakePurchaseGateway(),
      );
      final recorder = NativeRecorderController(
        db,
        store.reconcileRecordedSessions,
      );

      expect(await store.recordedSessions, 0);
      expect(await requiresUnlockAfterRecovery(recorder, store), isTrue);
      expect(await store.recordedSessions, 2);
      expect(await db.select(db.segments).get(), hasLength(2));

      await recorder.dispose();
      await db.close();
      await store.dispose();
    },
  );
}

void _ignoreListen(Object? arguments, MockStreamHandlerEventSink events) {}
