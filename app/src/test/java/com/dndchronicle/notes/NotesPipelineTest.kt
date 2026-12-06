package com.dndchronicle.notes

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

class NotesPipelineTest {
    @Test
    fun reductionThatDoesNotShrinkTruncatesInsteadOfFailing() = runBlocking {
        // The mock always answers with the same 82-char bullet, so no reduce round shrinks.
        val prompts = mutableListOf<String>()
        val llm = object : LlmClient {
            override suspend fun complete(system: String, prompt: String): String {
                prompts += prompt
                return "- " + "fact".repeat(20)
            }
        }
        val result = NotesPipeline(llm, maxInputBytes = 50, chunkBytes = 20)
            .generate("word ".repeat(20), emptyList())
        assertTrue(result.sessionNotes.isNotBlank())
        assertTrue(result.playerNotes.isEmpty())
        // The facts handed to the final reduce stay within the byte budget.
        val factsPrompt = prompts.first { it.contains("Facts from the whole session") }
        val facts = factsPrompt
            .substringAfter("Facts from the whole session:\n")
            .substringBefore("\n\nWrite session notes")
        assertTrue("facts too long: ${facts.toByteArray(Charsets.UTF_8).size}", facts.toByteArray(Charsets.UTF_8).size <= 50)
    }
}