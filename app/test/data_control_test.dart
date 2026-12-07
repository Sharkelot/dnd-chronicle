import 'dart:io';

import 'package:archive/archive.dart';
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
      await deletePrivateData(
        supportPath: support.path,
        documentsPath: documents.path,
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
    },
  );
}
