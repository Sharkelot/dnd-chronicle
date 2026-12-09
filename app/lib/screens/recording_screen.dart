import 'dart:io' show Platform;

import 'package:material_ui/material_ui.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:permission_handler/permission_handler.dart';

import '../main.dart';
import '../core/services.dart';
import '../store/store.dart';

Future<bool> requiresUnlockAfterRecovery(
  RecorderController recorder,
  EntitlementStore entitlements,
) async {
  await recorder.ready;
  return requiresUnlock(
    await entitlements.recordedSessions,
    await entitlements.unlocked,
  );
}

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
    final database = ref.read(databaseProvider);
    final entitlements = ref.read(entitlementStoreProvider);
    final recorder = ref.read(recorderProvider);
    bool needsUnlock;
    try {
      needsUnlock = await requiresUnlockAfterRecovery(recorder, entitlements);
    } catch (error) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          SnackBar(content: Text('Could not verify recording access: $error')),
        );
      }
      return;
    }
    if (needsUnlock) {
      if (!mounted) return;
      await showDialog<void>(
        context: context,
        builder: (context) => AlertDialog(
          title: const Text('Unlock Scribe Goblin'),
          content: const Text(
            'Record two sessions for free, then unlock unlimited sessions for \$4.99.',
          ),
          actions: [
            TextButton(
              onPressed: () async {
                await entitlements.restore();
                if (context.mounted) Navigator.pop(context);
              },
              child: const Text('Restore purchases'),
            ),
            FilledButton(
              onPressed: () async {
                await entitlements.buy();
                if (context.mounted) Navigator.pop(context);
              },
              child: const Text('Unlock'),
            ),
          ],
        ),
      );
      if (!await entitlements.unlocked) return;
    }
    if (!await ref.read(microphonePermissionProvider).request()) {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(
            content: Text('Microphone permission is needed to record.'),
          ),
        );
      }
      return;
    }
    if (Platform.isAndroid) await Permission.notification.request();
    final id = await database.createSession(title.text);
    await recorder.start(id);
    await database.updateStatus(id, 'RECORDING');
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
    if (mounted) {
      setState(() {
        recording = false;
        paused = false;
        busy = false;
      });
    }
  }

  @override
  void dispose() {
    title.dispose();
    super.dispose();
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
                      label: Text(busy ? 'Saving…' : 'Stop recording'),
                    ),
                  ],
                ),
              if (!recording && sessionId != null)
                const Padding(
                  padding: EdgeInsets.only(top: 16),
                  child: Text(
                    'Recording saved. Audio segments are in the library.',
                  ),
                ),
            ],
          ),
        ),
      ),
    );
  }
}
