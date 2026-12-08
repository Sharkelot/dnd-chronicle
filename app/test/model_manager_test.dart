import 'dart:async';
import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:http/http.dart' as http;
import 'package:scribegoblin_flutter/data_control/data_services.dart';
import 'package:scribegoblin_flutter/models/model_manager.dart';

class _PausedDownloadClient extends http.BaseClient {
  final started = Completer<void>();
  final body = StreamController<List<int>>();

  @override
  Future<http.StreamedResponse> send(http.BaseRequest request) async {
    started.complete();
    return http.StreamedResponse(body.stream, 200);
  }

  @override
  void close() {
    body.close();
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('wipe cancellation waits for an in-flight model transfer', () async {
    final root = await Directory.systemTemp.createTemp('sg-model-wipe-');
    addTearDown(() => root.delete(recursive: true));
    const pathChannel = MethodChannel('plugins.flutter.io/path_provider');
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(pathChannel, (_) async => root.path);
    addTearDown(() => messenger.setMockMethodCallHandler(pathChannel, null));

    final client = _PausedDownloadClient();
    final manager = AppModelManager(client: client);
    final download = manager.download(
      url: 'https://example.test/model',
      sha256: List.filled(64, 'a').join(),
    );
    await client.started.future;
    await manager.cancelDownloadsAndWait();
    await download;
    await deletePrivateData(
      supportPath: root.path,
      documentsPath: root.path,
      temporaryPath: root.path,
      clearKeys: () async {},
    );

    expect(await Directory('${root.path}/models').exists(), isFalse);
    expect(await File('${root.path}/models/$localNotesModelName').exists(), isFalse);
    expect(await File('${root.path}/models/$localNotesModelName.part').exists(), isFalse);
  });
}
