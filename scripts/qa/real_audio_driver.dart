import 'dart:convert';
import 'dart:io';
import 'dart:math' as math;
import 'dart:typed_data';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:integration_test/integration_test.dart';
import 'package:http/http.dart' as http;
import 'package:path_provider/path_provider.dart';
import 'package:scribegoblin_flutter/core/services.dart';
import 'package:scribegoblin_flutter/models/model_manager.dart';
import 'package:scribegoblin_flutter/notes/engine.dart';
import 'package:scribegoblin_flutter/notes/llm_client.dart';
import 'package:scribegoblin_flutter/notes/notes_pipeline.dart';
import 'package:scribegoblin_flutter/notes/glossary.dart';

void main() {
  IntegrationTestWidgetsFlutterBinding.ensureInitialized();
  testWidgets(
    'real audio transcription and notes',
    (tester) async {
      final appDir = await getApplicationSupportDirectory();
      final qaDir = Directory('${appDir.path}/qa');
      await qaDir.create(recursive: true);
      final fixturePcmPath = '${qaDir.path}/pcm-regression.wav';
      final fixtureSamples = await const MethodChannel('sg_stt/methods')
          .invokeMethod<int>('qaDecodeAudio', {
            'audioPath': '${appDir.path}/qa-pcm-regression.m4a',
            'wavPath': fixturePcmPath,
          });
      expect(fixtureSamples, 320000);
      final fixtureBytes = await File(fixturePcmPath).readAsBytes();
      final fixtureData = ByteData.sublistView(fixtureBytes);
      var squareSum = 0.0;
      var crossings = 0;
      var previous = fixtureData.getInt16(44, Endian.little);
      for (var i = 0; i < fixtureSamples!; i++) {
        final sample = fixtureData.getInt16(44 + i * 2, Endian.little);
        squareSum += sample * sample;
        if ((sample >= 0) != (previous >= 0)) crossings++;
        previous = sample;
      }
      expect(math.sqrt(squareSum / fixtureSamples), greaterThan(1000));
      expect(crossings / 2 / 20, closeTo(440, 20));
      if (const bool.fromEnvironment('PCM_FIXTURE_ONLY')) return;
      final audio = '${appDir.path}/qa-input.m4a';
      final segment = RecordedSegment(
        path: audio,
        startOffsetMs: 0,
        durationMs: 600000,
      );
      final transcriptClock = Stopwatch()..start();
      final notesOnly = const bool.fromEnvironment('NOTES_ONLY');
      final String transcript;
      var transcriptionSeconds = 0.0;
      final glossary = DndGlossary.fromJson(
        await rootBundle.loadString('assets/knowledge/dnd-glossary-v1.json'),
      );
      if (notesOnly) {
        transcript = await File('${qaDir.path}/transcript.txt').readAsString();
      } else {
        final raw = (await tester.runAsync<String?>(
          () => const MethodChannel('sg_stt/methods').invokeMethod<String>(
            'transcribe',
            {
              'path': '${appDir.path}/models/ggml-base.en-q8_0.bin',
              'audioPath': segment.path,
            },
          ),
        )) ?? '';
        transcriptClock.stop();
        transcriptionSeconds = transcriptClock.elapsedMilliseconds / 1000;
        if (raw.trim().isEmpty) {
          throw StateError('Whisper returned an empty transcript');
        }
        final decodedSamples = await const MethodChannel('sg_stt/methods')
            .invokeMethod<int>('qaDecodedSampleCount');
        expect(decodedSamples, closeTo(600 * 16000, 16000));
        var corrected = raw.trim();
        final suggestions = glossary.suggestions(
          corrected,
          limit: corrected.split(RegExp(r'\s+')).length,
        );
        for (final suggestion in suggestions.reversed) {
          corrected = DndGlossary.applySuggestion(corrected, suggestion) ?? corrected;
        }
        transcript = corrected;
        await File('${qaDir.path}/transcript.txt').writeAsString(transcript);
      }
      final onDevice = const bool.fromEnvironment('ON_DEVICE_NOTES');
      final transcribeOnly = const bool.fromEnvironment('TRANSCRIBE_ONLY');
      if (transcribeOnly) {
        await File('${qaDir.path}/timings.json').writeAsString(
          jsonEncode({
            'transcription_seconds': transcriptionSeconds,
            'transcript_chars': transcript.length,
          }),
        );
        return;
      }
      if (notesOnly) {
        final previous = jsonDecode(
          await File('${qaDir.path}/timings.json').readAsString(),
        ) as Map<String, dynamic>;
        transcriptionSeconds = (previous['transcription_seconds'] as num).toDouble();
      }
      final notesClock = Stopwatch()..start();
      final NotesResult notes;
      var notesEngine = onDevice
          ? (const bool.fromEnvironment('NOTES_MODEL_05')
              ? 'qwen2.5-0.5b-q4_k_m'
              : 'qwen2.5-1.5b-q4_k_m')
          : 'cloud-gemma';
      if (onDevice) {
        notes = await tester.runAsync(() async {
          final manager = AppModelManager();
          await Future<void>.delayed(const Duration(seconds: 2));
          if (manager.currentState.status == ModelStatus.checking) {
            await manager.states.firstWhere(
              (state) => state.status == ModelStatus.ready || state.status == ModelStatus.failed,
            );
          }
          if (manager.currentState.status != ModelStatus.ready) {
            await _installSmallModel(manager);
            notesEngine = 'qwen2.5-0.5b-q4_k_m';
          }
          final client = LocalLlmClient(manager);
          try {
            return await NotesPipeline(client, maxInputBytes: 7000, glossary: glossary).generate(
              transcript,
              const ['Player1: Aria', 'Player2: Bram'],
            );
          } catch (_) {
            if (notesEngine != 'qwen2.5-1.5b-q4_k_m') rethrow;
            await _installSmallModel(manager);
            notesEngine = 'qwen2.5-0.5b-q4_k_m';
            return NotesPipeline(client, maxInputBytes: 7000, glossary: glossary).generate(
              transcript,
              const ['Player1: Aria', 'Player2: Bram'],
            );
          }
        }) as NotesResult;
      } else {
        const port = String.fromEnvironment('CLOUD_PORT');
        notes = await tester.runAsync(() async {
          final client = OpenAiChatClient(
            client: http.Client(),
            baseUrl: 'http://10.0.2.2:$port/v1',
            apiKey: 'qa-placeholder',
            model: 'gemma-4-e4b-it',
          );
          return NotesPipeline(client, maxInputBytes: 7000, glossary: glossary).generate(
            transcript,
            const ['Player1: Aria', 'Player2: Bram'],
          );
        }) as NotesResult;
      }
      notesClock.stop();
      await File('${qaDir.path}/notes.md').writeAsString(notes.sessionNotes);
      await File('${qaDir.path}/player-notes.json').writeAsString(
        jsonEncode(notes.playerNotes),
      );
      await File('${qaDir.path}/timings.json').writeAsString(
        jsonEncode({
          'transcription_seconds': transcriptionSeconds,
          'notes_seconds': notesClock.elapsedMilliseconds / 1000,
          'transcript_chars': transcript.length,
          'notes_chars': notes.sessionNotes.length,
          'notes_engine': notesEngine,
        }),
      );
      expect(notes.sessionNotes.trim(), isNotEmpty);
    },
    timeout: const Timeout(Duration(hours: 2)),
  );
}

Future<void> _installSmallModel(AppModelManager manager) async {
  const url = 'https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/9217f5db79a29953eb74d5343926648285ec7e67/qwen2.5-0.5b-instruct-q4_k_m.gguf';
  const sha = '74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db';
  await manager.redownload(url: url, sha256: sha);
  if (manager.currentState.status != ModelStatus.ready) {
    throw StateError('0.5B model preflight failed: ${manager.currentState.error}');
  }
}
