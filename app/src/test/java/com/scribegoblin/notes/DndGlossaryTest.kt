package com.scribegoblin.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DndGlossaryTest {
    private val glossary = DndGlossary(listOf(
        GlossaryTerm("initiative", listOf("initiative roll"), "mechanic", "the order that determines when participants act"),
        GlossaryTerm("fireball", emptyList(), "spell"),
        GlossaryTerm("long rest", emptyList(), "mechanic", "an extended period of rest"),
    ))

    @Test
    fun digestPrioritizesTranscriptMatchesAndAliases() {
        val digest = glossary.digest("The initiate of combat starts, then fireball", 200)
        assertTrue(digest.startsWith("initiative: the order that determines when participants act"))
        assertTrue(digest.contains("fireball"))
        assertTrue(digest.toByteArray().size <= 200)
    }

    @Test
    fun tightBudgetDropsDigestWithoutFailing() {
        assertEquals("", glossary.digest("initiative fireball", 0))
        assertEquals("", glossary.digest("initiative fireball", 5))
    }

    @Test
    fun presentDefinitionsPrecedeBareTermsAndGeneralDefinitions() {
        val ordered = DndGlossary(listOf(
            GlossaryTerm("spell name", emptyList(), "spell"),
            GlossaryTerm("healing", emptyList(), "mechanic", "restoring lost health"),
            GlossaryTerm("campaign", emptyList(), "other", "a linked series of sessions"),
            GlossaryTerm("blinded", emptyList(), "condition", "unable to see"),
            GlossaryTerm("initiative", emptyList(), "mechanic", "turn order"),
        )).digest("blinded, initiative, campaign, spell name", 500)
        assertTrue(ordered.startsWith("blinded: unable to see, initiative: turn order, campaign: a linked series of sessions, spell name"))
        assertTrue(ordered.endsWith("healing: restoring lost health"))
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
