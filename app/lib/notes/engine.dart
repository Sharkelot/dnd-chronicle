import 'package:flutter/services.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:http/http.dart' as http;

import '../core/services.dart';
import '../models/model_manager.dart';
import '../settings/settings_store.dart';
import 'glossary.dart';
import 'llm_client.dart';
import 'notes_pipeline.dart';

class LocalLlmClient implements LlmClient {
  LocalLlmClient(this.models);
  static const _channel = MethodChannel('sg_llama/methods');
  final AppModelManager models;

  @override
  Future<String> complete(String system, String prompt) async {
    final result = await _channel.invokeMethod<String>('complete', {
      'path': await models.notesPath,
      'system': system,
      'prompt': prompt,
      'maxTokens': 768,
    });
    if (result == null || result.isEmpty) {
      throw StateError('Local notes returned no text');
    }
    return result;
  }
}

class ConfiguredNotesEngine implements NotesEngine {
  ConfiguredNotesEngine(this.models, {FlutterSecureStorage? storage})
    : _settings = SettingsStore(storage ?? const FlutterSecureStorage());

  final AppModelManager models;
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
