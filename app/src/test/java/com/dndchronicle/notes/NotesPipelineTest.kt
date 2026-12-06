package com.dndchronicle.notes

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

class NotesPipelineTest {
    @Test
    fun reductionThatDoesNotShrinkFailsInsteadOfLooping() = runBlocking {
        val llm = object : LlmClient {
            override suspend fun complete(system: String, prompt: String): String =
                "- " + "fact".repeat(20)
        }
        val result = runCatching {
            NotesPipeline(llm, maxInputChars = 50, chunkChars = 20)
                .generate("word ".repeat(20), emptyList())
        }
        assertTrue(result.exceptionOrNull() is IllegalStateException)
    }
}
