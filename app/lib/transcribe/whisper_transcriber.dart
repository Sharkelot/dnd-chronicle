import 'package:flutter/services.dart';

import '../core/services.dart';

class WhisperTranscriber implements Transcriber {
  WhisperTranscriber(this.models);
  static const _channel = MethodChannel('sg_stt/methods');
  final ModelManager models;

  @override
  Future<String> transcribe(RecordedSegment segment) async =>
      (await _channel.invokeMethod<String>('transcribe', {
                'path': await models.whisperPath,
                'audioPath': segment.path,
              }) ??
              '')
          .trim();
}
