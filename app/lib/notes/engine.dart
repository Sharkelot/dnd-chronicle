import 'package:flutter/services.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:http/http.dart' as http;

import '../core/services.dart';
import '../settings/settings_store.dart';
import 'glossary.dart';
import 'llm_client.dart';
import 'notes_pipeline.dart';

// shortcut: model family comes from the pinned filename; update if Qwen3 files are renamed.
String prepareLocalPrompt(String modelPath, String prompt) =>
    modelPath.toLowerCase().contains('qwen3') ? '$prompt\n/no_think' : prompt;

String stripThinking(String output) => output.replaceAll(
  RegExp(r'<think>[\s\S]*?</think>\s*', caseSensitive: false),
  '',
);

class LocalLlmClient implements LlmClient {
  LocalLlmClient(this.models);
  static const _channel = MethodChannel('sg_llama/methods');
  final ModelManager models;

  @override
  Future<String> complete(String system, String prompt) async {
    final path = await models.notesPath;
    final result = await _channel.invokeMethod<String>('complete', {
      'path': path,
      'system': system,
      'prompt': prepareLocalPrompt(path, prompt),
      'maxTokens': 768,
    });
    if (result == null || result.isEmpty) {
      throw StateError('Local notes returned no text');
    }
    return stripThinking(result);
  }
}

class ConfiguredNotesEngine implements NotesEngine {
  ConfiguredNotesEngine(this.models, {FlutterSecureStorage? storage})
    : _settings = SettingsStore(storage ?? const FlutterSecureStorage());

  final ModelManager models;
  final SettingsStore _settings;
  final http.Client _http = http.Client();
  Future<DndGlossary>? _glossary;

  Future<DndGlossary> get glossary => _glossary ??= rootBundle
      .loadString('assets/knowledge/dnd-glossary-v1.json')
      .then(DndGlossary.fromJson);

  @override
  Future<NotesResult> generate(
    String transcript,
    List<String> participants,
  ) async {
    final local = await _settings.notesEngine != 'cloud';
    final LlmClient client = local
        ? LocalLlmClient(models)
        : OpenAiChatClient(
            client: _http,
            baseUrl: await _settings.endpoint,
            apiKey: await _settings.apiKey,
            model: await _settings.cloudModel,
          );
    return NotesPipeline(
      client,
      maxInputBytes: 7000,
      glossary: await glossary,
    ).generate(transcript, participants);
  }
}
