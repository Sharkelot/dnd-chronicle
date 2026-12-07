import 'dart:convert';

import 'package:http/http.dart' as http;

abstract interface class LlmClient {
  Future<String> complete(String system, String prompt);
}

class OpenAiChatClient implements LlmClient {
  OpenAiChatClient({
    required this.client,
    required this.baseUrl,
    required this.apiKey,
    required this.model,
  });
  final http.Client client;
  final String baseUrl;
  final String apiKey;
  final String model;

  @override
  Future<String> complete(String system, String prompt) async {
    final response = await client.post(
      Uri.parse('${baseUrl.replaceFirst(RegExp(r'/+$'), '')}/chat/completions'),
      headers: {
        'Authorization': 'Bearer $apiKey',
        'Content-Type': 'application/json',
      },
      body: jsonEncode({
        'model': model,
        'messages': [
          {'role': 'system', 'content': system},
          {'role': 'user', 'content': prompt},
        ],
      }),
    );
    if (response.statusCode < 200 || response.statusCode >= 300) {
      throw Exception('Notes server returned HTTP ${response.statusCode}');
    }
    final data = jsonDecode(response.body) as Map<String, dynamic>;
    final choices = data['choices'] as List?;
    final first = choices?.isNotEmpty == true ? choices!.first : null;
    final message = first is Map ? first['message'] : null;
    final content = message is Map ? message['content'] : null;
    if (content is! String) {
      throw const FormatException('No message content in chat response');
    }
    return content;
  }
}
