import 'package:drift/native.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter/widgets.dart' show SizedBox;
import 'package:material_ui/material_ui.dart' show MaterialApp;
import 'package:scribegoblin_flutter/data/database.dart';
import 'package:scribegoblin_flutter/fakes/services.dart';
import 'package:scribegoblin_flutter/main.dart';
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

  testWidgets('screen blocks a third session after native recovery', (
    tester,
  ) async {
    FlutterSecureStorage.setMockInitialValues({});
    final db = AppDatabase.forTesting(NativeDatabase.memory());
    await db.createSession('Recovered one');
    await db.createSession('Recovered two');
    const methods = MethodChannel('sg_recorder/methods');
    const events = EventChannel('sg_recorder/segments');
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    final calls = <MethodCall>[];
    messenger.setMockMethodCallHandler(methods, (call) async {
      calls.add(call);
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
    final overrides = [
      databaseProvider.overrideWithValue(db),
      entitlementStoreProvider.overrideWithValue(store),
      microphonePermissionProvider.overrideWithValue(
        FakeMicrophonePermission(),
      ),
    ];

    expect(await store.recordedSessions, 0);
    await tester.pumpWidget(
      ProviderScope(
        overrides: overrides,
        child: const MaterialApp(home: RecordingScreen()),
      ),
    );
    await tester.tap(find.text('Start recording'));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));

    expect(find.text('Unlock Scribe Goblin'), findsOneWidget);
    expect(await store.recordedSessions, 2);
    expect(await db.select(db.sessions).get(), hasLength(2));
    expect(calls.where((call) => call.method == 'recover'), hasLength(2));
    expect(calls.where((call) => call.method == 'start'), isEmpty);

    await tester.pumpWidget(const SizedBox.shrink());
    await db.close();
  });

  test(
    'legacy count survives a saved segment and controller restart',
    () async {
      FlutterSecureStorage.setMockInitialValues({'recordedSessions': '1'});
      const storage = FlutterSecureStorage();
      final db = AppDatabase.forTesting(NativeDatabase.memory());
      final id = await db.createSession('Legacy session');
      await db.saveSegment(
        SegmentsCompanion.insert(
          sessionId: id,
          index: 0,
          filePath: '/private/legacy.m4a',
          startOffsetMs: 0,
          durationMs: 1000,
        ),
      );
      const methods = MethodChannel('sg_recorder/methods');
      const events = EventChannel('sg_recorder/segments');
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(methods, (call) async => null);
      MockStreamHandlerEventSink? eventSink;
      messenger.setMockStreamHandler(
        events,
        MockStreamHandler.inline(onListen: (_, sink) => eventSink = sink),
      );

      final store = EntitlementStore(storage, FakePurchaseGateway());
      final recorder = NativeRecorderController(
        db,
        store.reconcileRecordedSessions,
      );
      await recorder.ready;
      expect(await store.recordedSessions, 1);
      expect(await storage.read(key: 'recordedSessions.v2'), isNotNull);

      final saved = recorder.segments.first;
      eventSink!.success({
        'type': 'segment',
        'sessionId': id,
        'index': 1,
        'path': '/private/legacy-second.m4a',
        'startOffsetMs': 1000,
        'durationMs': 1000,
      });
      await saved;
      expect(await store.recordedSessions, 1);

      await recorder.dispose();
      await store.dispose();
      final restartedStore = EntitlementStore(storage, FakePurchaseGateway());
      final restartedRecorder = NativeRecorderController(
        db,
        restartedStore.reconcileRecordedSessions,
      );
      await restartedRecorder.ready;
      expect(await restartedStore.recordedSessions, 1);

      await restartedRecorder.dispose();
      await restartedStore.dispose();
      await db.close();
    },
  );
}

void _ignoreListen(Object? arguments, MockStreamHandlerEventSink events) {}
