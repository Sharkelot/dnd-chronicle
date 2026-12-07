import 'package:flutter_secure_storage/flutter_secure_storage.dart';

class SettingsStore {
  SettingsStore(this._storage);
  final FlutterSecureStorage _storage;

  Future<String> get notesEngine async =>
      await _storage.read(key: 'notesEngine') ?? 'local';
  Future<String> get transcriptionEngine async =>
      await _storage.read(key: 'transcriptionEngine') ?? 'local';
  Future<String> get endpoint async =>
      await _storage.read(key: 'cloudEndpoint') ?? 'https://api.openai.com/v1';
  Future<String> get apiKey async =>
      await _storage.read(key: 'cloudApiKey') ?? '';
  Future<String> get cloudModel async =>
      await _storage.read(key: 'cloudModel') ?? 'gpt-4o-mini';
  Future<String> get cloudTranscriptionModel async =>
      await _storage.read(key: 'cloudTranscriptionModel') ?? 'whisper-1';

  Future<void> save({
    required String notesEngine,
    required String transcriptionEngine,
    required String endpoint,
    required String apiKey,
    required String cloudModel,
    required String cloudTranscriptionModel,
  }) async {
    await _storage.write(key: 'notesEngine', value: notesEngine);
    await _storage.write(
      key: 'transcriptionEngine',
      value: transcriptionEngine,
    );
    await _storage.write(key: 'cloudEndpoint', value: endpoint);
    await _storage.write(key: 'cloudApiKey', value: apiKey);
    await _storage.write(key: 'cloudModel', value: cloudModel);
    await _storage.write(
      key: 'cloudTranscriptionModel',
      value: cloudTranscriptionModel,
    );
  }
}
