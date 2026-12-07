import 'dart:convert';
import 'dart:math' as math;

class GlossaryTerm {
  const GlossaryTerm(
    this.term,
    this.aliases,
    this.category, [
    this.shortDef = '',
  ]);
  final String term;
  final List<String> aliases;
  final String category;
  final String shortDef;
}

class CorrectionSuggestion {
  const CorrectionSuggestion(
    this.recognized,
    this.term,
    this.start,
    this.end,
    this.matchedText,
  );
  final String recognized;
  final String term;
  final int start;
  final int end;
  final String matchedText;
}

class DndGlossary {
  DndGlossary(this.entries);
  final List<GlossaryTerm> entries;
  static const _common = {
    'there',
    'where',
    'which',
    'their',
    'other',
    'about',
    'would',
    'could',
    'should',
    'people',
    'action',
    'attack',
    'damage',
    'spell',
    'character',
    'round',
    'level',
    'class',
    'turn',
    'light',
    'water',
    'world',
    'check',
    'point',
    'time',
  };
  static List<String> _tokens(String value) =>
      RegExp(r'[a-z0-9]+')
          .allMatches(value.toLowerCase())
          .map((m) => m[0]!)
          .toList();
  static String _join(List<String> words) =>
      words.where((w) => w != 'of' && w != 'the').join();
  static int _distance(String a, String b) {
    var row = List<int>.generate(b.length + 1, (i) => i);
    for (var i = 0; i < a.length; i++) {
      final next = List<int>.filled(b.length + 1, 0)..[0] = i + 1;
      for (var j = 0; j < b.length; j++) {
        next[j + 1] = math.min(
          math.min(next[j] + 1, row[j + 1] + 1),
          row[j] + (a[i] == b[j] ? 0 : 1),
        );
      }
      row = next;
    }
    return row.last;
  }

  static DndGlossary fromJson(String json) {
    final root = jsonDecode(json) as Map<String, dynamic>;
    return DndGlossary(
      (root['entries'] as List)
          .map(
            (item) => GlossaryTerm(
              item['term'] as String,
              (item['aliases'] as List).cast<String>(),
              item['category'] as String,
              item['short_def'] as String? ?? '',
            ),
          )
          .toList(),
    );
  }

  String digest(String text, int maxBytes) {
    if (maxBytes <= 0) return '';
    final words = _tokens(text);
    final matched = <int>{};
    for (var i = 0; i < entries.length; i++) {
      final phrases = [entries[i].term, ...entries[i].aliases];
      for (final phrase in phrases) {
        final target = _join(_tokens(phrase));
        if (target.length < 5 || _common.contains(target)) continue;
        if (words.any(
              (w) =>
                  _distance(w, target) / math.max(w.length, target.length) <=
                  .22,
            ) ||
            RegExp(r'\b' + RegExp.escape(phrase.toLowerCase()) + r'\b')
                .hasMatch(text.toLowerCase())) {
          matched.add(i);
          break;
        }
      }
    }
    final order = List<int>.generate(entries.length, (i) => i)
      ..sort((a, b) {
        int rank(int i) {
          final e = entries[i];
          if (matched.contains(i) &&
              e.shortDef.isNotEmpty &&
              {'condition', 'mechanic'}.contains(e.category)) {
            return 0;
          }
          if (matched.contains(i) && e.shortDef.isNotEmpty) return 1;
          if (matched.contains(i)) return 2;
          if (e.shortDef.isNotEmpty &&
              {'condition', 'mechanic'}.contains(e.category)) {
            return 3;
          }
          if (e.shortDef.isNotEmpty) return 4;
          return 5;
        }

        return rank(a).compareTo(rank(b));
      });
    final lines = <String>[];
    for (final i in order) {
      final e = entries[i];
      final line = e.shortDef.isEmpty ? e.term : '${e.term}: ${e.shortDef}';
      final candidate = [...lines, line].join(', ');
      if (utf8.encode(candidate).length <= maxBytes) lines.add(line);
    }
    return lines.join(', ');
  }

  List<CorrectionSuggestion> suggestions(String text, {int limit = 3}) {
    final matches = RegExp(r'\S+').allMatches(text).toList();
    final found = <String, CorrectionSuggestion>{};
    for (final entry in entries) {
      for (final phrase in [entry.term, ...entry.aliases]) {
        final targetWords = _tokens(phrase);
        final target = _join(targetWords);
        final shortAlias =
            entry.aliases.contains(phrase) &&
            target.length >= 2 &&
            target.length <= 4;
        if ((!shortAlias && target.length < 5) || _common.contains(target)) {
          continue;
        }
        for (
          var size = targetWords.length + 1;
          size >= math.max(1, targetWords.length - 1);
          size--
        ) {
          for (var start = 0; start + size <= matches.length; start++) {
            final sample = matches.sublist(start, start + size);
            final sampleWords = sample
                .map((m) => _tokens(m[0]!))
                .expand((x) => x)
                .toList();
            final candidate = _join(
              sampleWords
                  .where((word) => word != 'of' && word != 'the')
                  .toList(),
            );
            final exactAlias =
                shortAlias && sampleWords.length == 1 && candidate == target;
            if ((!exactAlias && candidate.length < 5) ||
                candidate == target && !exactAlias ||
                !exactAlias &&
                    _distance(candidate, target) /
                            math.max(candidate.length, target.length) >
                        .22) {
              continue;
            }
            final begin = sample.first.start;
            final end = sample.last.end;
            final recognized = sample
                .map((m) => m[0]!.replaceAll(RegExp(r'[,!.?;:]+$'), ''))
                .join(' ');
            found.putIfAbsent(
              recognized.toLowerCase(),
              () => CorrectionSuggestion(
                recognized,
                entry.term,
                begin,
                end,
                text.substring(begin, end),
              ),
            );
            if (found.length >= limit) return found.values.toList();
          }
        }
      }
    }
    return found.values.toList();
  }

  static String? applySuggestion(String text, CorrectionSuggestion suggestion) {
    if (suggestion.start < 0 ||
        suggestion.end > text.length ||
        suggestion.start >= suggestion.end ||
        text.substring(suggestion.start, suggestion.end) !=
            suggestion.matchedText) {
      return null;
    }
    return text.replaceRange(suggestion.start, suggestion.end, suggestion.term);
  }
}
