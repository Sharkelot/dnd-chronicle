import 'dart:async';

import 'package:flutter/services.dart';

import '../core/services.dart';
import '../data/database.dart';

class NativeRecorderController implements RecorderController {
  NativeRecorderController(this.database, this.onSessionRecorded) {
    _subscription = _events.receiveBroadcastStream().listen((event) {
      final value = Map<Object?, Object?>.from(event as Map);
      if (value['type'] == 'status') {
        _pendingWrites = _pendingWrites.then(
          (_) => database.updateStatus(
            value['sessionId']! as int,
            value['status']! as String,
          ),
        );
        unawaited(
          _pendingWrites.catchError((Object error, StackTrace stack) {
            _segments.addError(error, stack);
          }),
        );
        return;
      }
      _pendingWrites = _pendingWrites.then((_) => _save(value));
      unawaited(
        _pendingWrites.catchError((Object error, StackTrace stack) {
          _segments.addError(error, stack);
        }),
      );
    }, onError: _segments.addError);
    _recovery = _recoverAll();
    unawaited(
      _reconcileCount().catchError((Object error, StackTrace stack) {
        _segments.addError(error, stack);
      }),
    );
    unawaited(
      _recovery.catchError((Object error, StackTrace stack) {
        _segments.addError(error, stack);
      }),
    );
  }
  static const _methods = MethodChannel('sg_recorder/methods');
  static const _events = EventChannel('sg_recorder/segments');
  final AppDatabase database;
  final Future<void> Function(Iterable<int>) onSessionRecorded;
  final _segments = StreamController<RecordedSegment>.broadcast();
  late final StreamSubscription<dynamic> _subscription;
  Future<void> _pendingWrites = Future<void>.value();
  late final Future<void> _recovery;
  int? _sessionId;

  Future<void> _reconcileCount() async {
    final rows = await database.select(database.segments).get();
    await onSessionRecorded(rows.map((row) => row.sessionId).toSet());
  }

  Future<void> _save(Map<Object?, Object?> value) async {
    final segment = RecordedSegment(
      path: value['path']! as String,
      startOffsetMs: value['startOffsetMs']! as int,
      durationMs: value['durationMs']! as int,
    );
    await database.saveSegment(
      SegmentsCompanion.insert(
        sessionId: value['sessionId']! as int,
        index: value['index']! as int,
        filePath: segment.path,
        startOffsetMs: segment.startOffsetMs,
        durationMs: segment.durationMs,
      ),
    );
    await onSessionRecorded([value['sessionId']! as int]);
    _segments.add(segment);
  }

  Future<void> _recoverAll() async {
    for (final session in await database.select(database.sessions).get()) {
      await _recoverSession(session.id);
    }
  }

  Future<void> _recoverSession(int id) async {
    final rows =
        await _methods.invokeListMethod<Object?>('recover', {
          'sessionId': id,
        }) ??
        [];
    for (final row in rows) {
      await _save(Map<Object?, Object?>.from(row! as Map));
    }
    await _pendingWrites;
  }

  @override
  Stream<RecordedSegment> get segments => _segments.stream;
  @override
  Future<void> start(int sessionId) async {
    await _recovery;
    _sessionId = sessionId;
    await _methods.invokeMethod('start', {'sessionId': sessionId});
  }

  @override
  Future<void> pause() async {
    await _methods.invokeMethod('pause');
    if (_sessionId != null) await _recoverSession(_sessionId!);
    await _pendingWrites;
  }

  @override
  Future<void> resume() => _methods.invokeMethod('resume');
  @override
  Future<void> stop() async {
    await _methods.invokeMethod('stop');
    if (_sessionId != null) await _recoverSession(_sessionId!);
    await _pendingWrites;
    _sessionId = null;
  }

  Future<void> dispose() async {
    await _subscription.cancel();
    await _segments.close();
  }
}
