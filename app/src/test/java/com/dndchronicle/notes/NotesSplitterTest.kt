package com.dndchronicle.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotesSplitterTest {

    @Test
    fun chunkingAndReduceBatchingStayWithinLimits() {
        // Short input passes through as a single trimmed chunk.
        assertEquals(listOf("hello"), chunkTranscript("  hello  ", 100))
        assertEquals(emptyList<String>(), chunkTranscript("   ", 100))

        // Long multi-paragraph input: every chunk within the limit, content preserved.
        val paragraphs = (1..50).joinToString("\n\n") { "Paragraph $it. " + "x".repeat(200) }
        val chunks = chunkTranscript(paragraphs, 1000)
        assertTrue(chunks.size > 1)
        chunks.forEach { assertTrue("chunk too long: ${it.length}", it.length <= 1000) }
        assertTrue(chunks.joinToString(" ").contains("Paragraph 42."))

        // A single oversized line is hard-split without losing characters.
        val huge = "y".repeat(2500)
        val hard = chunkTranscript(huge, 1000)
        assertTrue(hard.all { it.length <= 1000 })
        assertEquals(2500, hard.joinToString("").length)

        // reduceBatches packs greedily within the limit and keeps every item.
        val items = listOf("a".repeat(10), "b".repeat(10), "c".repeat(10), "d".repeat(5))
        val batches = reduceBatches(items, 25)
        assertEquals(4, batches.flatten().size)
        batches.forEach { assertTrue(it.joinToString("\n").length <= 25) }

        // An oversized item ends up alone in its own batch.
        val big = "x".repeat(100)
        val withBig = reduceBatches(listOf(big, "y"), 50)
        assertEquals(listOf(listOf(big)), withBig.take(1))
    }
}