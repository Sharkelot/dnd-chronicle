package com.dndchronicle.notes

/**
 * Map-reduce notes generation. The local model has a ~4K token window, so the transcript
 * is chunked for the MAP step and the resulting bullets are reduced hierarchically until
 * they fit, then turned into session notes and per-player notes.
 */
class NotesPipeline(
    private val llm: LlmClient,
    private val maxInputChars: Int,
    private val chunkChars: Int = CHUNK_CHARS_LOCAL,
) {

    data class Result(val sessionNotes: String, val playerNotes: Map<String, String>)

    suspend fun generate(transcript: String, participants: List<String>): Result {
        val chunks = chunkTranscript(transcript, chunkChars)
        var bullets = mutableListOf<String>()
        for (chunk in chunks) {
            bullets += bulletize(chunk, participants)
        }
        // Hierarchical reduce: fold bullets batch by batch until a single batch fits.
        while (true) {
            val batches = reduceBatches(bullets, maxInputChars)
            if (batches.size <= 1) break
            val next = mutableListOf<String>()
            for (batch in batches) {
                next += bulletize(batch.joinToString("\n"), participants)
            }
            check(next.sumOf { it.length } < bullets.sumOf { it.length }) {
                "Notes reduction did not shrink the facts"
            }
            bullets = next
        }
        val facts = bullets.joinToString("\n")
        val sessionNotes = llm.complete(REDUCE_SYSTEM, reducePrompt(facts, participants))
        val playerNotes = LinkedHashMap<String, String>()
        for (participant in participants) {
            playerNotes[participant] = llm.complete(PLAYER_SYSTEM, playerPrompt(participant, facts))
        }
        return Result(sessionNotes, playerNotes)
    }

    private suspend fun bulletize(text: String, participants: List<String>): List<String> {
        val raw = llm.complete(MAP_SYSTEM, mapPrompt(text, participants))
        return raw.lines().map { it.trim() }.filter { it.isNotEmpty() && it != "-" }
    }

    companion object {
        const val CHUNK_CHARS_LOCAL = 3000
        const val CHUNK_CHARS_CLOUD = 60000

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

        private fun mapPrompt(text: String, participants: List<String>) =
            "Participants (Player: Character):\n${participantsBlock(participants)}\n\n" +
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

/**
 * Split [text] into chunks of at most [maxChars] characters, preferring paragraph
 * boundaries, then line boundaries, then hard splits. Pure — unit tested.
 */
fun chunkTranscript(text: String, maxChars: Int): List<String> {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return emptyList()
    if (trimmed.length <= maxChars) return listOf(trimmed)
    val chunks = mutableListOf<String>()
    val current = StringBuilder()
    fun flush() {
        if (current.isNotBlank()) {
            chunks.add(current.toString().trim())
            current.setLength(0)
        }
    }
    for (paragraph in trimmed.split(Regex("\n\\s*\n"))) {
        if (paragraph.length > maxChars) {
            flush()
            val lineChunk = StringBuilder()
            fun flushLine() {
                if (lineChunk.isNotBlank()) {
                    chunks.add(lineChunk.toString().trim())
                    lineChunk.setLength(0)
                }
            }
            for (line in paragraph.split('\n')) {
                if (line.length > maxChars) {
                    flushLine()
                    var rest = line
                    while (rest.length > maxChars) {
                        chunks.add(rest.substring(0, maxChars))
                        rest = rest.substring(maxChars)
                    }
                    if (rest.isNotEmpty()) lineChunk.append(rest).append('\n')
                    continue
                }
                if (lineChunk.length + line.length + 1 > maxChars) flushLine()
                lineChunk.append(line).append('\n')
            }
            flushLine()
            continue
        }
        if (current.length + paragraph.length + 2 > maxChars) flush()
        current.append(paragraph).append("\n\n")
    }
    flush()
    return chunks.filter { it.isNotBlank() }
}

/**
 * Greedily pack [items] into batches whose joined length (newline-separated) stays
 * within [maxChars]. An item larger than [maxChars] ends up alone in its own batch.
 * Pure — unit tested.
 */
fun reduceBatches(items: List<String>, maxChars: Int): List<List<String>> {
    if (items.isEmpty()) return emptyList()
    val batches = mutableListOf<MutableList<String>>()
    var current = mutableListOf<String>()
    var currentLen = 0
    for (item in items) {
        var added = item.length
        if (current.isNotEmpty()) {
            added += 1 // newline separator
            if (currentLen + added > maxChars) {
                batches.add(current)
                current = mutableListOf()
                currentLen = 0
                added = item.length
            }
        }
        current.add(item)
        currentLen += added
    }
    if (current.isNotEmpty()) batches.add(current)
    return batches
}
