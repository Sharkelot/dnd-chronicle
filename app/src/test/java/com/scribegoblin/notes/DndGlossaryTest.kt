package com.scribegoblin.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DndGlossaryTest {
    private val glossary = DndGlossary(listOf(
        GlossaryTerm("initiative", listOf("initiative roll"), "mechanic"),
        GlossaryTerm("fireball", emptyList(), "spell"),
        GlossaryTerm("long rest", emptyList(), "mechanic"),
    ))

    @Test
    fun digestPrioritizesTranscriptMatchesAndAliases() {
        val digest = glossary.digest("The initiate of combat starts, then fireball", 200)
        assertTrue(digest.startsWith("initiative (mechanic)"))
        assertTrue(digest.contains("fireball (spell)"))
        assertTrue(digest.toByteArray().size <= 200)
    }

    @Test
    fun tightBudgetDropsDigestWithoutFailing() {
        assertEquals("", glossary.digest("initiative fireball", 0))
    }

    @Test
    fun aliasesAreMatchedAndCanBeSuggested() {
        val aliasGlossary = DndGlossary(listOf(GlossaryTerm("initiative", listOf("init"), "mechanic")))
        assertTrue(aliasGlossary.digest("Roll init now", 100).contains("initiative"))
        assertEquals("initiative", aliasGlossary.suggestions("We rolled init").single().term)
    }

    @Test
    fun suggestionsKeepRawTextAndOfferInitiativeCorrection() {
        val suggestion = glossary.suggestions("They rolled initiate of, then cast fireball").first()
        assertEquals("initiate of", suggestion.recognized)
        assertEquals("initiative", suggestion.term)
        assertFalse(glossary.suggestions("they planned a long day").any { it.term == "long rest" })
    }
}
