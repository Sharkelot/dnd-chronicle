package com.scribegoblin.notes

import android.content.res.AssetManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.InputStream

data class GlossaryTerm(val term: String, val aliases: List<String>, val category: String, val shortDef: String = "")
data class CorrectionSuggestion(val recognized: String, val term: String, val start: Int, val end: Int, val matchedText: String)

/** Selects a small, transcript-relevant vocabulary hint; glossary text never replaces transcript text. */
class DndGlossary(private val entries: List<GlossaryTerm>, val licenseNotice: String = "") {
    private data class Pattern(val entryIndex: Int, val term: String, val words: List<String>, val joined: String, val shortAlias: Boolean)
    private val patterns = entries.mapIndexed { index, entry ->
        (listOf(entry.term) + entry.aliases).map { phrase ->
            val words = tokenize(phrase)
            val joined = words.joinToString("")
            Pattern(index, entry.term, words, joined, phrase in entry.aliases && joined.length in 2..4)
        }
    }
    private val exactIndex = patterns.flatten().groupBy({ it.joined }, { it.entryIndex })

    fun suggestions(text: String, limit: Int = 3): List<CorrectionSuggestion> {
        val words = Regex("\\S+").findAll(text).toList()
        val tokens = words.map { TOKEN.find(it.value.lowercase())?.value.orEmpty() }
        val found = LinkedHashMap<String, CorrectionSuggestion>()
        for (entryPatterns in patterns) for (pattern in entryPatterns) {
            val target = pattern.joined
            if ((!pattern.shortAlias && target.length < 5) || target in COMMON) continue
            for (size in pattern.words.size + 1 downTo (pattern.words.size - 1).coerceAtLeast(1)) {
                for (start in 0..(tokens.size - size).coerceAtLeast(-1)) {
                    val sample = tokens.subList(start, start + size)
                    val cleaned = sample.filterNot { it == "of" || it == "the" }.joinToString("")
                    val aliasExact = pattern.shortAlias && sample.size == 1 && cleaned == target
                    if ((!aliasExact && cleaned.length < 5) || cleaned == target && !aliasExact ||
                        !aliasExact && normalizedDistance(cleaned, target, .22) > .22) continue
                    val recognized = words.subList(start, start + size).joinToString(" ") { it.value.trim(',', '.', '!', '?', ';', ':') }
                    val begin = words[start].range.first
                    val end = words[start + size - 1].range.last + 1
                    found.putIfAbsent(recognized.lowercase(), CorrectionSuggestion(recognized, pattern.term, begin, end, text.substring(begin, end)))
                    if (found.size >= limit) return found.values.toList()
                }
            }
        }
        return found.values.toList()
    }

    fun digest(text: String, maxBytes: Int): String {
        if (maxBytes <= 0) return ""
        val tokens = tokenize(text)
        val longest = patterns.flatten().maxOfOrNull { it.words.size } ?: 1
        val matched = BooleanArray(entries.size)
        for (start in tokens.indices) for (size in 1..minOf(longest, tokens.size - start)) {
            val gram = tokens.subList(start, start + size).filterNot { it == "of" || it == "the" }.joinToString("")
            exactIndex[gram]?.forEach { matched[it] = true }
        }
        val byLength = HashMap<Int, MutableSet<String>>()
        for (start in tokens.indices) for (size in 1..minOf(longest + 1, tokens.size - start)) {
            val candidate = tokens.subList(start, start + size).filterNot { it == "of" || it == "the" }.joinToString("")
            if (candidate.length >= 5) byLength.getOrPut(candidate.length) { HashSet() }.add(candidate)
        }
        entries.indices.forEach { index ->
            if (!matched[index]) matched[index] = patterns[index].any { pattern ->
                if (pattern.shortAlias) pattern.joined in tokens
                else if (pattern.joined.length < 5 || pattern.joined in COMMON) false
                else byLength.entries.asSequence()
                    .filter { kotlin.math.abs(it.key - pattern.joined.length) <= (pattern.joined.length * .22).toInt() }
                    .any { (length, candidates) -> candidates.any { candidate -> normalizedDistance(candidate, pattern.joined, .22) <= .22 } }
            }
        }
        val ordered = entries.indices.sortedBy { index ->
            val entry = entries[index]
            when {
                matched[index] && entry.shortDef.isNotEmpty() && entry.category in setOf("condition", "mechanic") -> 0
                matched[index] && entry.shortDef.isNotEmpty() -> 1
                matched[index] -> 2
                entry.shortDef.isNotEmpty() && entry.category in setOf("condition", "mechanic") -> 3
                entry.shortDef.isNotEmpty() -> 4
                else -> 5
            }
        }.map(entries::get)
        val lines = mutableListOf<String>()
        for (entry in ordered) {
            val line = if (entry.shortDef.isNotEmpty()) "${entry.term}: ${entry.shortDef}" else entry.term
            val candidate = (lines + line).joinToString(", ")
            if (candidate.toByteArray(Charsets.UTF_8).size <= maxBytes) lines += line
        }
        return lines.joinToString(", ")
    }

    companion object {
        private val COMMON = setOf("there", "where", "which", "their", "other", "about", "would", "could", "should", "people", "action", "attack", "damage", "spell", "character", "round", "level", "class", "turn", "light", "water", "world", "check", "point", "time")
        private val TOKEN = Regex("[a-z0-9]+")

        fun applySuggestion(text: String, suggestion: CorrectionSuggestion): String? =
            if (suggestion.start < 0 || suggestion.end > text.length || suggestion.start >= suggestion.end ||
                text.substring(suggestion.start, suggestion.end) != suggestion.matchedText) null
            else text.replaceRange(suggestion.start, suggestion.end, suggestion.term)

        fun load(assets: AssetManager): DndGlossary = assets.open("knowledge/dnd-glossary-v1.json").use(::load)

        fun load(input: InputStream): DndGlossary {
            val root = Json.parseToJsonElement(input.bufferedReader().use { it.readText() }).jsonObject
            val entries = root.getValue("entries").jsonArray.map { element ->
                val value = element.jsonObject
                GlossaryTerm(value.getValue("term").jsonPrimitive.content,
                    value.getValue("aliases").jsonArray.map { it.jsonPrimitive.content },
                    value.getValue("category").jsonPrimitive.content,
                    value["short_def"]?.jsonPrimitive?.content.orEmpty())
            }
            return DndGlossary(entries, root["license_notice"]?.jsonPrimitive?.content.orEmpty())
        }

        private fun tokenize(value: String) = TOKEN.findAll(value.lowercase()).map { it.value }.toList()

        private fun normalizedDistance(a: String, b: String, maxRatio: Double): Double {
            if (a == b) return 0.0
            val maxDistance = (maxOf(a.length, b.length) * maxRatio).toInt()
            if (kotlin.math.abs(a.length - b.length) > maxDistance) return 1.0
            var previous = IntArray(b.length + 1) { it }
            for (i in a.indices) {
                val current = IntArray(b.length + 1)
                current[0] = i + 1
                var rowMin = current[0]
                for (j in b.indices) {
                    current[j + 1] = minOf(current[j] + 1, previous[j + 1] + 1,
                        previous[j] + if (a[i] == b[j]) 0 else 1)
                    rowMin = minOf(rowMin, current[j + 1])
                }
                if (rowMin > maxDistance) return 1.0
                previous = current
            }
            return previous.last().toDouble() / maxOf(a.length, b.length)
        }
    }
}
