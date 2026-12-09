import 'package:drift/native.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:scribegoblin_flutter/data/database.dart';
import 'package:scribegoblin_flutter/store/store.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test(
    'two completed sessions require unlock; purchased entitlement persists',
    () async {
      expect(requiresUnlock(0, false), isFalse);
      expect(requiresUnlock(1, false), isFalse);
      expect(requiresUnlock(2, false), isTrue);
      expect(requiresUnlock(8, true), isFalse);
      FlutterSecureStorage.setMockInitialValues({});
      final gateway = FakePurchaseGateway();
      final store = EntitlementStore(const FlutterSecureStorage(), gateway);
      expect(await store.unlocked, isFalse);
      await store.restore();
      await Future<void>.delayed(Duration.zero);
      expect(await store.unlocked, isTrue);
      await store.recordSession();
      await store.recordSession();
      expect(await store.recordedSessions, 2);
      await store.recordSession();
      expect(await store.recordedSessions, 3);
      await store.dispose();

      FlutterSecureStorage.setMockInitialValues({'unlocked': 'true'});
      final refunded = EntitlementStore(
        const FlutterSecureStorage(),
        FakePurchaseGateway(),
      );
      expect(await refunded.unlocked, isFalse);
      expect(await const FlutterSecureStorage().read(key: 'unlocked'), 'false');
      await refunded.dispose();
    },
  );

  test(
    'legacy usage migration persists covered ids across recovery and restart',
    () async {
      FlutterSecureStorage.setMockInitialValues({'recordedSessions': '1'});
      final db = AppDatabase.forTesting(NativeDatabase.memory());
      final id = await db.createSession('Legacy session');
      await db.saveSegment(
        SegmentsCompanion.insert(
          sessionId: id,
          index: 0,
          filePath: '/private/legacy.m4a',
          startOffsetMs: 0,
          durationMs: 1200,
        ),
      );
      final store = EntitlementStore(
        const FlutterSecureStorage(),
        FakePurchaseGateway(),
      );

      await store.reconcileRecordedSessions(
        (await db.select(db.segments).get()).map((row) => row.sessionId),
      );
      expect(await store.recordedSessions, 1);
      await store.recordSession(sessionId: id);
      expect(await store.recordedSessions, 1);
      await store.dispose();

      final restarted = EntitlementStore(
        const FlutterSecureStorage(),
        FakePurchaseGateway(),
      );
      await restarted.reconcileRecordedSessions([id]);
      expect(await restarted.recordedSessions, 1);
      await restarted.dispose();
      await db.close();
    },
  );
}
