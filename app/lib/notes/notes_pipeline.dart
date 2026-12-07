import 'dart:convert';

import '../core/services.dart';
import 'glossary.dart';
import 'llm_client.dart';

int _size(String value) => utf8.encode(value).length;

String _takeBytes(String text, int maxBytes) {
  final out = StringBuffer();
  var size = 0;
  for (final rune in text.runes) {
    final char = String.fromCharCode(rune);
    final bytes = _size(char);
    if (size > 0 && size + bytes > maxBytes) break;
    out.write(char);
    size += bytes;
  }
  return out.toString();
}

List<String> chunkTranscript(String text, int maxBytes) {
  if (maxBytes <= 0) throw ArgumentError.value(maxBytes, 'maxBytes');
  final trimmed = text.trim();
  if (trimmed.isEmpty) return [];
  if (_size(trimmed) <= maxBytes) return [trimmed];
  final chunks = <String>[];
  final current = StringBuffer();
  var currentBytes = 0;
  void flush() {
    final value = current.toString().trim();
    if (value.isNotEmpty) chunks.add(value);
    current.clear();
    currentBytes = 0;
  }

  for (final paragraph in trimmed.split(RegExp(r'\n\s*\n'))) {
    if (_size(paragraph) > maxBytes) {
      flush();
      final lines = StringBuffer();
      var lineBytes = 0;
      void flushLine() {
        final value = lines.toString().trim();
        if (value.isNotEmpty) chunks.add(value);
        lines.clear();
        lineBytes = 0;
      }

      for (final line in paragraph.split('\n')) {
        if (_size(line) > maxBytes) {
          flushLine();
          var rest = line;
          while (_size(rest) > maxBytes) {
            final part = _takeBytes(rest, maxBytes);
            chunks.add(part);
            rest = rest.substring(part.length);
          }
          if (rest.isNotEmpty) {
            lines.write('$rest\n');
            lineBytes = _size(lines.toString());
          }
        } else {
          if (lineBytes + _size(line) + 1 > maxBytes) flushLine();
          lines.write('$line\n');
          lineBytes = _size(lines.toString());
        }
      }
      flushLine();
    } else {
      final separator = currentBytes == 0 ? 0 : 2;
      if (currentBytes + separator + _size(paragraph) > maxBytes) flush();
      if (currentBytes > 0) current.write('\n\n');
      current.write(paragraph);
      currentBytes = _size(current.toString());
    }
  }
  flush();
  return chunks;
}

List<List<String>> reduceBatches(List<String> items, int maxBytes) {
  if (items.isEmpty) return [];
  final batches = <List<String>>[];
  var current = <String>[];
  var bytes = 0;
  for (final item in items) {
    final itemBytes = _size(item);
    final projected = bytes + (current.isEmpty ? 0 : 1) + itemBytes;
    if (current.isNotEmpty && projected > maxBytes) {
      batches.add(current);
      current = [];
      bytes = 0;
    }
    if (current.isEmpty && itemBytes > maxBytes) {
      batches.add([item]);
      continue;
    }
    if (current.isNotEmpty) bytes++;
    current.add(item);
    bytes += itemBytes;
  }
  if (current.isNotEmpty) batches.add(current);
  return batches;
}

class NotesPipeline implements NotesEngine {
  NotesPipeline(
    this.llm, {
    required this.maxInputBytes,
    this.chunkBytes = 3000,
    this.glossary,
  });
  final LlmClient llm;
  final int maxInputBytes;
  final int chunkBytes;
  final DndGlossary? glossary;

  static const _mapSystem =
      'You are a meticulous note-taker for live-action D&D sessions. Extract concise bullet facts: key events, NPCs met, locations, decisions made, loot gained or spent, and who did what. Use the participants list (Player: Character) to attribute actions correctly. Output one bullet per line starting with "- ". No preamble, no commentary.';
  static const _reduceSystem =
      'You are a D&D session scribe. Turn bullet facts into clear, well-organized session notes in markdown.';
  static const _playerSystem =
      'You are a D&D session scribe writing personal notes for one player about their session.';

  String _participants(List<String> participants) =>
      participants.isEmpty ? '(none given)' : participants.join('\n');
  String _mapPrompt(String text, List<String> participants, String digest) =>
      'Participants (Player: Character):\n${_participants(participants)}\n\nD&D glossary hints (vocabulary only):\n$digest\n\nSession excerpt:\n$text\n\nExtract bullet facts from this excerpt.';

  @override
  Future<NotesResult> generate(
    String transcript,
    List<String> participants,
  ) async {
    final mapBase = _size('$_mapSystem\n\n${_mapPrompt('', participants, '')}');
    final available = maxInputBytes - mapBase;
    if (available <= 0) {
      throw ArgumentError('Participants exceed the notes input budget');
    }
    final chunks = chunkTranscript(
      transcript,
      chunkBytes < available ? chunkBytes : available,
    );
    var bullets = <String>[];
    for (final chunk in chunks) {
      final digest = glossary?.digest(chunk, (available * .15).floor()) ?? '';
      final raw = await llm.complete(
        _mapSystem,
        _mapPrompt(chunk, participants, digest),
      );
      bullets.addAll(
        raw
            .split('\n')
            .map((line) => line.trim())
            .where((line) => line.isNotEmpty && line != '-'),
      );
    }
    final batchLimit =
        maxInputBytes -
        _size('$_mapSystem\n\n${_mapPrompt('', participants, '')}');
    bullets = bullets
        .expand((item) => chunkTranscript(item, batchLimit))
        .toList();
    var rounds = 0;
    while (rounds < 4) {
      final batches = reduceBatches(bullets, batchLimit);
      if (batches.length <= 1) break;
      final next = <String>[];
      for (final batch in batches) {
        final output = await llm.complete(
          _mapSystem,
          _mapPrompt(batch.join('\n'), participants, ''),
        );
        next.addAll(
          output
              .split('\n')
              .map((line) => line.trim())
              .where((line) => line.isNotEmpty && line != '-'),
        );
      }
      if (next.fold<int>(0, (sum, item) => sum + item.length) >=
          bullets.fold<int>(0, (sum, item) => sum + item.length)) {
        break;
      }
      bullets = next;
      rounds++;
    }
    const reducePrefix = 'Participants (Player: Character):\n';
    const reduceFactsPrefix = '\n\nFacts from the whole session:\n';
    const reduceSuffix =
        '\n\nWrite session notes in markdown with exactly these headings:\n## Summary\n## Scenes\n## NPCs\n## Locations\n## Plot threads\n## Decisions\n## Loot';
    final reduceBase = _size(
      '$_reduceSystem\n\n$reducePrefix${_participants(participants)}$reduceFactsPrefix$reduceSuffix',
    );
    final reduceLimit = maxInputBytes - reduceBase;
    if (reduceLimit < 0) {
      throw ArgumentError('Participants exceed the notes input budget');
    }
    final fitted = <String>[];
    final leftover = <String>[];
    for (final item in bullets) {
      if (_size([...fitted, item].join('\n')) <= reduceLimit) {
        fitted.add(item);
      } else {
        leftover.add(item);
      }
    }
    final facts = fitted.join('\n');
    final prompt =
        '$reducePrefix${_participants(participants)}$reduceFactsPrefix$facts$reduceSuffix';
    var sessionNotes = await llm.complete(_reduceSystem, prompt);
    if (leftover.isNotEmpty) {
      sessionNotes =
          '${sessionNotes.trimRight()}\n\n## Additional details (not condensed)\n${leftover.join('\n')}';
    }
    final playerNotes = <String, String>{};
    for (final participant in participants) {
      const prefix =
          'Write personal notes for this participant (format "Player: Character"): ';
      const factsPrefix = '\n\nFacts from the session:\n';
      const suffix =
          '\n\nMarkdown, concise: what their character did and experienced, decisions, loot, NPCs met, and open questions for next time.';
      final factsLimit =
          maxInputBytes -
          _size('$_playerSystem\n\n$prefix$participant$factsPrefix$suffix');
      if (factsLimit < 0) {
        throw ArgumentError('Participant exceeds the notes input budget');
      }
      final playerPrompt =
          '$prefix$participant$factsPrefix${_takeBytes(facts, factsLimit)}$suffix';
      playerNotes[participant] = await llm.complete(
        _playerSystem,
        playerPrompt,
      );
    }
    return NotesResult(sessionNotes, playerNotes);
  }
}
