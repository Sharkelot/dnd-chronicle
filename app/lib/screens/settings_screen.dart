import 'package:material_ui/material_ui.dart';
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter/services.dart';

import '../core/services.dart';
import '../main.dart';

class SettingsScreen extends ConsumerStatefulWidget {
  const SettingsScreen({super.key});
  @override
  ConsumerState<SettingsScreen> createState() => _SettingsScreenState();
}

class _SettingsScreenState extends ConsumerState<SettingsScreen> {
  final endpoint = TextEditingController();
  final key = TextEditingController();
  final model = TextEditingController();
  final transcriptionModel = TextEditingController();
  String engine = 'local';
  String transcriptionEngine = 'local';
  bool loaded = false;

  Future<void> _load() async {
    final store = ref.read(settingsProvider);
    endpoint.text = await store.endpoint;
    key.text = await store.apiKey;
    model.text = await store.cloudModel;
    transcriptionModel.text = await store.cloudTranscriptionModel;
    engine = await store.notesEngine;
    transcriptionEngine = await store.transcriptionEngine;
    if (mounted) setState(() => loaded = true);
  }

  @override
  void initState() {
    super.initState();
    Future.microtask(_load);
  }

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(title: const Text('Settings')),
      body: loaded
          ? ListView(
              padding: const EdgeInsets.all(16),
              children: [
                Text(
                  'Transcription engine',
                  style: Theme.of(context).textTheme.titleLarge,
                ),
                SegmentedButton<String>(
                  segments: const [
                    ButtonSegment(value: 'local', label: Text('Local')),
                    ButtonSegment(value: 'cloud', label: Text('Cloud')),
                  ],
                  selected: {transcriptionEngine},
                  onSelectionChanged: (value) =>
                      setState(() => transcriptionEngine = value.first),
                ),
                const SizedBox(height: 16),
                Text(
                  'Notes engine',
                  style: Theme.of(context).textTheme.titleLarge,
                ),
                SegmentedButton<String>(
                  segments: const [
                    ButtonSegment(value: 'local', label: Text('Local')),
                    ButtonSegment(value: 'cloud', label: Text('Cloud')),
                  ],
                  selected: {engine},
                  onSelectionChanged: (value) =>
                      setState(() => engine = value.first),
                ),
                const SizedBox(height: 12),
                TextField(
                  controller: endpoint,
                  decoration: const InputDecoration(
                    labelText: 'OpenAI-compatible base URL',
                    border: OutlineInputBorder(),
                  ),
                ),
                const SizedBox(height: 12),
                TextField(
                  controller: model,
                  decoration: const InputDecoration(
                    labelText: 'OpenAI-compatible model name',
                    border: OutlineInputBorder(),
                  ),
                ),
                const SizedBox(height: 12),
                TextField(
                  controller: transcriptionModel,
                  decoration: const InputDecoration(
                    labelText: 'Cloud transcription model name',
                    border: OutlineInputBorder(),
                  ),
                ),
                const SizedBox(height: 12),
                TextField(
                  controller: key,
                  obscureText: true,
                  decoration: const InputDecoration(
                    labelText: 'API key (stored in secure storage)',
                    border: OutlineInputBorder(),
                  ),
                ),
                const SizedBox(height: 8),
                FilledButton(
                  onPressed: () async {
                    await ref
                        .read(settingsProvider)
                        .save(
                          notesEngine: engine,
                          transcriptionEngine: transcriptionEngine,
                          endpoint: endpoint.text.trim(),
                          apiKey: key.text,
                          cloudModel: model.text.trim(),
                          cloudTranscriptionModel: transcriptionModel.text
                              .trim(),
                        );
                    ref.read(settingsRevisionProvider.notifier).refresh();
                    if (context.mounted) {
                      ScaffoldMessenger.of(context).showSnackBar(
                        const SnackBar(
                          content: Text('Settings saved securely'),
                        ),
                      );
                    }
                  },
                  child: const Text('Save settings'),
                ),
                const Divider(height: 32),
                Text(
                  'Knowledge pack',
                  style: Theme.of(context).textTheme.titleLarge,
                ),
                const ListTile(
                  contentPadding: EdgeInsets.zero,
                  title: Text('D&D vocabulary pack'),
                  subtitle: Text(
                    'SRD 5.2 vocabulary with attribution; used as optional prompt hints.',
                  ),
                ),
                const Divider(height: 32),
                Text(
                  'Transcription model',
                  style: Theme.of(context).textTheme.titleLarge,
                ),
                ListTile(
                  contentPadding: EdgeInsets.zero,
                  title: const Text('whisper.cpp base.en-q8_0'),
                  trailing: OutlinedButton(
                    onPressed: () async {
                      try {
                        await ref.read(modelManagerProvider).downloadWhisper();
                      } catch (error) {
                        if (context.mounted) {
                          ScaffoldMessenger.of(context).showSnackBar(
                            SnackBar(
                              content: Text('Model download failed: $error'),
                            ),
                          );
                        }
                      }
                    },
                    child: const Text('Download'),
                  ),
                ),
                const Divider(height: 32),
                Text(
                  'Notes model',
                  style: Theme.of(context).textTheme.titleLarge,
                ),
                StreamBuilder<ModelState>(
                  stream: ref.read(modelManagerProvider).states,
                  initialData: ref.read(modelManagerProvider).currentState,
                  builder: (context, snapshot) {
                    final state = snapshot.data!;
                    final manager = ref.read(modelManagerProvider);
                    final label = switch (state.status) {
                      ModelStatus.downloading => 'Downloading',
                      ModelStatus.checking => 'Checking model…',
                      ModelStatus.ready => 'Ready ✓',
                      ModelStatus.failed =>
                        'Not ready — Failed${state.error == null ? '' : ': ${state.error}'}',
                    };
                    return Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        ListTile(
                          contentPadding: EdgeInsets.zero,
                          title: Text(label),
                        ),
                        Wrap(
                          spacing: 8,
                          children: [
                            if (state.status == ModelStatus.failed &&
                                manager.modelFileExists)
                              OutlinedButton(
                                onPressed: manager.retry,
                                child: const Text('Retry'),
                              ),
                            if (state.status == ModelStatus.failed &&
                                manager.modelFileExists)
                              FilledButton(
                                onPressed: () => manager.redownload(
                                  url: notesModelUrl,
                                  sha256: notesModelSha256,
                                ),
                                child: const Text('Re-download'),
                              ),
                            if (state.status == ModelStatus.failed &&
                                !manager.modelFileExists)
                              FilledButton(
                                onPressed: () => manager.download(
                                  url: notesModelUrl,
                                  sha256: notesModelSha256,
                                ),
                                child: const Text('Download'),
                              ),
                            if (state.status == ModelStatus.failed)
                              TextButton(
                                onPressed: () async {
                                  setState(() => engine = 'cloud');
                                  await ref
                                      .read(settingsProvider)
                                      .save(
                                        notesEngine: 'cloud',
                                        transcriptionEngine:
                                            transcriptionEngine,
                                        endpoint: endpoint.text.trim(),
                                        apiKey: key.text,
                                        cloudModel: model.text.trim(),
                                        cloudTranscriptionModel:
                                            transcriptionModel.text.trim(),
                                      );
                                },
                                child: const Text('Switch to Cloud'),
                              ),
                          ],
                        ),
                      ],
                    );
                  },
                ),
                const Divider(height: 32),
                Text(
                  'Data control',
                  style: Theme.of(context).textTheme.titleLarge,
                ),
                OutlinedButton.icon(
                  onPressed: () async {
                    final confirmed = await showDialog<bool>(
                      context: context,
                      builder: (context) => AlertDialog(
                        title: const Text('Wipe app data?'),
                        content: const Text(
                          'This removes all sessions, settings, and downloaded data.',
                        ),
                        actions: [
                          TextButton(
                            onPressed: () => Navigator.pop(context, false),
                            child: const Text('Cancel'),
                          ),
                          FilledButton(
                            onPressed: () => Navigator.pop(context, true),
                            child: const Text('Wipe'),
                          ),
                        ],
                      ),
                    );
                    if (confirmed == true) {
                      await ref.read(recorderProvider).stop();
                      await ref.read(wipeServiceProvider).wipe();
                      await SystemNavigator.pop();
                    }
                  },
                  icon: const Icon(Icons.delete_forever),
                  label: const Text('Wipe all data'),
                ),
              ],
            )
          : const Center(child: CircularProgressIndicator()),
    );
  }
}
