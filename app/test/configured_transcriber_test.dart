import 'package:flutter_test/flutter_test.dart';
import 'package:scribegoblin_flutter/transcribe/configured_transcriber.dart';

void main() {
  test('transcription gating follows the selected engine', () {
    expect(
      canTranscribe(
        engine: 'cloud',
        whisperModelAvailable: false,
        cloudConfigured: true,
      ),
      isTrue,
    );
    expect(
      canTranscribe(
        engine: 'local',
        whisperModelAvailable: false,
        cloudConfigured: true,
      ),
      isFalse,
    );
    expect(
      canTranscribe(
        engine: 'cloud',
        whisperModelAvailable: true,
        cloudConfigured: false,
      ),
      isFalse,
    );
  });
}
