import 'dart:async';

import '../core/services.dart';

class FakeMicrophonePermission implements MicrophonePermission {
  @override
  Future<bool> request() async => true;
}

class FakeRecorderController implements RecorderController {
  final _segments = StreamController<RecordedSegment>.broadcast();
  @override
  Future<void> get ready => Future<void>.value();
  @override
  Stream<RecordedSegment> get segments => _segments.stream;
  @override
  Future<void> start(int sessionId) async {}
  @override
  Future<void> pause() async {}
  @override
  Future<void> resume() async {}
  @override
  Future<void> stop() async {
    _segments.add(
      const RecordedSegment(
        path: 'fake-segment.m4a',
        startOffsetMs: 0,
        durationMs: 60000,
      ),
    );
  }
}

class FakeTranscriber implements Transcriber {
  @override
  Future<String> transcribe(RecordedSegment segment) async =>
      'The party met a goblin guide and found a silver key.';
}

class FakeNotesEngine implements NotesEngine {
  @override
  Future<NotesResult> generate(
    String transcript,
    List<String> participants,
  ) async => const NotesResult(
    '## Summary\nThe party met a goblin guide and found a silver key.',
    {},
  );
}

class FakeModelManager implements ModelManager {
  final _states = StreamController<ModelState>.broadcast();
  bool _modelFileExists = false;
  ModelState _state = const ModelState(ModelStatus.ready);
  @override
  Stream<ModelState> get states => Stream.multi((controller) {
    controller.add(_state);
    controller.addStream(_states.stream);
  });
  @override
  ModelState get currentState => _state;
  @override
  bool get modelFileExists => _modelFileExists;
  @override
  bool get whisperModelFileExists => false;
  @override
  Future<String> get whisperPath async => 'fake-whisper-model';
  @override
  Future<String> get notesPath async => 'fake-notes-model';
  @override
  Future<void> downloadWhisper() async {}

  void _publish(ModelState state) {
    _state = state;
    _states.add(state);
  }

  @override
  Future<void> download({required String url, required String sha256}) async {
    _publish(const ModelState(ModelStatus.downloading));
    _modelFileExists = true;
    _publish(const ModelState(ModelStatus.checking));
    _publish(const ModelState(ModelStatus.ready));
  }

  @override
  Future<void> retry() async {
    if (!_modelFileExists) {
      throw StateError('Retry requires an existing model file');
    }
    _publish(const ModelState(ModelStatus.checking));
    _publish(const ModelState(ModelStatus.ready));
  }

  @override
  Future<void> redownload({required String url, required String sha256}) async {
    _modelFileExists = false;
    await download(url: url, sha256: sha256);
  }
}

class FakeExportService implements ExportService {
  @override
  Future<String> exportSession(int sessionId) async =>
      'Session $sessionId exported';
  @override
  Future<String> exportLibrary() async => 'Library exported';
}

class FakeWipeService implements WipeService {
  @override
  Future<void> wipe() async {}
}
