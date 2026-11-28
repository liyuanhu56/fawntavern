package me.rerere.fawntavern.data.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WorldBookPolicyParserTest {

    @Test
    fun `parses constant and keyword decisions`() {
        val raw = """
            ```json
            {"decisions":[
              {"book":"设定集","entry":"海边的灯塔","constant":true,"reason":"每场都提到"},
              {"book":"设定集","entry":"港口","constant":false,"keys":["港口","码头"],"reason":"只在港口场景"}
            ]}
            ```
        """.trimIndent()
        val parsed = WorldBookPolicyParser.parse(raw)
        assertEquals(2, parsed.decisions.size)
        assertTrue(parsed.decisions[0].constant)
        assertEquals("设定集", parsed.decisions[0].bookName)
        assertTrue(!parsed.decisions[1].constant)
        assertEquals(listOf("港口", "码头"), parsed.decisions[1].keys)
    }

    @Test
    fun `parses a bare array`() {
        val parsed = WorldBookPolicyParser.parse(
            """[{"book":"B","entry":"E","constant":true}]"""
        )
        assertEquals(1, parsed.decisions.size)
    }

    @Test
    fun `keyword decision without keys is dropped`() {
        val parsed = WorldBookPolicyParser.parse(
            """{"decisions":[{"book":"B","entry":"E","constant":false,"keys":[]}]}"""
        )
        assertTrue(parsed.decisions.isEmpty())
    }

    @Test
    fun `decision without a target is dropped`() {
        val parsed = WorldBookPolicyParser.parse(
            """{"decisions":[{"constant":true}]}"""
        )
        assertTrue(parsed.decisions.isEmpty())
    }

    @Test
    fun `garbage yields no decisions`() {
        assertTrue(WorldBookPolicyParser.parse("完全不是 json").decisions.isEmpty())
        assertTrue(WorldBookPolicyParser.parse("").decisions.isEmpty())
        assertTrue(WorldBookPolicyParser.parse("{ broken").decisions.isEmpty())
    }

    @Test
    fun `entry id is accepted without names`() {
        val parsed = WorldBookPolicyParser.parse(
            """{"decisions":[{"entryId":42,"constant":true}]}"""
        )
        assertEquals(1, parsed.decisions.size)
        assertEquals(42, parsed.decisions[0].entryId)
    }

    @Test
    fun `system prompt lists the current entries`() {
        val prompt = WorldBookPolicyParser.systemPrompt(
            listOf(
                WorldBookEntryBrief("设定集", "灯塔", constant = true, keys = emptyList()),
                WorldBookEntryBrief("设定集", "港口", constant = false, keys = listOf("港口")),
            )
        )
        assertTrue(prompt.contains("设定集 / 灯塔"))
        assertTrue(prompt.contains("constant"))
        assertTrue(prompt.contains("keys=港口"))
        assertTrue(prompt.contains("JSON"))
    }

    @Test
    fun `reason is capped`() {
        val parsed = WorldBookPolicyParser.parse(
            """{"decisions":[{"book":"B","entry":"E","constant":true,"reason":"${"x".repeat(500)}"}]}"""
        )
        assertTrue(parsed.decisions[0].reason.length <= 200)
    }
}
