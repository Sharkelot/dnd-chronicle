import 'package:crypto/crypto.dart';

abstract interface class MicrophonePermission {
  Future<bool> request();
}

class RecordedSegment {
  const RecordedSegment({
    required this.path,
    required this.startOffsetMs,
    required this.durationMs,
  });
  final String path;
  final int startOffsetMs;
  final int durationMs;
}

abstract interface class RecorderController {
  Future<void> get ready;
  Stream<RecordedSegment> get segments;
  Future<void> start(int sessionId);
  Future<void> pause();
  Future<void> resume();
  Future<void> stop();
}

abstract interface class Transcriber {
  Future<String> transcribe(RecordedSegment segment);
}

abstract interface class NotesEngine {
  Future<NotesResult> generate(String transcript, List<String> participants);
}

class NotesResult {
  const NotesResult(this.sessionNotes, this.playerNotes);
  final String sessionNotes;
  final Map<String, String> playerNotes;
}

enum ModelStatus { downloading, checking, ready, failed }

const notesModelUrl =
    'https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF/resolve/91cad51170dc346986eccefdc2dd33a9da36ead9/qwen2.5-1.5b-instruct-q4_k_m.gguf';
const notesModelSha256 =
    '6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e';

class ModelState {
  const ModelState(this.status, {this.error});
  final ModelStatus status;
  final String? error;
}

abstract interface class ModelManager {
  Stream<ModelState> get states;
  ModelState get currentState;
  bool get modelFileExists;
  bool get whisperModelFileExists;
  Future<String> get whisperPath;
  Future<String> get notesPath;
  Future<void> downloadWhisper();
  Future<void> download({required String url, required String sha256});
  Future<void> retry();
  Future<void> redownload({required String url, required String sha256});
}

abstract interface class ExportService {
  Future<String> exportSession(int sessionId);
  Future<String> exportLibrary();
}

abstract interface class WipeService {
  Future<void> wipe();
}

/// Engines register a close-and-wait action before their files can be removed.
final List<Future<void> Function()> wipeCloseHooks = [];

/// Prevents a late or cancelled model check from publishing Ready.
class PreflightStateMachine {
  ModelState state = const ModelState(ModelStatus.failed);
  int _generation = 0;

  Future<void> check(Future<bool> Function() preflight) async {
    final job = ++_generation;
    state = const ModelState(ModelStatus.checking);
    await _runCheck(job, preflight);
  }

  Future<void> downloadAndCheck({
    required Future<List<int>> Function() download,
    required String expectedSha256,
    required Future<bool> Function() preflight,
  }) async {
    if (!RegExp(r'^[a-fA-F0-9]{64}$').hasMatch(expectedSha256)) {
      throw ArgumentError.value(expectedSha256, 'expectedSha256');
    }
    final job = ++_generation;
    state = const ModelState(ModelStatus.downloading);
    try {
      final bytes = await download();
      if (job != _generation) return;
      if (sha256.convert(bytes).toString() != expectedSha256.toLowerCase()) {
        state = const ModelState(ModelStatus.failed, error: 'SHA-256 mismatch');
        return;
      }
      state = const ModelState(ModelStatus.checking);
      await _runCheck(job, preflight);
    } catch (error) {
      if (job == _generation) {
        state = ModelState(ModelStatus.failed, error: error.toString());
      }
    }
  }

  Future<void> _runCheck(int job, Future<bool> Function() preflight) async {
    try {
      final ready = await preflight();
      if (job == _generation) {
        state = ModelState(ready ? ModelStatus.ready : ModelStatus.failed);
      }
    } catch (error) {
      if (job == _generation) {
        state = ModelState(ModelStatus.failed, error: error.toString());
      }
    }
  }

  void cancel() {
    _generation++;
    state = const ModelState(ModelStatus.failed);
  }
}
