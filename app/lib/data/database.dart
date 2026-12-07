import 'package:drift/drift.dart';
import 'package:drift_flutter/drift_flutter.dart';

import 'dart:io';

import 'package:path_provider/path_provider.dart';

part 'database.g.dart';

class Sessions extends Table {
  IntColumn get id => integer().autoIncrement()();
  TextColumn get title => text()();
  IntColumn get createdAt => integer().named('createdAt')();
  IntColumn get durationMs =>
      integer().named('durationMs').withDefault(const Constant(0))();
  TextColumn get status => text().withDefault(const Constant('RECORDED'))();
  TextColumn get participants => text().withDefault(const Constant(''))();
  TextColumn get notesMarkdown =>
      text().named('notesMarkdown').withDefault(const Constant(''))();
  TextColumn get errorMessage => text().named('errorMessage').nullable()();
}

@TableIndex(name: 'index_segments_sessionId', columns: {#sessionId})
class Segments extends Table {
  IntColumn get id => integer().autoIncrement()();
  IntColumn get sessionId => integer()
      .named('sessionId')
      .references(Sessions, #id, onDelete: KeyAction.cascade)();
  IntColumn get index => integer()();
  TextColumn get filePath => text().named('filePath')();
  IntColumn get startOffsetMs => integer().named('startOffsetMs')();
  IntColumn get durationMs => integer().named('durationMs')();
  TextColumn get transcript => text().nullable()();
  TextColumn get originalTranscript =>
      text().named('originalTranscript').nullable()();
}

@TableIndex(name: 'index_player_notes_sessionId', columns: {#sessionId})
class PlayerNotes extends Table {
  IntColumn get id => integer().autoIncrement()();
  IntColumn get sessionId => integer()
      .named('sessionId')
      .references(Sessions, #id, onDelete: KeyAction.cascade)();
  TextColumn get playerName => text().named('playerName')();
  TextColumn get markdown => text()();
}

@DriftDatabase(tables: [Sessions, Segments, PlayerNotes])
class AppDatabase extends _$AppDatabase {
  AppDatabase() : super(driftDatabase(name: 'scribe_goblin'));
  AppDatabase.forTesting(super.executor);

  @override
  int get schemaVersion => 2;

  Stream<List<Session>> watchSessions({String query = ''}) {
    final q = select(sessions);
    if (query.trim().isNotEmpty) {
      q.where(
        (row) =>
            row.title.like('%${query.trim()}%') |
            row.notesMarkdown.like('%${query.trim()}%'),
      );
    }
    q.orderBy([(row) => OrderingTerm.desc(row.createdAt)]);
    return q.watch();
  }

  Future<int> createSession(String title) => into(sessions).insert(
    SessionsCompanion.insert(
      title: title.trim().isEmpty ? 'New session' : title.trim(),
      createdAt: DateTime.now().millisecondsSinceEpoch,
    ),
  );

  Future<void> renameSession(int id, String title) =>
      (update(sessions)..where((row) => row.id.equals(id))).write(
        SessionsCompanion(title: Value(title.trim())),
      );

  Future<void> deleteSession(int id) async {
    final folder = Directory(
      '${(await getApplicationSupportDirectory()).path}/sessions/$id',
    );
    if (await folder.exists()) await folder.delete(recursive: true);
    await transaction(() async {
      await (delete(segments)..where((row) => row.sessionId.equals(id))).go();
      await (delete(
        playerNotes,
      )..where((row) => row.sessionId.equals(id))).go();
      await (delete(sessions)..where((row) => row.id.equals(id))).go();
    });
  }

  Stream<Session?> watchSession(int id) =>
      (select(sessions)..where((row) => row.id.equals(id))).watchSingleOrNull();

  Stream<List<Segment>> watchSegments(int sessionId) =>
      (select(segments)
            ..where((row) => row.sessionId.equals(sessionId))
            ..orderBy([(row) => OrderingTerm.asc(row.index)]))
          .watch();

  Stream<List<PlayerNote>> watchPlayerNotes(int sessionId) => (select(
    playerNotes,
  )..where((row) => row.sessionId.equals(sessionId))).watch();

  Future<void> updateTranscript(int sessionId, String transcript) async {
    final existing = await (select(
      segments,
    )..where((row) => row.sessionId.equals(sessionId))).getSingleOrNull();
    if (existing == null) {
      await into(segments).insert(
        SegmentsCompanion.insert(
          sessionId: sessionId,
          index: 0,
          filePath: '',
          startOffsetMs: 0,
          durationMs: 0,
          transcript: Value(transcript),
        ),
      );
    } else {
      await (update(
        segments,
      )..where((row) => row.id.equals(existing.id))).write(
        SegmentsCompanion(
          originalTranscript: existing.originalTranscript != null
              ? Value(existing.originalTranscript)
              : existing.transcript == null
              ? const Value.absent()
              : Value(existing.transcript),
          transcript: Value(transcript),
        ),
      );
    }
    await (update(sessions)..where((row) => row.id.equals(sessionId))).write(
      const SessionsCompanion(status: Value('TRANSCRIBED')),
    );
  }

  Future<void> updateNotes(int sessionId, String notes) =>
      (update(sessions)..where((row) => row.id.equals(sessionId))).write(
        SessionsCompanion(
          notesMarkdown: Value(notes),
          status: const Value('DONE'),
        ),
      );

  Future<void> updateStatus(int sessionId, String status) =>
      (update(sessions)..where((row) => row.id.equals(sessionId))).write(
        SessionsCompanion(status: Value(status)),
      );

  Future<void> updateSegmentTranscript(int segmentId, String transcript) =>
      (update(segments)..where((row) => row.id.equals(segmentId))).write(
        SegmentsCompanion(
          originalTranscript: const Value.absent(),
          transcript: Value(transcript),
        ),
      );

  Future<void> saveSegment(SegmentsCompanion segment) async {
    await transaction(() async {
      final existing =
          await (select(segments)..where(
                (row) =>
                    row.sessionId.equals(segment.sessionId.value) &
                    row.index.equals(segment.index.value),
              ))
              .getSingleOrNull();
      if (existing != null) return;
      await into(segments).insert(segment);
      final end = segment.startOffsetMs.value + segment.durationMs.value;
      final session = await (select(
        sessions,
      )..where((row) => row.id.equals(segment.sessionId.value))).getSingle();
      if (end > session.durationMs) {
        await (update(sessions)..where((row) => row.id.equals(session.id)))
            .write(SessionsCompanion(durationMs: Value(end)));
      }
    });
  }

  Future<void> savePlayerNote(
    int sessionId,
    String playerName,
    String markdown,
  ) async {
    final existing =
        await (select(playerNotes)..where(
              (row) =>
                  row.sessionId.equals(sessionId) &
                  row.playerName.equals(playerName),
            ))
            .getSingleOrNull();
    if (existing == null) {
      await into(playerNotes).insert(
        PlayerNotesCompanion.insert(
          sessionId: sessionId,
          playerName: playerName,
          markdown: markdown,
        ),
      );
    } else {
      await (update(playerNotes)..where((row) => row.id.equals(existing.id)))
          .write(PlayerNotesCompanion(markdown: Value(markdown)));
    }
  }

  Future<void> deletePlayerNote(int id) =>
      (delete(playerNotes)..where((row) => row.id.equals(id))).go();
}
