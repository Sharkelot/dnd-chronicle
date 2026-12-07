import 'package:material_ui/material_ui.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';

import '../core/services.dart';
import '../main.dart';

class RecordingScreen extends ConsumerStatefulWidget {
  const RecordingScreen({super.key});
  @override
  ConsumerState<RecordingScreen> createState() => _RecordingScreenState();
}

class _RecordingScreenState extends ConsumerState<RecordingScreen> {
  final title = TextEditingController(text: 'New session');
  int? sessionId;
  bool recording = false;
  bool paused = false;
  bool busy = false;

  Future<void> _start() async {
    final db = ref.read(databaseProvider);
    final id = await db.createSession(title.text);
    await ref.read(recorderProvider).start(id);
    await db.updateStatus(id, 'RECORDING');
    setState(() {
      sessionId = id;
      recording = true;
    });
  }

  Future<void> _togglePause() async {
    final recorder = ref.read(recorderProvider);
    final next = !paused;
    if (next) {
      await recorder.pause();
    } else {
      await recorder.resume();
    }
    await ref
        .read(databaseProvider)
        .updateStatus(sessionId!, next ? 'PAUSED' : 'RECORDING');
    setState(() => paused = next);
  }

  Future<void> _stop() async {
    setState(() => busy = true);
    final id = sessionId!;
    await ref.read(recorderProvider).stop();
    await ref.read(databaseProvider).updateStatus(id, 'RECORDED');
    final transcript = await ref
        .read(transcriberProvider)
        .transcribe(
          const RecordedSegment(
            path: 'fake-segment.m4a',
            startOffsetMs: 0,
            durationMs: 60000,
          ),
        );
    await ref.read(databaseProvider).updateTranscript(id, transcript);
    if (mounted) {
      setState(() {
        recording = false;
        paused = false;
        busy = false;
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('Recording')),
      body: Center(
        child: Padding(
          padding: const EdgeInsets.all(24),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              const Icon(
                Icons.graphic_eq,
                size: 72,
                semanticLabel: 'Recording flow',
              ),
              const SizedBox(height: 16),
              Text(
                recording
                    ? paused
                          ? 'Recording paused'
                          : 'Recording in progress'
                    : 'Start a session',
                style: Theme.of(context).textTheme.headlineSmall,
              ),
              const SizedBox(height: 16),
              if (!recording)
                TextField(
                  controller: title,
                  decoration: const InputDecoration(
                    labelText: 'Session name',
                    border: OutlineInputBorder(),
                  ),
                ),
              const SizedBox(height: 16),
              if (!recording)
                FilledButton.icon(
                  onPressed: _start,
                  icon: const Icon(Icons.mic),
                  label: const Text('Start recording'),
                ),
              if (recording)
                Wrap(
                  spacing: 12,
                  children: [
                    OutlinedButton.icon(
                      onPressed: busy ? null : _togglePause,
                      icon: Icon(paused ? Icons.play_arrow : Icons.pause),
                      label: Text(paused ? 'Resume' : 'Pause'),
                    ),
                    FilledButton.icon(
                      onPressed: busy ? null : _stop,
                      icon: const Icon(Icons.stop),
                      label: Text(busy ? 'Saving…' : 'Stop and transcribe'),
                    ),
                  ],
                ),
              if (!recording && sessionId != null)
                const Padding(
                  padding: EdgeInsets.only(top: 16),
                  child: Text('Fake recording saved with a demo transcript.'),
                ),
            ],
          ),
        ),
      ),
    );
  }
}
