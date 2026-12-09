import 'package:flutter_test/flutter_test.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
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
}
