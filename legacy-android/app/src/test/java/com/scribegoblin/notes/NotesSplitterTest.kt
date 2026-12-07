package com.scribegoblin.notes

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

    @Test
    fun multiByteTextIsChunkedOnByteBoundariesWithoutSplittingCodePoints() {
        // Each '日' is 3 UTF-8 bytes: a 100-byte chunk holds at most 33 of them.
        val text = "日".repeat(100)
        val chunks = chunkTranscript(text, 100)
        assertTrue(chunks.size > 1)
        chunks.forEach {
            assertTrue("chunk over byte cap: ${it.toByteArray(Charsets.UTF_8).size}", it.toByteArray(Charsets.UTF_8).size <= 100)
        }
        // Hard splits keep every code point: reassembly is lossless.
        assertEquals(text, chunks.joinToString(""))
        assertEquals(300, chunks.joinToString("").toByteArray(Charsets.UTF_8).size)

        // Mixed ASCII + multi-byte paragraph splitting also stays within the byte cap.
        val mixed = (1..30).joinToString("\n\n") { "Session $it: 日本語のテキスト " + "x".repeat(50) }
        val mixedChunks = chunkTranscript(mixed, 200)
        assertTrue(mixedChunks.size > 1)
        mixedChunks.forEach { assertTrue(it.toByteArray(Charsets.UTF_8).size <= 200) }
    }
}