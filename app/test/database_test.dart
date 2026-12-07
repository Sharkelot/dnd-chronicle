import 'dart:io';

import 'package:drift/drift.dart';
import 'package:drift/native.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:scribegoblin_flutter/data/database.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  test('sessions, segments, and player notes support local CRUD', () async {
    final support = await Directory.systemTemp.createTemp('sg-db-');
    addTearDown(() => support.delete(recursive: true));
    const pathChannel = MethodChannel('plugins.flutter.io/path_provider');
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(pathChannel, (_) async => support.path);
    addTearDown(() => messenger.setMockMethodCallHandler(pathChannel, null));
    final db = AppDatabase.forTesting(NativeDatabase.memory());
    addTearDown(db.close);

    final id = await db.createSession('Session one');
    expect((await db.watchSessions().first).single.title, 'Session one');
    await db.renameSession(id, 'Renamed session');
    expect(
      (await db.watchSessions(query: 'Renamed').first).single.title,
      'Renamed session',
    );

    await db.updateTranscript(id, 'The party met a goblin.');
    expect(
      (await db.watchSegments(id).first).single.transcript,
      'The party met a goblin.',
    );
    await db.updateNotes(id, '## Summary');
    expect((await db.watchSession(id).first)!.notesMarkdown, '## Summary');

    await db.savePlayerNote(id, 'Alice', 'Found a key');
    await db.savePlayerNote(id, 'Alice', 'Opened the gate');
    expect((await db.watchPlayerNotes(id).first).map((note) => note.markdown), [
      'Opened the gate',
    ]);
    await db.deletePlayerNote((await db.watchPlayerNotes(id).first).single.id);
    expect(await db.watchPlayerNotes(id).first, isEmpty);

    final audioDir = Directory('${support.path}/sessions/$id')
      ..createSync(recursive: true);
    final audio = File('${audioDir.path}/seg_000.m4a')
      ..writeAsBytesSync([1, 2, 3]);
    await (db.update(db.segments)..where((row) => row.sessionId.equals(id)))
        .write(SegmentsCompanion(filePath: Value(audio.path)));
    await db.deleteSession(id);
    expect(await audioDir.exists(), isFalse);
    expect(await db.watchSessions().first, isEmpty);
    expect(await db.watchSegments(id).first, isEmpty);
  });
}
