import 'dart:async';
import 'dart:convert';

import 'package:flutter_test/flutter_test.dart';
import 'package:scribegoblin_flutter/core/services.dart';
import 'package:scribegoblin_flutter/notes/glossary.dart';
import 'package:scribegoblin_flutter/notes/llm_client.dart';
import 'package:scribegoblin_flutter/notes/engine.dart';
import 'package:scribegoblin_flutter/notes/notes_pipeline.dart';
import 'package:http/testing.dart';
import 'package:http/http.dart' as http;

void main() {
  test('Qwen3 prompt disables thinking and returned thinking is stripped', () {
    expect(
      prepareLocalPrompt('/models/qwen3-4b.gguf', 'facts'),
      'facts\n/no_think',
    );
    expect(prepareLocalPrompt('/models/qwen2.5-1.5b.gguf', 'facts'), 'facts');
    expect(
      stripThinking('<think>private reasoning</think>\n- public fact'),
      '- public fact',
    );
    expect(stripThinking('- public fact'), '- public fact');
  });

  group('DndGlossary', () {
    final glossary = DndGlossary([
      const GlossaryTerm(
        'initiative',
        ['initiative roll', 'init'],
        'mechanic',
        'turn order',
      ),
      const GlossaryTerm('fireball', [], 'spell'),
      const GlossaryTerm('long rest', [], 'mechanic', 'extended rest'),
    ]);

    test('digest finds fuzzy terms and obeys byte limits', () {
      final result = glossary.digest(
        'The initiate of combat starts, then fireball',
        200,
      );
      expect(result, startsWith('initiative: turn order'));
      expect(result, contains('fireball'));
      expect(utf8.encode(result).length, lessThanOrEqualTo(200));
      expect(glossary.digest('initiative fireball', 5), isEmpty);
    });

    test(
      'definitions rank conditions and mechanics; aliases can be corrected',
      () {
        final ranked = DndGlossary([
          const GlossaryTerm('spell name', [], 'spell'),
          const GlossaryTerm('healing', [], 'mechanic', 'restoring health'),
          const GlossaryTerm('campaign', [], 'other', 'linked sessions'),
          const GlossaryTerm('blinded', [], 'condition', 'unable to see'),
          const GlossaryTerm('initiative', [], 'mechanic', 'turn order'),
        ]).digest('blinded, initiative, campaign, spell name', 500);
        expect(
          ranked,
          startsWith('blinded: unable to see, initiative: turn order'),
        );
        expect(ranked, endsWith('healing: restoring health'));
        expect(
          glossary.suggestions('We rolled init').single.term,
          'initiative',
        );
      },
    );

    test('suggestion keeps original text and rejects stale offsets', () {
      final suggestion = glossary
          .suggestions('They rolled initiate of, then cast fireball')
          .first;
      expect(suggestion.recognized, 'initiate of');
      expect(
        DndGlossary.applySuggestion(
          'They rolled initiate of, then cast fireball',
          suggestion,
        ),
        'They rolled initiative then cast fireball',
      );
      expect(DndGlossary.applySuggestion('changed text', suggestion), isNull);
    });
  });

  test(
    'chunking and reduction respect UTF-8 boundaries and preserve content',
    () {
      final text = '日' * 100;
      final chunks = chunkTranscript(text, 100);
      expect(chunks.length, greaterThan(1));
      expect(chunks.join(), text);
      expect(chunks.every((chunk) => utf8.encode(chunk).length <= 100), isTrue);
      final batches = reduceBatches([
        'a' * 10,
        'b' * 10,
        'c' * 10,
        'd' * 5,
      ], 25);
      expect(batches.expand((batch) => batch).length, 4);
      expect(
        batches.every((batch) => utf8.encode(batch.join('\n')).length <= 25),
        isTrue,
      );
    },
  );

  test(
    'OpenAI-compatible client parses content and reports status errors',
    () async {
      final client = OpenAiChatClient(
        client: MockClient((request) async {
          expect(request.url.path, '/v1/chat/completions');
          expect(request.headers['Authorization'], 'Bearer key');
          return http.Response(
            '{"choices":[{"message":{"content":"done"}}]}',
            200,
          );
        }),
        baseUrl: 'https://example.test/v1/',
        apiKey: 'key',
        model: 'test',
      );
      expect(await client.complete('system', 'prompt'), 'done');
      final failed = OpenAiChatClient(
        client: MockClient((_) async => http.Response('', 429)),
        baseUrl: 'https://example.test/v1',
        apiKey: 'key',
        model: 'test',
      );
      await expectLater(failed.complete('', ''), throwsA(isA<Exception>()));
    },
  );

  test('cancelled preflight cannot publish Ready', () async {
    final gate = Completer<bool>();
    final machine = PreflightStateMachine();
    final check = machine.check(() => gate.future);
    expect(machine.state.status, ModelStatus.checking);
    machine.cancel();
    gate.complete(true);
    await check;
    expect(machine.state.status, ModelStatus.failed);
  });

  test('superseded preflight cannot publish Ready', () async {
    final gate = Completer<bool>();
    final machine = PreflightStateMachine();
    final old = machine.check(() => gate.future);
    final newer = machine.check(() async => false);
    gate.complete(true);
    await Future.wait([old, newer]);
    expect(machine.state.status, ModelStatus.failed);
  });

  test(
    'map and player prompts stay within the configured byte budget',
    () async {
      final llm = _BudgetLlm(1200);
      await NotesPipeline(
        llm,
        maxInputBytes: 1200,
        chunkBytes: 60,
      ).generate('adventure transcript ' * 100, ['A: Hero']);
      expect(llm.promptSizes, isNotEmpty);
      expect(llm.promptSizes.every((bytes) => bytes <= 1200), isTrue);
    },
  );

  test('model download verifies SHA-256 before preflight', () async {
    final machine = PreflightStateMachine();
    await machine.downloadAndCheck(
      download: () async => utf8.encode('test'),
      expectedSha256:
          '9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08',
      preflight: () async => true,
    );
    expect(machine.state.status, ModelStatus.ready);
    await machine.downloadAndCheck(
      download: () async => utf8.encode('tampered'),
      expectedSha256:
          '9f86d081884c7d659a2feaa0c55ad015a3bf4f1b2b0b822cd15d6c15b0f00a08',
      preflight: () async => fail('bad checksum must not preflight'),
    );
    expect(machine.state.status, ModelStatus.failed);
    expect(machine.state.error, 'SHA-256 mismatch');
  });

  test(
    'map-reduce notes keeps details when reductions do not shrink',
    () async {
      final pipeline = NotesPipeline(
        _VerboseLlm(),
        maxInputBytes: 600,
        chunkBytes: 60,
      );
      final result = await pipeline.generate('word ' * 200, []);
      expect(
        result.sessionNotes,
        contains('Additional details (not condensed)'),
      );
    },
  );
}

class _VerboseLlm implements LlmClient {
  @override
  Future<String> complete(String system, String prompt) async =>
      '- ${'fact' * 20}';
}

class _BudgetLlm implements LlmClient {
  _BudgetLlm(this.maxBytes);
  final int maxBytes;
  final promptSizes = <int>[];
  @override
  Future<String> complete(String system, String prompt) async {
    final bytes = utf8.encode('$system\n\n$prompt').length;
    if (bytes > maxBytes) throw StateError('prompt exceeds byte budget');
    promptSizes.add(bytes);
    return '- fact';
  }
}
