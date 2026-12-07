package com.scribegoblin.notes

/**
 * Map-reduce notes generation. The local model has a ~4K token window, so the transcript
 * is chunked for the MAP step and the resulting bullets are reduced hierarchically until
 * they fit, then turned into session notes and per-player notes. Chunk and budget limits
 * are UTF-8 byte counts (the on-device client caps input in bytes, not characters).
 */
class NotesPipeline(
    private val llm: LlmClient,
    private val maxInputBytes: Int,
    private val chunkBytes: Int = CHUNK_BYTES_LOCAL,
    private val glossary: DndGlossary? = null,
) {

    data class Result(val sessionNotes: String, val playerNotes: Map<String, String>)

    suspend fun generate(transcript: String, participants: List<String>): Result {
        val mapBytes = maxInputBytes - renderedBytes(MAP_SYSTEM, mapPrompt("", participants, ""))
        require(mapBytes > 0) { "Participants exceed the notes input budget" }
        val digestShare = minOf(maxInputBytes * MAX_GLOSSARY_SHARE / 100,
            if (maxInputBytes <= LOCAL_INPUT_BYTES) MAX_GLOSSARY_BYTES_LOCAL else MAX_GLOSSARY_BYTES_CLOUD)
        val chunks = chunkTranscript(transcript, minOf(chunkBytes, (mapBytes - digestShare).coerceAtLeast(1)))
        var bullets = mutableListOf<String>()
        for (chunk in chunks) {
            bullets += bulletize(chunk, participants)
        }
        // Hierarchical reduce: fold bullets batch by batch until a single batch fits.
        // A verbose model can fail to shrink; instead of failing the run, stop after a
        // bounded number of rounds (or as soon as a round does not shrink) and truncate.
        var rounds = 0
        val batchBytes = maxInputBytes - renderedBytes(MAP_SYSTEM, mapPrompt("", participants, ""))
        val reduceBytes = maxInputBytes - renderedBytes(REDUCE_SYSTEM, reducePrompt("", participants))
        require(batchBytes > 0 && reduceBytes > 0) { "Participants exceed the notes input budget" }
        bullets = bullets.flatMap { chunkTranscript(it, batchBytes) }.toMutableList()
        while (rounds < MAX_REDUCE_ROUNDS) {
            val batches = reduceBatches(bullets, batchBytes)
            if (batches.size <= 1) break
            rounds++
            val next = mutableListOf<String>()
            for (batch in batches) {
                next += bulletize(batch.joinToString("\n"), participants)
            }
            if (next.sumOf { it.length } >= bullets.sumOf { it.length }) break
            bullets = next
        }
        val fitted = mutableListOf<String>()
        val leftover = mutableListOf<String>()
        for (bullet in bullets) {
            val candidate = (fitted + bullet).joinToString("\n")
            if (candidate.utf8Size() <= reduceBytes) fitted += bullet else leftover += bullet
        }
        val facts = fitted.joinToString("\n")
        val sessionNotes = llm.complete(REDUCE_SYSTEM, reducePrompt(facts, participants))
            .let { notes -> if (leftover.isEmpty()) notes else notes.trimEnd() +
                "\n\n## Additional details (not condensed)\n" + leftover.joinToString("\n") }
        val playerNotes = LinkedHashMap<String, String>()
        for (participant in participants) {
            playerNotes[participant] = llm.complete(PLAYER_SYSTEM, playerPrompt(participant, facts))
        }
        return Result(sessionNotes, playerNotes)
    }

    private suspend fun bulletize(text: String, participants: List<String>): List<String> {
        val baseBytes = renderedBytes(MAP_SYSTEM, mapPrompt(text, participants, ""))
        val available = (maxInputBytes - baseBytes).coerceAtLeast(0)
        val digestLimit = minOf(available, maxInputBytes * MAX_GLOSSARY_SHARE / 100,
            if (maxInputBytes <= LOCAL_INPUT_BYTES) MAX_GLOSSARY_BYTES_LOCAL else MAX_GLOSSARY_BYTES_CLOUD)
        val digest = glossary?.digest(text, digestLimit).orEmpty()
        val raw = llm.complete(MAP_SYSTEM, mapPrompt(text, participants, digest))
        return raw.lines().map { it.trim() }.filter { it.isNotEmpty() && it != "-" }
    }

    companion object {
        // Local client caps each call at 7000 UTF-8 bytes incl. system prompt and participants.
        const val CHUNK_BYTES_LOCAL = 3000
        const val CHUNK_BYTES_CLOUD = 60000
        private const val MAX_REDUCE_ROUNDS = 4
        private const val LOCAL_INPUT_BYTES = 7000
        private const val MAX_GLOSSARY_SHARE = 15
        private const val MAX_GLOSSARY_BYTES_LOCAL = 1050
        private const val MAX_GLOSSARY_BYTES_CLOUD = 2400

        private const val MAP_SYSTEM =
            "You are a meticulous note-taker for live-action D&D sessions. " +
                "Extract concise bullet facts: key events, NPCs met, locations, decisions made, " +
                "loot gained or spent, and who did what. Use the participants list (Player: Character) " +
                "to attribute actions correctly. Output one bullet per line starting with '- '. " +
                "No preamble, no commentary."

        private const val REDUCE_SYSTEM =
            "You are a D&D session scribe. Turn bullet facts into clear, well-organized session notes in markdown."

        private const val PLAYER_SYSTEM =
            "You are a D&D session scribe writing personal notes for one player about their session."

        private fun participantsBlock(participants: List<String>): String =
            if (participants.isEmpty()) "(none given)" else participants.joinToString("\n")

        private fun mapPrompt(text: String, participants: List<String>, digest: String) =
            "Participants (Player: Character):\n${participantsBlock(participants)}\n\n" +
                "D&D glossary hints (vocabulary only):\n$digest\n\n" +
                "Session excerpt:\n$text\n\nExtract bullet facts from this excerpt."

        private fun reducePrompt(facts: String, participants: List<String>) =
            "Participants (Player: Character):\n${participantsBlock(participants)}\n\n" +
                "Facts from the whole session:\n$facts\n\n" +
                "Write session notes in markdown with exactly these headings:\n" +
                "## Summary\n## Scenes\n## NPCs\n## Locations\n## Plot threads\n## Decisions\n## Loot"

        private fun playerPrompt(participant: String, facts: String) =
            "Write personal notes for this participant (format 'Player: Character'): $participant\n\n" +
                "Facts from the session:\n$facts\n\n" +
                "Markdown, concise: what their character did and experienced, decisions, loot, " +
                "NPCs met, and open questions for next time."
    }
}

private fun renderedBytes(system: String, prompt: String): Int = "$system\n\n$prompt".toByteArray(Charsets.UTF_8).size

private fun CharSequence.utf8Size(): Int = toString().toByteArray(Charsets.UTF_8).size

/** Longest prefix of this string whose UTF-8 encoding fits [maxBytes]; never splits a code point. */
private fun truncateToBytes(text: String, maxBytes: Int): String {
    if (text.utf8Size() <= maxBytes) return text
    val out = StringBuilder()
    var bytes = 0
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        val cpBytes = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8).size
        if (bytes > 0 && bytes + cpBytes > maxBytes) break
        out.appendCodePoint(cp)
        bytes += cpBytes
        i += Character.charCount(cp)
    }
    return out.toString()
}

/**
 * Split [text] into chunks of at most [maxBytes] UTF-8 bytes, preferring paragraph
 * boundaries, then line boundaries, then hard splits on code-point boundaries.
 * Pure — unit tested.
 */
fun chunkTranscript(text: String, maxBytes: Int): List<String> {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return emptyList()
    if (trimmed.utf8Size() <= maxBytes) return listOf(trimmed)
    val chunks = mutableListOf<String>()
    val current = StringBuilder()
    fun flush() {
        if (current.isNotBlank()) {
            chunks.add(current.toString().trim())
            current.setLength(0)
        }
    }
    for (paragraph in trimmed.split(Regex("\n\\s*\n"))) {
        if (paragraph.utf8Size() > maxBytes) {
            flush()
            val lineChunk = StringBuilder()
            fun flushLine() {
                if (lineChunk.isNotBlank()) {
                    chunks.add(lineChunk.toString().trim())
                    lineChunk.setLength(0)
                }
            }
            for (line in paragraph.split('\n')) {
                if (line.utf8Size() > maxBytes) {
                    flushLine()
                    var rest = line
                    while (rest.utf8Size() > maxBytes) {
                        val cut = truncateToBytes(rest, maxBytes)
                        chunks.add(cut)
                        rest = rest.substring(cut.length)
                    }
                    if (rest.isNotEmpty()) lineChunk.append(rest).append('\n')
                    continue
                }
                if (lineChunk.utf8Size() + line.utf8Size() + 1 > maxBytes) flushLine()
                lineChunk.append(line).append('\n')
            }
            flushLine()
            continue
        }
        if (current.utf8Size() + paragraph.utf8Size() + 2 > maxBytes) flush()
        current.append(paragraph).append("\n\n")
    }
    flush()
    return chunks.filter { it.isNotBlank() }
}

/**
 * Greedily pack [items] into batches whose joined UTF-8 size (newline-separated) stays
 * within [maxBytes]. An item larger than [maxBytes] ends up alone in its own batch.
 * Pure — unit tested.
 */
fun reduceBatches(items: List<String>, maxBytes: Int): List<List<String>> {
    if (items.isEmpty()) return emptyList()
    val batches = mutableListOf<MutableList<String>>()
    var current = mutableListOf<String>()
    var currentBytes = 0
    for (item in items) {
        val itemBytes = item.utf8Size()
        var added = itemBytes
        if (current.isNotEmpty()) {
            added += 1 // newline separator
            if (currentBytes + added > maxBytes) {
                batches.add(current)
                current = mutableListOf()
                currentBytes = 0
                added = itemBytes
            }
        }
        current.add(item)
        currentBytes += added
    }
    if (current.isNotEmpty()) batches.add(current)
    return batches
}
