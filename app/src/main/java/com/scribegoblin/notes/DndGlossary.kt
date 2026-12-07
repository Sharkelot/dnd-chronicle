package com.scribegoblin.notes

import android.content.res.AssetManager
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.InputStream

data class GlossaryTerm(val term: String, val aliases: List<String>, val category: String, val shortDef: String = "")
data class CorrectionSuggestion(val recognized: String, val term: String)

/** Selects a small, transcript-relevant vocabulary hint; glossary text never replaces transcript text. */
class DndGlossary(private val entries: List<GlossaryTerm>) {
    fun suggestions(text: String, limit: Int = 3): List<CorrectionSuggestion> {
        val words = Regex("\\S+").findAll(text).toList()
        val tokens = words.map { TOKEN.find(it.value.lowercase())?.value.orEmpty() }
        val found = LinkedHashMap<String, CorrectionSuggestion>()
        for (entry in entries) for (phrase in listOf(entry.term) + entry.aliases) {
            val targetWords = tokenize(phrase)
            val target = targetWords.joinToString("")
            val shortAlias = phrase in entry.aliases && target.length in 2..4
            if ((!shortAlias && target.length < 5) || target in COMMON) continue
            for (size in targetWords.size + 1 downTo (targetWords.size - 1).coerceAtLeast(1)) {
                for (start in 0..(tokens.size - size).coerceAtLeast(-1)) {
                    val sample = tokens.subList(start, start + size)
                    val cleaned = sample.filterNot { it == "of" || it == "the" }.joinToString("")
                    val aliasExact = shortAlias && sample.size == 1 && cleaned == target
                    if ((!aliasExact && cleaned.length < 5) || cleaned == target && !aliasExact ||
                        !aliasExact && normalizedDistance(cleaned, target) > .22) continue
                    val recognized = words.subList(start, start + size).joinToString(" ") { it.value.trim(',', '.', '!', '?', ';', ':') }
                    found.putIfAbsent(recognized.lowercase(), CorrectionSuggestion(recognized, entry.term))
                    if (found.size >= limit) return found.values.toList()
                }
            }
        }
        return found.values.toList()
    }

    fun digest(text: String, maxBytes: Int): String {
        if (maxBytes <= 0) return ""
        val ordered = entries.sortedBy { entry ->
            val matched = matches(text, entry)
            when {
                matched && entry.shortDef.isNotEmpty() && entry.category in setOf("condition", "mechanic") -> 0
                matched && entry.shortDef.isNotEmpty() -> 1
                matched -> 2
                entry.shortDef.isNotEmpty() && entry.category in setOf("condition", "mechanic") -> 3
                entry.shortDef.isNotEmpty() -> 4
                else -> 5
            }
        }
        val lines = mutableListOf<String>()
        for (entry in ordered) {
            val line = if (entry.shortDef.isNotEmpty()) "${entry.term}: ${entry.shortDef}" else entry.term
            val candidate = (lines + line).joinToString(", ")
            if (candidate.toByteArray(Charsets.UTF_8).size <= maxBytes) lines += line
        }
        return lines.joinToString(", ")
    }

    private fun matches(text: String, entry: GlossaryTerm): Boolean {
        val tokens = tokenize(text)
        for (phrase in listOf(entry.term) + entry.aliases) {
            val target = tokenize(phrase).joinToString("")
            val shortAlias = phrase in entry.aliases && target.length in 2..4
            if ((!shortAlias && target.length < 5) || target in COMMON) continue
            if (shortAlias && target in tokens) return true
            val targetWords = tokenize(phrase).size
            for (size in (targetWords - 1).coerceAtLeast(1)..targetWords + 1) {
                for (start in 0..(tokens.size - size).coerceAtLeast(-1)) {
                    val sample = tokens.subList(start, start + size).filterNot { it == "of" || it == "the" }.joinToString("")
                    if (sample.length >= 5 && normalizedDistance(sample, target) <= .22) return true
                }
            }
        }
        return false
    }

    companion object {
        private val COMMON = setOf("there", "where", "which", "their", "other", "about", "would", "could", "should", "people", "action", "attack", "damage", "spell", "character", "round", "level", "class", "turn", "light", "water", "world", "check", "point", "time")
        private val TOKEN = Regex("[a-z0-9]+")

        fun load(assets: AssetManager): DndGlossary = assets.open("knowledge/dnd-glossary-v1.json").use(::load)

        fun load(input: InputStream): DndGlossary {
            val entries = Json.parseToJsonElement(input.bufferedReader().use { it.readText() })
                .jsonObject.getValue("entries").jsonArray.map { element ->
                    val value = element.jsonObject
                    GlossaryTerm(value.getValue("term").jsonPrimitive.content,
                        value.getValue("aliases").jsonArray.map { it.jsonPrimitive.content },
                        value.getValue("category").jsonPrimitive.content,
                        value["short_def"]?.jsonPrimitive?.content.orEmpty())
                }
            return DndGlossary(entries)
        }

        private fun tokenize(value: String) = TOKEN.findAll(value.lowercase()).map { it.value }.toList()

        private fun normalizedDistance(a: String, b: String): Double {
            var previous = IntArray(b.length + 1) { it }
            for (i in a.indices) {
                val current = IntArray(b.length + 1)
                current[0] = i + 1
                for (j in b.indices) current[j + 1] = minOf(current[j] + 1, previous[j + 1] + 1,
                    previous[j] + if (a[i] == b[j]) 0 else 1)
                previous = current
            }
            return previous.last().toDouble() / maxOf(a.length, b.length)
        }
    }
}
