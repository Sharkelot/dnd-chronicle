import 'dart:async';
import 'dart:io';
import 'dart:developer' as developer;

import 'package:crypto/crypto.dart' as crypto;
import 'package:flutter/services.dart';
import 'package:http/http.dart' as http;
import 'package:path_provider/path_provider.dart';

import '../core/services.dart';

const whisperModelUrl =
    'https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-base.en-q8_0.bin';
const whisperModelSha256 =
    'a4d4a0768075e13cfd7e19df3ae2dbc4a68d37d36a7dad45e8410c9a34f8c87e';
const localNotesModelName = 'qwen2.5-1.5b-instruct-q4_k_m.gguf';

class AppModelManager implements ModelManager {
  AppModelManager({http.Client? client}) : _client = client ?? http.Client() {
    wipeCloseHooks.add(() async {
      await cancelDownloadsAndWait();
      await closeAndAwait();
    });
    unawaited(_initialize());
  }
  static const _llama = MethodChannel('sg_llama/methods');
  static const _stt = MethodChannel('sg_stt/methods');
  final http.Client _client;
  final _states = StreamController<ModelState>.broadcast();
  final _transfers = <Future<void>>{};
  ModelState _state = const ModelState(ModelStatus.failed);
  int _job = 0;

  @override
  Stream<ModelState> get states => _states.stream;
  @override
  ModelState get currentState => _state;
  @override
  bool get modelFileExists => File(_notesPath).existsSync();

  Future<String> get _directory async =>
      '${(await getApplicationSupportDirectory()).path}/models';
  String? _lastModelPath;
  String get _notesPath => _lastModelPath ?? '';
  @override
  Future<String> get notesPath async {
    final path = '${await _directory}/$localNotesModelName';
    _lastModelPath = path;
    return path;
  }

  void _set(ModelStatus status, {String? error}) {
    _state = ModelState(status, error: error);
    if (!_states.isClosed) _states.add(_state);
  }

  Future<void> _initialize() async {
    _whisperPathCached = await whisperPath;
    final path = await notesPath;
    if (await File(path).exists()) await retry();
  }

  @override
  Future<String> get whisperPath async =>
      '${await _directory}/ggml-base.en-q8_0.bin';
  @override
  bool get whisperModelFileExists =>
      File(_whisperPathCached ?? '').existsSync();
  String? _whisperPathCached;
  @override
  Future<void> downloadWhisper() => _runTransfer(_downloadWhisper);

  Future<void> _downloadWhisper() async {
    if (whisperModelFileExists) return;
    final job = ++_job;
    _set(ModelStatus.downloading);
    final path = await whisperPath;
    _whisperPathCached = path;
    final temporary = File('$path.part');
    try {
      await Directory(await _directory).create(recursive: true);
      final response = await _client.send(
        http.Request('GET', Uri.parse(whisperModelUrl)),
      );
      if (response.statusCode != 200) {
        throw HttpException(
          'Whisper model download returned HTTP ${response.statusCode}',
        );
      }
      await response.stream.pipe(temporary.openWrite());
      if (job != _job) return;
      if ((await crypto.sha256.bind(temporary.openRead()).first).toString() !=
          whisperModelSha256) {
        throw const FormatException('Whisper model SHA-256 mismatch');
      }
      await temporary.rename(path);
    } catch (error) {
      if (job == _job) _set(ModelStatus.failed, error: error.toString());
      rethrow;
    } finally {
      if (await temporary.exists()) await temporary.delete();
    }
  }

  @override
  Future<void> download({required String url, required String sha256}) {
    if (url == whisperModelUrl) return downloadWhisper();
    if (!RegExp(r'^[a-fA-F0-9]{64}$').hasMatch(sha256)) {
      return Future.error(ArgumentError.value(sha256, 'sha256'));
    }
    return _runTransfer(() => _download(url: url, sha256: sha256));
  }

  Future<void> _download({required String url, required String sha256}) async {
    final job = ++_job;
    _set(ModelStatus.downloading);
    try {
      final path = await notesPath;
      await Directory(await _directory).create(recursive: true);
      final temporary = File('$path.part');
      final response = await _client.send(http.Request('GET', Uri.parse(url)));
      if (response.statusCode != 200) {
        throw HttpException(
          'Model download returned HTTP ${response.statusCode}',
        );
      }
      await response.stream.pipe(temporary.openWrite());
      if (job != _job) {
        if (await temporary.exists()) await temporary.delete();
        return;
      }
      final digest = await crypto.sha256.bind(temporary.openRead()).first;
      if (digest.toString() != sha256.toLowerCase()) {
        await temporary.delete();
        throw const FormatException('SHA-256 mismatch');
      }
      await temporary.rename(path);
      if (job == _job) {
        _set(ModelStatus.checking);
        await _preflight(job, path);
      }
    } catch (error) {
      if (job == _job) _set(ModelStatus.failed, error: error.toString());
    }
  }

  Future<void> _runTransfer(Future<void> Function() transfer) {
    late final Future<void> future;
    future = transfer().whenComplete(() => _transfers.remove(future));
    _transfers.add(future);
    return future;
  }

  Future<void> cancelDownloadsAndWait() async {
    ++_job;
    _client.close();
    for (final transfer in List.of(_transfers)) {
      try {
        await transfer;
      } catch (_) {
        developer.log('Model transfer stopped during cancellation.');
      }
    }
  }

  @override
  Future<void> retry() async {
    final job = ++_job;
    await closeAndAwait();
    if (job != _job) return;
    final path = await notesPath;
    if (!await File(path).exists()) {
      _set(ModelStatus.failed, error: 'Model file is missing');
      return;
    }
    _set(ModelStatus.checking);
    await _preflight(job, path);
  }

  @override
  Future<void> redownload({required String url, required String sha256}) async {
    ++_job;
    await closeAndAwait();
    final path = await notesPath;
    final file = File(path);
    if (await file.exists()) await file.delete();
    await download(url: url, sha256: sha256);
  }

  Future<void> _preflight(int job, String path) async {
    try {
      final result = await _llama.invokeMethod<String>('preflight', {
        'path': path,
        'system': 'You are a helpful assistant.',
        'prompt': 'Reply with one greeting.',
        'maxTokens': 8,
      });
      if (job == _job) {
        _set(
          result?.trim().isNotEmpty == true
              ? ModelStatus.ready
              : ModelStatus.failed,
        );
      }
    } catch (error) {
      if (job == _job) _set(ModelStatus.failed, error: error.toString());
    }
  }

  Future<void> closeAndAwait() async {
    try {
      await _stt.invokeMethod<void>('closeAndAwait');
    } on MissingPluginException {
      // Unit tests and platforms without native whisper.cpp have no active decode.
    }
    try {
      await _llama.invokeMethod<void>('closeAndAwait');
    } on MissingPluginException {
      // Unit tests and platforms without local llama.cpp have no native handle.
    }
  }
}
