import 'dart:convert';
import 'dart:io';

import 'package:archive/archive.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:path_provider/path_provider.dart';
import 'package:share_plus/share_plus.dart';

import '../core/services.dart';
import '../data/database.dart';

class AppExportService implements ExportService {
  AppExportService(this.database);
  final AppDatabase database;

  @override
  Future<String> exportSession(int id) async {
    final session = await (database.select(
      database.sessions,
    )..where((r) => r.id.equals(id))).getSingle();
    final segments = await (database.select(
      database.segments,
    )..where((r) => r.sessionId.equals(id))).get();
    final players = await (database.select(
      database.playerNotes,
    )..where((r) => r.sessionId.equals(id))).get();
    final archive = await _sessionArchive(session, segments, players);
    return _share(archive, 'scribe-goblin-session-$id.zip');
  }

  @override
  Future<String> exportLibrary() async {
    final archive = Archive();
    for (final session in await database.select(database.sessions).get()) {
      final segments = await (database.select(
        database.segments,
      )..where((r) => r.sessionId.equals(session.id))).get();
      final players = await (database.select(
        database.playerNotes,
      )..where((r) => r.sessionId.equals(session.id))).get();
      for (final file in await _sessionArchive(
        session,
        segments,
        players,
        prefix: 'sessions/${session.id}/',
      )) {
        archive.addFile(file);
      }
    }
    return _share(archive, 'scribe-goblin-library.zip');
  }

  Future<Archive> _sessionArchive(
    Session session,
    List<Segment> segments,
    List<PlayerNote> players, {
    String prefix = '',
  }) async {
    final audio = <String, List<int>>{};
    for (final segment in segments) {
      final file = File(segment.filePath);
      if (await file.exists()) {
        audio['${segment.index.toString().padLeft(3, '0')}.m4a'] = await file
            .readAsBytes();
      }
    }
    return buildSessionArchive(
      prefix: prefix,
      sessionJson: encodeSessionExport(session, segments),
      transcript: segments
          .map((s) => s.transcript ?? '')
          .where((s) => s.isNotEmpty)
          .join('\n\n'),
      notes: session.notesMarkdown,
      players: {for (final p in players) _safeName(p.playerName): p.markdown},
      audio: audio,
    );
  }

  String _safeName(String value) =>
      value.replaceAll(RegExp(r'[^a-zA-Z0-9 _.-]'), '_').replaceAll('..', '_');

  Future<String> _share(Archive archive, String name) async {
    final file = File('${(await getTemporaryDirectory()).path}/$name');
    await file.writeAsBytes(ZipEncoder().encode(archive));
    await SharePlus.instance.share(ShareParams(files: [XFile(file.path)]));
    return 'Export ready to share';
  }
}

String encodeSessionExport(Session session, List<Segment> segments) =>
    jsonEncode({
      ...session.toJson(),
      'segments': [
        for (final s in segments)
          {
            'id': s.id,
            'index': s.index,
            'filePath': s.filePath,
            'startOffsetMs': s.startOffsetMs,
            'durationMs': s.durationMs,
            'transcript': s.transcript,
            'originalTranscript': s.originalTranscript,
          },
      ],
    });

Archive buildSessionArchive({
  required String sessionJson,
  required String transcript,
  required String notes,
  Map<String, String> players = const {},
  Map<String, List<int>> audio = const {},
  String prefix = '',
}) {
  final archive = Archive()
    ..addFile(ArchiveFile.string('${prefix}session.json', sessionJson))
    ..addFile(ArchiveFile.string('${prefix}transcript.md', transcript))
    ..addFile(ArchiveFile.string('${prefix}notes.md', notes));
  for (final entry in players.entries) {
    archive.addFile(
      ArchiveFile.string('${prefix}players/${entry.key}.md', entry.value),
    );
  }
  for (final entry in audio.entries) {
    archive.addFile(
      ArchiveFile(
        '${prefix}audio/${entry.key}',
        entry.value.length,
        entry.value,
      ),
    );
  }
  return archive;
}

class AppWipeService implements WipeService {
  AppWipeService(this.database, this.storage);
  final AppDatabase database;
  final FlutterSecureStorage storage;

  @override
  Future<void> wipe() async {
    for (final close in List<Future<void> Function()>.of(wipeCloseHooks)) {
      await close();
    }
    await database.close();
    await deletePrivateData(
      supportPath: (await getApplicationSupportDirectory()).path,
      documentsPath: (await getApplicationDocumentsDirectory()).path,
      temporaryPath: (await getTemporaryDirectory()).path,
      clearKeys: storage.deleteAll,
    );
  }
}

Future<void> deletePrivateData({
  required String supportPath,
  required String documentsPath,
  required String temporaryPath,
  required Future<void> Function() clearKeys,
}) async {
  await clearKeys();
  for (final name in ['sessions', 'models']) {
    final directory = Directory('$supportPath/$name');
    if (await directory.exists()) await directory.delete(recursive: true);
  }
  final temporary = Directory(temporaryPath);
  if (await temporary.exists()) {
    await for (final entity in temporary.list()) {
      if (entity is File &&
          RegExp(r'^scribe-goblin-(session-\d+|library)\.zip$')
              .hasMatch(entity.uri.pathSegments.last)) {
        await entity.delete();
      }
    }
  }
  final databasePath = '$documentsPath/scribe_goblin.sqlite';
  for (final suffix in ['', '-wal', '-shm']) {
    final file = File('$databasePath$suffix');
    if (await file.exists()) await file.delete();
  }
}
