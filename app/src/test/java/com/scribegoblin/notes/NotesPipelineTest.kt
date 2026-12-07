package com.scribegoblin.notes

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

class NotesPipelineTest {
    @Test
    fun factsLeftAfterBoundedReductionAreAppendedVerbatim() = runBlocking {
        val llm = object : LlmClient {
            override suspend fun complete(system: String, prompt: String): String = "- " + "fact".repeat(20)
        }
        val result = NotesPipeline(llm, maxInputBytes = 600, chunkBytes = 20)
            .generate("word ".repeat(500), emptyList())
        assertTrue(result.sessionNotes.contains("## Additional details (not condensed)"))
        assertTrue(result.sessionNotes.contains("- " + "fact".repeat(20)))
    }

    @Test
    fun completeLocalPromptsFitWithLongParticipantsAndOversizedBullet() = runBlocking {
        val participants = (1..75).map { "Player$it: " + "Character".repeat(6) }
        val prompts = mutableListOf<String>()
        val oversized = "- " + "界".repeat(5000)
        val llm = object : LlmClient {
            override suspend fun complete(system: String, prompt: String): String {
                prompts += "$system\n\n$prompt"
                return if (prompt.contains("Session excerpt:")) oversized else "- summarized"
            }
        }
        val glossary = DndGlossary(listOf(
            GlossaryTerm("initiative", listOf("initiative roll"), "mechanic", "the order that determines who acts first"),
            GlossaryTerm("fireball", emptyList(), "spell"),
        ))
        NotesPipeline(llm, maxInputBytes = 7000, chunkBytes = 3000, glossary = glossary)
            .generate("A short session.", participants)
        assertTrue(prompts.isNotEmpty())
        assertTrue("prompt exceeds local cap", prompts.all { it.toByteArray(Charsets.UTF_8).size <= 7000 })
        assertTrue(prompts.first().contains("D&D glossary hints (vocabulary only):"))
        assertTrue(prompts.first().contains("initiative: the order that determines who acts first"))
    }
}
