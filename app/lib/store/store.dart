import 'dart:async';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:in_app_purchase/in_app_purchase.dart';

const unlockProductId = 'scribe_goblin_unlock';
bool requiresUnlock(int recordedSessions, bool unlocked) =>
    recordedSessions >= 2 && !unlocked;

abstract interface class PurchaseGateway {
  Stream<bool> get unlocks;
  Future<void> buyUnlock();
  Future<void> restore();
}

class PlayStorePurchaseGateway implements PurchaseGateway {
  PlayStorePurchaseGateway([InAppPurchase? store])
    : _store = store ?? InAppPurchase.instance {
    _subscription = _store.purchaseStream.listen((purchases) async {
      for (final purchase in purchases) {
        if (purchase.productID == unlockProductId &&
            (purchase.status == PurchaseStatus.purchased ||
                purchase.status == PurchaseStatus.restored)) {
          _unlocks.add(true);
        }
        if (purchase.pendingCompletePurchase) {
          await _store.completePurchase(purchase);
        }
      }
    });
  }
  final InAppPurchase _store;
  final _unlocks = StreamController<bool>.broadcast();
  late final StreamSubscription<List<PurchaseDetails>> _subscription;

  @override
  Stream<bool> get unlocks => _unlocks.stream;

  @override
  Future<void> buyUnlock() async {
    final response = await _store.queryProductDetails({unlockProductId});
    if (response.productDetails.isEmpty) {
      throw StateError('Unlock product is unavailable');
    }
    await _store.buyNonConsumable(
      purchaseParam: PurchaseParam(
        productDetails: response.productDetails.single,
      ),
    );
  }

  @override
  Future<void> restore() => _store.restorePurchases();

  Future<void> dispose() async {
    await _subscription.cancel();
    await _unlocks.close();
  }
}

class FakePurchaseGateway implements PurchaseGateway {
  final _unlocks = StreamController<bool>.broadcast();
  @override
  Stream<bool> get unlocks => _unlocks.stream;
  @override
  Future<void> buyUnlock() async => _unlocks.add(true);
  @override
  Future<void> restore() async => _unlocks.add(true);
}

class EntitlementStore {
  EntitlementStore(this.storage, this.purchases) {
    _subscription = purchases.unlocks.listen(
      (_) => storage.write(key: 'unlocked', value: 'true'),
    );
  }
  final FlutterSecureStorage storage;
  final PurchaseGateway purchases;
  late final StreamSubscription<bool> _subscription;

  Future<bool> get unlocked async =>
      await storage.read(key: 'unlocked') == 'true';
  Future<void> restore() => purchases.restore();
  Future<void> buy() => purchases.buyUnlock();
  Future<void> dispose() => _subscription.cancel();
}
