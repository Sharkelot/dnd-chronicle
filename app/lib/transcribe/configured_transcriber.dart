import 'dart:convert';
import 'dart:io';

import 'package:flutter_secure_storage/flutter_secure_storage.dart';
import 'package:http/http.dart' as http;

import '../core/services.dart';
import '../notes/glossary.dart';
import '../settings/settings_store.dart';
import 'whisper_transcriber.dart';

bool canTranscribe({
  required String engine,
  required bool whisperModelAvailable,
  required bool cloudConfigured,
}) => engine == 'cloud' ? cloudConfigured : whisperModelAvailable;

class ConfiguredTranscriber implements Transcriber {
  ConfiguredTranscriber(this.models, this.glossary)
    : _settings = SettingsStore(const FlutterSecureStorage());

  final ModelManager models;
  final Future<DndGlossary> glossary;
  final SettingsStore _settings;
  final http.Client _client = http.Client();

  @override
  Future<String> transcribe(RecordedSegment segment) async {
    final raw = await _settings.transcriptionEngine == 'cloud'
        ? await _transcribeCloud(segment.path)
        : await WhisperTranscriber(models).transcribe(segment);
    final dictionary = await glossary;
    var corrected = raw.trim();
    final suggestions = dictionary.suggestions(
      corrected,
      limit: corrected.split(RegExp(r'\s+')).length,
    );
    for (final suggestion in suggestions.reversed) {
      corrected =
          DndGlossary.applySuggestion(corrected, suggestion) ?? corrected;
    }
    return corrected;
  }

  Future<String> _transcribeCloud(String path) async {
    final request =
        http.MultipartRequest(
            'POST',
            Uri.parse(
              '${(await _settings.endpoint).replaceFirst(RegExp(r'/+$'), '')}/audio/transcriptions',
            ),
          )
          ..headers['Authorization'] = 'Bearer ${await _settings.apiKey}'
          ..fields['model'] = await _settings.cloudTranscriptionModel
          ..files.add(
            await http.MultipartFile.fromPath(
              'file',
              path,
              filename: File(path).uri.pathSegments.last,
            ),
          );
    final response = await _client.send(request);
    final body = await response.stream.bytesToString();
    if (response.statusCode < 200 || response.statusCode >= 300) {
      throw HttpException(
        'Transcription server returned HTTP ${response.statusCode}',
      );
    }
    final text = (jsonDecode(body) as Map<String, dynamic>)['text'];
    if (text is! String) {
      throw const FormatException('No text field in transcription response');
    }
    return text;
  }
}
