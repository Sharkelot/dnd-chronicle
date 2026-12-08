import 'package:material_ui/material_ui.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:drift/drift.dart' show OrderingTerm;

import '../core/services.dart';
import '../data/database.dart';
import '../transcribe/configured_transcriber.dart';
import '../main.dart';

class SessionDetailScreen extends ConsumerStatefulWidget {
  const SessionDetailScreen({required this.sessionId, super.key});
  final int sessionId;
  @override
  ConsumerState<SessionDetailScreen> createState() =>
      _SessionDetailScreenState();
}

class _SessionDetailScreenState extends ConsumerState<SessionDetailScreen> {
  String transcript = '';
  String notes = '';
  String player = '';
  String playerNotes = '';
  bool transcribing = false;
  bool generating = false;
  String notesEngine = 'local';
  String transcriptionEngine = 'local';
  bool cloudTranscriptionConfigured = false;

  Future<void> _loadSettings() async {
    final settings = ref.read(settingsProvider);
    final engine = await settings.transcriptionEngine;
    final configured =
        (await settings.endpoint).trim().isNotEmpty &&
        (await settings.apiKey).trim().isNotEmpty;
    if (mounted) {
      setState(() {
        transcriptionEngine = engine;
        cloudTranscriptionConfigured = configured;
      });
    }
  }

  @override
  void initState() {
    super.initState();
    Future.microtask(() async {
      notesEngine = await ref.read(settingsProvider).notesEngine;
      await _loadSettings();
      if (mounted) setState(() {});
    });
  }

  @override
  Widget build(BuildContext context) {
    ref.listen<int>(settingsRevisionProvider, (_, _) => _loadSettings());
    final db = ref.watch(databaseProvider);
    return Scaffold(
      appBar: AppBar(title: const Text('Session')),
      body: StreamBuilder<Session?>(
        stream: db.watchSession(widget.sessionId),
        builder: (context, sessionSnapshot) {
          final session = sessionSnapshot.data;
          if (sessionSnapshot.hasError) {
            return Center(child: Text('${sessionSnapshot.error}'));
          }
          if (session == null) {
            return const Center(child: CircularProgressIndicator());
          }
          notes = session.notesMarkdown;
          return ListView(
            padding: const EdgeInsets.all(16),
            children: [
              Text(
                session.title,
                style: Theme.of(context).textTheme.headlineSmall,
              ),
              Text('Status: ${session.status}'),
              const SizedBox(height: 16),
              Text('Transcript', style: Theme.of(context).textTheme.titleLarge),
              StreamBuilder<List<Segment>>(
                stream: db.watchSegments(widget.sessionId),
                builder: (context, snapshot) {
                  final initial =
                      snapshot.data
                          ?.map((segment) => segment.transcript ?? '')
                          .where((s) => s.isNotEmpty)
                          .join('\n\n') ??
                      '';
                  transcript = initial;
                  return TextFormField(
                    key: ValueKey('transcript-${widget.sessionId}-$initial'),
                    initialValue: initial,
                    minLines: 5,
                    maxLines: 12,
                    decoration: const InputDecoration(
                      labelText: 'Transcript text',
                      border: OutlineInputBorder(),
                      alignLabelWithHint: true,
                    ),
                    onChanged: (value) => transcript = value,
                  );
                },
              ),
              const SizedBox(height: 8),
              FilledButton.icon(
                onPressed: () async {
                  await db.updateTranscript(widget.sessionId, transcript);
                  if (context.mounted) {
                    ScaffoldMessenger.of(context).showSnackBar(
                      const SnackBar(content: Text('Transcript saved')),
                    );
                  }
                },
                icon: const Icon(Icons.save),
                label: const Text('Save transcript'),
              ),
              const SizedBox(height: 12),
              OutlinedButton.icon(
                onPressed:
                    transcribing ||
                        !canTranscribe(
                          engine: transcriptionEngine,
                          whisperModelAvailable: ref
                              .read(modelManagerProvider)
                              .whisperModelFileExists,
                          cloudConfigured: cloudTranscriptionConfigured,
                        )
                    ? null
                    : () async {
                        setState(() => transcribing = true);
                        try {
                          final segments =
                              await (db.select(db.segments)
                                    ..where(
                                      (row) => row.sessionId.equals(
                                        widget.sessionId,
                                      ),
                                    )
                                    ..orderBy([
                                      (row) => OrderingTerm.asc(row.index),
                                    ]))
                                  .get();
                          for (final segment in segments) {
                            if (segment.filePath.isEmpty) continue;
                            final text = await ref
                                .read(transcriberProvider)
                                .transcribe(
                                  RecordedSegment(
                                    path: segment.filePath,
                                    startOffsetMs: segment.startOffsetMs,
                                    durationMs: segment.durationMs,
                                  ),
                                );
                            await db.updateSegmentTranscript(segment.id, text);
                          }
                        } catch (error) {
                          if (context.mounted) {
                            ScaffoldMessenger.of(context).showSnackBar(
                              SnackBar(
                                content: Text('Transcription failed: $error'),
                              ),
                            );
                          }
                        } finally {
                          if (mounted) setState(() => transcribing = false);
                        }
                      },
                icon: const Icon(Icons.graphic_eq),
                label: Text(
                  transcribing
                      ? 'Transcribing segments…'
                      : transcriptionEngine == 'cloud' &&
                            !cloudTranscriptionConfigured
                      ? 'Configure cloud transcription in Settings'
                      : transcriptionEngine == 'cloud' ||
                            ref
                                .read(modelManagerProvider)
                                .whisperModelFileExists
                      ? 'Transcribe audio segments'
                      : 'Download transcription model in Settings',
                ),
              ),
              const SizedBox(height: 20),
              Text(
                'Session notes',
                style: Theme.of(context).textTheme.titleLarge,
              ),
              TextFormField(
                key: ValueKey(
                  'notes-${widget.sessionId}-${session.notesMarkdown}',
                ),
                initialValue: session.notesMarkdown,
                minLines: 5,
                maxLines: 12,
                decoration: const InputDecoration(
                  labelText: 'Markdown notes',
                  border: OutlineInputBorder(),
                  alignLabelWithHint: true,
                ),
                onChanged: (value) => notes = value,
              ),
              const SizedBox(height: 8),
              FilledButton.icon(
                onPressed: () async {
                  await db.updateNotes(widget.sessionId, notes);
                  if (context.mounted) {
                    ScaffoldMessenger.of(context).showSnackBar(
                      const SnackBar(content: Text('Notes saved')),
                    );
                  }
                },
                icon: const Icon(Icons.save),
                label: const Text('Save notes'),
              ),
              const SizedBox(height: 12),
              StreamBuilder<ModelState>(
                stream: ref.read(modelManagerProvider).states,
                initialData: ref.read(modelManagerProvider).currentState,
                builder: (context, stateSnapshot) {
                  final ready =
                      notesEngine == 'cloud' ||
                      stateSnapshot.data?.status == ModelStatus.ready;
                  return OutlinedButton.icon(
                    onPressed: ready
                        ? () async {
                            setState(() => generating = true);
                            try {
                              final result = await ref
                                  .read(notesEngineProvider)
                                  .generate(
                                    transcript.isNotEmpty
                                        ? transcript
                                        : session.notesMarkdown,
                                    session.participants
                                        .split('\n')
                                        .where((line) => line.trim().isNotEmpty)
                                        .toList(),
                                  );
                              notes = result.sessionNotes;
                              await db.updateNotes(widget.sessionId, notes);
                              for (final entry in result.playerNotes.entries) {
                                await db.savePlayerNote(
                                  widget.sessionId,
                                  entry.key,
                                  entry.value,
                                );
                              }
                            } catch (error) {
                              if (context.mounted) {
                                ScaffoldMessenger.of(context).showSnackBar(
                                  SnackBar(
                                    content: Text(
                                      'Notes generation failed: $error',
                                    ),
                                  ),
                                );
                              }
                            } finally {
                              if (mounted) setState(() => generating = false);
                            }
                          }
                        : null,
                    icon: const Icon(Icons.auto_awesome),
                    label: Text(
                      generating
                          ? 'Generating notes…'
                          : ready
                          ? 'Generate notes'
                          : 'Generate notes when the model is ready',
                    ),
                  );
                },
              ),
              const Divider(height: 32),
              Text(
                'Player notes',
                style: Theme.of(context).textTheme.titleLarge,
              ),
              TextField(
                decoration: const InputDecoration(labelText: 'Player name'),
                onChanged: (value) => player = value,
              ),
              TextField(
                minLines: 2,
                maxLines: 5,
                decoration: const InputDecoration(labelText: 'Player notes'),
                onChanged: (value) => playerNotes = value,
              ),
              const SizedBox(height: 8),
              OutlinedButton(
                onPressed: () async {
                  if (player.trim().isNotEmpty) {
                    await db.savePlayerNote(
                      widget.sessionId,
                      player.trim(),
                      playerNotes,
                    );
                  }
                },
                child: const Text('Save player notes'),
              ),
              StreamBuilder<List<PlayerNote>>(
                stream: db.watchPlayerNotes(widget.sessionId),
                builder: (context, snapshot) => Column(
                  children: [
                    for (final note in snapshot.data ?? [])
                      ListTile(
                        title: Text(note.playerName),
                        subtitle: Text(note.markdown),
                      ),
                  ],
                ),
              ),
              const SizedBox(height: 12),
              FilledButton.tonalIcon(
                onPressed: () async {
                  final message = await ref
                      .read(exportServiceProvider)
                      .exportSession(widget.sessionId);
                  if (context.mounted) {
                    ScaffoldMessenger.of(context)
                        .showSnackBar(SnackBar(content: Text(message)));
                  }
                },
                icon: const Icon(Icons.ios_share),
                label: const Text('Export session'),
              ),
            ],
          );
        },
      ),
    );
  }
}
