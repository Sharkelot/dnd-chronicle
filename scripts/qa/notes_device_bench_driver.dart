import 'dart:convert';
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:integration_test/integration_test.dart';
import 'package:path_provider/path_provider.dart';
import 'package:scribegoblin_flutter/core/services.dart';
import 'package:scribegoblin_flutter/notes/engine.dart';
import 'package:scribegoblin_flutter/notes/llm_client.dart';
import 'package:scribegoblin_flutter/notes/notes_pipeline.dart';

void main() {
  IntegrationTestWidgetsFlutterBinding.ensureInitialized();
  testWidgets('device notes benchmark', (tester) async {
    final dir = await getApplicationSupportDirectory();
    final benchDir = '${dir.path}/bench';
    final name = await File('$benchDir/model-name.txt').readAsString();
    final model = '$benchDir/$name';
    await const MethodChannel('sg_llama/methods')
        .invokeMethod<void>('closeAndAwait');
    final transcript = await File('${dir.path}/bench/transcript.txt')
        .readAsString();
    final llm = _BenchClient(model);
    final clock = Stopwatch()..start();
    final notes = await tester.runAsync(
      () => NotesPipeline(
        llm,
        maxInputBytes: 7000,
      ).generate(transcript, const ['Player1: Aria', 'Player2: Bram']),
    ) as NotesResult;
    clock.stop();
    final rss = await const MethodChannel('sg_llama/methods')
        .invokeMethod<int>('peakRssKb');
    final out = {
      'model': model.split('/').last,
      'transcript_chars': transcript.length,
      'total_wall_ms': clock.elapsedMilliseconds,
      'peak_rss_kb': rss,
      'steps': llm.steps,
      'session_notes_chars': notes.sessionNotes.length,
      'player_notes_chars': notes.playerNotes.values.fold<int>(
        0,
        (n, s) => n + s.length,
      ),
    };
    await File('${dir.path}/bench/results.json').writeAsString(jsonEncode(out));
    expect(notes.sessionNotes.trim(), isNotEmpty);
  }, timeout: const Timeout(Duration(hours: 3)));
}

class _BenchClient implements LlmClient {
  _BenchClient(this.path);
  static const channel = MethodChannel('sg_llama/methods');
  final String path;
  final steps = <Map<String, Object?>>[];
  @override
  Future<String> complete(String system, String prompt) async {
    final watch = Stopwatch()..start();
    final result = await channel.invokeMapMethod<String, dynamic>(
      'benchComplete',
      {
        'path': path,
        'system': system,
        'prompt': prepareLocalPrompt(path, prompt),
        'maxTokens': 768,
      },
    );
    watch.stop();
    if (result == null || result['text'] is! String)
      throw StateError('JNI benchmark returned no text');
    final p = (result['prompt_tokens'] as num).toInt();
    final g = (result['generation_tokens'] as num).toInt();
    final pm = (result['prompt_eval_ms'] as num).toDouble();
    final gm = (result['generation_ms'] as num).toDouble();
    steps.add({
      'step': steps.length + 1,
      'wall_ms': watch.elapsedMilliseconds,
      'prompt_eval_tokens': p,
      'prompt_eval_ms': pm,
      'prompt_eval_tok_s': pm == 0 ? 0 : p * 1000 / pm,
      'generation_tokens': g,
      'generation_ms': gm,
      'generation_tok_s': gm == 0 ? 0 : g * 1000 / gm,
    });
    return stripThinking(result['text'] as String);
  }
}
