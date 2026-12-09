import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:flutter/foundation.dart';
import 'package:crypto/crypto.dart';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:in_app_purchase/in_app_purchase.dart';
// ignore: depend_on_referenced_packages
import 'package:in_app_purchase_android/in_app_purchase_android.dart';
// ignore: depend_on_referenced_packages
import 'package:in_app_purchase_storekit/store_kit_2_wrappers.dart';

const unlockProductId = 'scribe_goblin_unlock';
const playLicensePublicKey = String.fromEnvironment('PLAY_LICENSE_PUBLIC_KEY');
bool requiresUnlock(int recordedSessions, bool unlocked) =>
    recordedSessions >= 2 && !unlocked;

abstract interface class PurchaseGateway {
  Stream<bool> get unlocks;
  Future<void> buyUnlock();
  Future<void> restore();
  Future<bool?> currentUnlock();
}

class PlayStorePurchaseGateway implements PurchaseGateway {
  PlayStorePurchaseGateway([InAppPurchase? store])
    : _store = store ?? InAppPurchase.instance {
    _subscription = _store.purchaseStream.listen((purchases) async {
      for (final purchase in purchases) {
        if (purchase.productID == unlockProductId &&
            (purchase.status == PurchaseStatus.purchased ||
                purchase.status == PurchaseStatus.restored) &&
            await verifiedStorePurchase(purchase)) {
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

  @override
  Future<bool?> currentUnlock() async {
    try {
      if (Platform.isIOS) {
        final entitlements = await SK2Transaction.currentEntitlements();
        return entitlements.any((item) => item.productId == unlockProductId);
      }
      if (Platform.isAndroid) {
        final response = await _store
            .getPlatformAddition<InAppPurchaseAndroidPlatformAddition>()
            .queryPastPurchases();
        if (response.error != null) return null;
        for (final purchase in response.pastPurchases) {
          if (purchase.productID == unlockProductId &&
              purchase.status == PurchaseStatus.purchased &&
              await verifiedStorePurchase(purchase)) {
            return true;
          }
        }
        return false;
      }
    } catch (_) {
      return null;
    }
    return null;
  }

  Future<void> dispose() async {
    await _subscription.cancel();
    await _unlocks.close();
  }
}

Future<bool> verifiedStorePurchase(PurchaseDetails purchase) async {
  final data = purchase.verificationData;
  if (data.source == 'app_store') {
    // StoreKit 2 only emits transactions after Apple's on-device verification.
    return purchase.runtimeType.toString() == 'SK2PurchaseDetails' &&
        data.serverVerificationData.isNotEmpty;
  }
  if (data.source != 'google_play') return false;
  if (playLicensePublicKey.isEmpty) return !kReleaseMode;
  try {
    final dynamic wrapper = (purchase as dynamic).billingClientPurchase;
    return _verifyPlaySignature(
      data.localVerificationData,
      wrapper.signature as String,
      playLicensePublicKey,
    );
  } catch (_) {
    return false;
  }
}

bool _verifyPlaySignature(String json, String signature, String pem) {
  final encoded = pem.replaceAll(RegExp(r'-----[^-]+-----|\s'), '');
  final der = base64.decode(encoded);
  final outer = _Der(der).read();
  final fields = _Der(outer.bytes);
  fields.read(); // algorithm identifier
  final key = fields.read().bytes.sublist(1);
  final rsa = _Der(key).read().children();
  final modulus = BigInt.parse(_hex(rsa.read().bytes), radix: 16);
  final exponent = BigInt.parse(_hex(rsa.read().bytes), radix: 16);
  final signed = base64.decode(signature);
  final recovered = _bytes(
    _integer(signed).modPow(exponent, modulus),
    signed.length,
  );
  final digestInfo = <int>[
    ..._unhex('3021300906052b0e03021a05000414'),
    ...sha1.convert(utf8.encode(json)).bytes,
  ];
  final paddingLength = recovered.length - digestInfo.length - 3;
  if (paddingLength < 8 || recovered[0] != 0 || recovered[1] != 1) return false;
  return recovered.skip(2).take(paddingLength).every((b) => b == 0xff) &&
      recovered[2 + paddingLength] == 0 &&
      listEquals(recovered.skip(3 + paddingLength).toList(), digestInfo);
}

bool verifyPlayPurchaseSignature(String json, String signature, String key) =>
    _verifyPlaySignature(json, signature, key);

String _hex(List<int> bytes) =>
    bytes.map((b) => b.toRadixString(16).padLeft(2, '0')).join();
List<int> _unhex(String value) => [
  for (var i = 0; i < value.length; i += 2)
    int.parse(value.substring(i, i + 2), radix: 16),
];
BigInt _integer(List<int> bytes) => BigInt.parse(_hex(bytes), radix: 16);
List<int> _bytes(BigInt value, int length) => List<int>.generate(
  length,
  (i) => ((value >> ((length - i - 1) * 8)) & BigInt.from(255)).toInt(),
);

class _Der {
  _Der(this.bytes);
  final List<int> bytes;
  int offset = 0;
  _Der read() {
    offset++; // tag
    var length = bytes[offset++];
    if (length & 0x80 != 0) {
      final count = length & 0x7f;
      length = 0;
      for (var i = 0; i < count; i++) {
        length = length * 256 + bytes[offset++];
      }
    }
    final value = _Der(bytes.sublist(offset, offset + length));
    offset += length;
    return value;
  }

  _Der children() => this;
}

class FakePurchaseGateway implements PurchaseGateway {
  final _unlocks = StreamController<bool>.broadcast();
  bool _unlocked = false;
  @override
  Stream<bool> get unlocks => _unlocks.stream;
  @override
  Future<void> buyUnlock() async {
    _unlocked = true;
    _unlocks.add(true);
  }

  @override
  Future<void> restore() => buyUnlock();
  @override
  Future<bool?> currentUnlock() async => _unlocked;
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
  Future<void> _usageTail = Future<void>.value();

  Future<void> _serializeUsage(Future<void> Function() update) {
    final result = _usageTail.then((_) => update());
    _usageTail = result.catchError((Object _) {});
    return result;
  }

  Future<bool> get unlocked async {
    final current = await purchases.currentUnlock();
    if (current != null) {
      await storage.write(key: 'unlocked', value: '$current');
      return current;
    }
    return await storage.read(key: 'unlocked') == 'true';
  }

  Future<Map<String, dynamic>> _usage() async {
    final value = await storage.read(key: 'recordedSessions.v2');
    if (value != null) return jsonDecode(value) as Map<String, dynamic>;
    return {
      'count':
          int.tryParse(await storage.read(key: 'recordedSessions') ?? '') ?? 0,
      'ids': <int>[],
      'legacy': true,
    };
  }

  Future<int> get recordedSessions async => (await _usage())['count'] as int;

  Future<void> recordSession({int? sessionId}) => _serializeUsage(() async {
    final usage = await _usage();
    final ids = (usage['ids'] as List).cast<int>();
    if (sessionId != null && ids.contains(sessionId)) return;
    if (sessionId != null) ids.add(sessionId);
    usage['count'] = (usage['count'] as int) + 1;
    await storage.write(key: 'recordedSessions.v2', value: jsonEncode(usage));
  });

  Future<void> reconcileRecordedSessions(Iterable<int> sessionIds) =>
      _serializeUsage(() async {
        final usage = await _usage();
        final ids = (usage['ids'] as List).cast<int>();
        final persisted = sessionIds.toSet();
        if (usage['legacy'] == true) {
          ids.addAll((persisted.toList()..sort()).take(usage['count'] as int));
          usage.remove('legacy');
        }
        final missing = persisted.difference(ids.toSet());
        if (missing.isEmpty) return;
        ids.addAll(missing);
        usage['count'] = (usage['count'] as int) + missing.length;
        await storage.write(
          key: 'recordedSessions.v2',
          value: jsonEncode(usage),
        );
      });

  Future<void> restore() async {
    await purchases.restore();
    await unlocked;
  }

  Future<void> buy() => purchases.buyUnlock();
  Future<void> dispose() => _subscription.cancel();
}
