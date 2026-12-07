package com.scribegoblin.knowledge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GlossaryAssetTest {
    @Test
    fun assetEntriesFollowTheKnowledgePackContract() {
        val file = File("src/main/assets/knowledge/dnd-glossary-v1.json")
        val pack = Json.parseToJsonElement(file.readText()).jsonObject
        val entries = pack.getValue("entries").jsonArray
        assertTrue(pack.getValue("pack_version").jsonPrimitive.content == "1.1.0")
        val categories = setOf("mechanic", "condition", "creature_type", "monster", "plane", "spell", "class", "item", "other", "proper_noun")
        val subtypes = setOf("deity", "character", "place", "faction", "setting")
        assertTrue(pack.getValue("license_notice").jsonPrimitive.content.contains("Creative Commons Attribution 4.0"))
        assertTrue(entries.isNotEmpty())
        for (item in entries) {
            val entry = item.jsonObject
            val category = entry.getValue("category").jsonPrimitive.content
            val definition = entry.getValue("short_def").jsonPrimitive.content
            assertTrue(category in categories)
            assertTrue(definition.length <= 120)
            assertTrue(entry.getValue("source").jsonPrimitive.content in setOf("SRD 5.2", "original"))
            assertTrue(!definition.matches(Regex("(?i)[a-z_ ]+ term")))
            if (definition.isNotEmpty()) assertTrue(entry.getValue("def_source").jsonPrimitive.content == "original")
            if (category in setOf("mechanic", "condition", "creature_type", "plane", "class", "item", "other")) {
                assertTrue(definition.isNotEmpty())
                assertTrue(entry.getValue("source").jsonPrimitive.content == "SRD 5.2")
                assertTrue(entry.getValue("def_source").jsonPrimitive.content == "original")
            }
            if (category in setOf("spell", "monster")) assertTrue(definition.isEmpty())
            if (category == "proper_noun") {
                assertTrue(entry.getValue("subtype").jsonPrimitive.content in subtypes)
                assertTrue(definition.isEmpty() || definition == "a ${entry.getValue("subtype").jsonPrimitive.content} name")
            }
        }
    }
}
