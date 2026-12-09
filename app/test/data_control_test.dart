import 'dart:io';
import 'dart:convert';

import 'package:archive/archive.dart';
import 'package:scribegoblin_flutter/data/database.dart';
import 'package:drift/drift.dart';
import 'package:drift/native.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:scribegoblin_flutter/data_control/data_services.dart';

void main() {
  test(
    'session archive includes JSON, transcript, notes, players, and audio',
    () {
      final archive = buildSessionArchive(
        sessionJson: '{"id":7}',
        transcript: 'The party found a key.',
        notes: '# Session',
        players: {'Ari': 'Found a key.'},
        audio: {
          '000.m4a': [0, 1, 2],
        },
      );
      final decoded = ZipDecoder().decodeBytes(ZipEncoder().encode(archive));
      final contents = {
        for (final file in decoded.files) file.name: file.content as List<int>,
      };
      expect(
        contents.keys,
        containsAll([
          'session.json',
          'transcript.md',
          'notes.md',
          'players/Ari.md',
          'audio/000.m4a',
        ]),
      );
      expect(
        String.fromCharCodes(contents['transcript.md']!),
        'The party found a key.',
      );
      expect(contents['audio/000.m4a'], [0, 1, 2]);
    },
  );

  test(
    'wipe removes database, sqlite journals, sessions, models, and secure keys',
    () async {
      final root = await Directory.systemTemp.createTemp('sg-wipe-');
      addTearDown(() => root.delete(recursive: true));
      final support = Directory('${root.path}/support');
      final documents = Directory('${root.path}/documents');
      await Directory('${support.path}/sessions/1').create(recursive: true);
      await Directory('${support.path}/models').create(recursive: true);
      await documents.create(recursive: true);
      for (final suffix in ['', '-wal', '-shm']) {
        await File('${documents.path}/scribe_goblin.sqlite$suffix')
            .writeAsString('db');
      }
      var keysCleared = false;
      final temporary = Directory('${root.path}/temporary')..createSync();
      final export = File('${temporary.path}/scribe-goblin-session-1.zip')
        ..writeAsStringSync('export');
      File('${temporary.path}/unrelated.zip').writeAsStringSync('keep');
      await deletePrivateData(
        supportPath: support.path,
        documentsPath: documents.path,
        temporaryPath: temporary.path,
        clearKeys: () async => keysCleared = true,
      );
      expect(keysCleared, isTrue);
      expect(await Directory('${support.path}/sessions').exists(), isFalse);
      expect(await Directory('${support.path}/models').exists(), isFalse);
      expect(
        await File('${documents.path}/scribe_goblin.sqlite').exists(),
        isFalse,
      );
      expect(
        await File('${documents.path}/scribe_goblin.sqlite-wal').exists(),
        isFalse,
      );
      expect(
        await File('${documents.path}/scribe_goblin.sqlite-shm').exists(),
        isFalse,
      );
      expect(await export.exists(), isFalse);
      expect(await File('${temporary.path}/unrelated.zip').exists(), isTrue);
    },
  );

  test('session export JSON preserves edited and original segment text and timing', () async {
    final db = AppDatabase.forTesting(NativeDatabase.memory());
    addTearDown(db.close);
    final id = await db.createSession('Edited session');
    await db.updateTranscript(id, 'corrected text');
    final row = (await db.watchSegments(id).first).single;
    await (db.update(db.segments)..where((s) => s.id.equals(row.id))).write(
      const SegmentsCompanion(originalTranscript: Value('recognized text')),
    );
    final session = (await db.watchSession(id).first)!;
    final segment = (await db.watchSegments(id).first).single;
    final exported = jsonDecode(encodeSessionExport(session, [segment])) as Map;
    final exportedSegment = (exported['segments'] as List).single as Map;
    expect(exportedSegment['index'], 0);
    expect(exportedSegment['startOffsetMs'], 0);
    expect(exportedSegment['transcript'], 'corrected text');
    expect(exportedSegment['originalTranscript'], 'recognized text');
  });
}
