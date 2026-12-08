import 'dart:io';

import 'package:material_ui/material_ui.dart';
import 'package:http/http.dart' as http;
import 'package:flutter_riverpod/flutter_riverpod.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:integration_test/integration_test.dart';
import 'package:scribegoblin_flutter/main.dart';
import 'package:scribegoblin_flutter/data/database.dart';
import 'package:scribegoblin_flutter/core/services.dart';
import 'package:scribegoblin_flutter/fakes/services.dart';
import 'package:scribegoblin_flutter/store/store.dart';
import 'package:scribegoblin_flutter/data_control/data_services.dart';
import 'package:scribegoblin_flutter/notes/notes_pipeline.dart';
import 'package:scribegoblin_flutter/notes/llm_client.dart';
import 'package:drift/native.dart';
import 'package:path_provider/path_provider.dart';
import 'package:flutter/services.dart';
import 'package:flutter_secure_storage/flutter_secure_storage.dart';

void main() {
  IntegrationTestWidgetsFlutterBinding.ensureInitialized();
  testWidgets('launch, record, transcribe, generate notes, export, and wipe', (
    tester,
  ) async {
    if (const bool.fromEnvironment('REAL_WHISPER')) {
      await const FlutterSecureStorage().write(
        key: 'notesEngine',
        value: 'cloud',
      );
    }
    final database = AppDatabase.forTesting(NativeDatabase.memory());
    final purchases = FakePurchaseGateway();
    const mockPort = String.fromEnvironment('MOCK_OPENAI_PORT');
    final mockHost = Platform.isAndroid ? '10.0.2.2' : '127.0.0.1';
    final mockBase = 'http://$mockHost:$mockPort/v1';
    final overrides = [
      databaseProvider.overrideWithValue(database),
      purchaseGatewayProvider.overrideWithValue(purchases),
      microphonePermissionProvider.overrideWithValue(
        FakeMicrophonePermission(),
      ),
      notesEngineProvider.overrideWithValue(
        NotesPipeline(
          OpenAiChatClient(
            client: http.Client(),
            baseUrl: mockBase,
            apiKey: 'e2e-test-key',
            model: 'e2e-test',
          ),
          maxInputBytes: 3000,
        ),
      ),
      exportServiceProvider.overrideWithValue(AppExportService(database)),
    ];
    if (!const bool.fromEnvironment('REAL_WHISPER')) {
      overrides.add(modelManagerProvider.overrideWithValue(FakeModelManager()));
    }
    if (!const bool.fromEnvironment('REAL_RECORDER')) {
      overrides.add(
        recorderProvider.overrideWithValue(FakeRecorderController()),
      );
    }
    await tester.pumpWidget(
      ProviderScope(overrides: [...overrides], child: const ScribeGoblinApp()),
    );
    await tester.pumpAndSettle();
    if (Platform.isIOS) {
      for (final channel in ['sg_stt/methods', 'sg_llama/methods']) {
        final smoke = await MethodChannel(channel)
            .invokeMapMethod<String, dynamic>('nativeSmoke');
        expect(
          smoke?['version'],
          isNotEmpty,
          reason: '$channel did not load its native engine',
        );
        expect(
          smoke?['symbol'],
          isTrue,
          reason: '$channel did not call its pinned engine',
        );
      }
    }
    expect(find.text('Scribe Goblin'), findsOneWidget);
    await tester.tap(find.text('Record'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byType(TextField).first, 'Chronicle E2E');
    tester.binding.focusManager.primaryFocus?.unfocus();
    await tester.pumpAndSettle();
    final startButton = find.text('Start recording');
    await tester.ensureVisible(startButton);
    await tester.tap(startButton);
    await tester.pump();
    await tester.runAsync(
      () => Future<void>.delayed(const Duration(seconds: 2)),
    );
    await tester.pump();
    if (const bool.fromEnvironment('REAL_RECORDER')) {
      await tester.runAsync(
        () => Future<void>.delayed(const Duration(seconds: 2)),
      );
      await tester.pump();
    }
    // Permission is stubbed so both simulators reach the real native recorder.
    expect(find.textContaining('Recording in progress'), findsOneWidget);
    await tester.tap(find.text('Stop recording'));
    await tester.pumpAndSettle();
    final session = (await database.select(database.sessions).get()).single;
    expect(session.title, 'Chronicle E2E');
    if (const bool.fromEnvironment('REAL_RECORDER')) {
      final segments = await database.select(database.segments).get();
      expect(segments, isNotEmpty);
      expect(await File(segments.first.filePath).length(), greaterThan(0));
    }
    final realWhisper = const bool.fromEnvironment('REAL_WHISPER');
    final transcript = realWhisper
        ? await ProviderScope.containerOf(
                tester.element(find.byType(ScribeGoblinApp)),
              )
              .read(transcriberProvider)
              .transcribe(
                RecordedSegment(
                  path:
                      '${(await getApplicationSupportDirectory()).path}/sessions/e2e-speech.m4a',
                  startOffsetMs: 0,
                  durationMs: 2500,
                ),
              )
        : await FakeTranscriber().transcribe(
            const RecordedSegment(
              path: 'fake-segment.m4a',
              startOffsetMs: 0,
              durationMs: 1,
            ),
          );
    if (realWhisper) {
      expect(transcript.toLowerCase(), contains('goblin'));
      expect(transcript.toLowerCase(), contains('dragon'));
    }
    await database.updateTranscript(session.id, transcript);
    await tester.tap(find.text('Library'));
    await tester.pumpAndSettle();
    final sessionTile = find.text('Chronicle E2E');
    await tester.ensureVisible(sessionTile);
    await tester.tap(sessionTile);
    await tester.pumpAndSettle();
    final sessionTitle = find.text('Session');
    for (
      var attempt = 0;
      attempt < 30 && sessionTitle.evaluate().isEmpty;
      attempt++
    ) {
      await tester.runAsync(
        () => Future<void>.delayed(const Duration(seconds: 1)),
      );
      await tester.pumpAndSettle();
    }
    expect(sessionTitle, findsOneWidget);
    final generateButton = find.text('Generate notes');
    for (
      var attempt = 0;
      attempt < 10 && generateButton.evaluate().isEmpty;
      attempt++
    ) {
      await tester.drag(find.byType(ListView).last, const Offset(0, -500));
      await tester.pumpAndSettle();
    }
    expect(generateButton, findsOneWidget);
    await tester.ensureVisible(generateButton);
    await tester.tap(generateButton);
    await tester.runAsync(
      () => Future<void>.delayed(const Duration(seconds: 2)),
    );
    await tester.pumpAndSettle(const Duration(seconds: 2));
    expect(
      (await database.select(database.sessions).get()).single.notesMarkdown,
      contains('Moonstone Vault'),
    );
    const shareChannel = MethodChannel('dev.fluttercommunity.plus/share');
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(shareChannel, (_) async => 'success');
    expect(
      await ProviderScope.containerOf(
        tester.element(find.byType(ScribeGoblinApp)),
      ).read(exportServiceProvider).exportSession(session.id),
      'Export ready to share',
    );
    expect(
      await File(
        '${(await getTemporaryDirectory()).path}/scribe-goblin-session-${session.id}.zip',
      ).length(),
      greaterThan(0),
    );
    expect(await database.select(database.sessions).get(), hasLength(1));
    final captureResponse = await http.post(
      Uri.parse(mockBase).replace(path: '/e2e/capture-ready'),
    );
    expect(captureResponse.statusCode, 201);
    await tester.runAsync(
      () => Future<void>.delayed(const Duration(seconds: 3)),
    );
    final supportPath = (await getApplicationSupportDirectory()).path;
    final wipeService = ProviderScope.containerOf(
      tester.element(find.byType(ScribeGoblinApp)),
    ).read(wipeServiceProvider);
    await tester.pumpWidget(const SizedBox.shrink());
    await wipeService.wipe();
    expect(await Directory('$supportPath/sessions').exists(), isFalse);
    expect(await Directory('$supportPath/models').exists(), isFalse);
    IntegrationTestWidgetsFlutterBinding.instance.reportData = {
      'executed_test': 'Scribe Goblin integration flow',
      'executed_cases': [
        {
          'name': const bool.fromEnvironment('REAL_RECORDER')
              ? 'real native recorder'
              : 'fake recorder',
          'verdict': 'pass',
        },
        {'name': 'microphone permission stub', 'verdict': 'pass'},
        {
          'name': realWhisper
              ? 'real Whisper transcription'
              : 'fake transcription path',
          'verdict': 'pass',
          if (realWhisper) 'transcript': transcript,
        },
        {'name': 'real cloud notes HTTP client', 'verdict': 'pass'},
        {
          'name': 'real export service (share platform stubbed)',
          'verdict': 'pass',
        },
        {'name': 'wipe service', 'verdict': 'pass'},
      ],
    };
  });
}
