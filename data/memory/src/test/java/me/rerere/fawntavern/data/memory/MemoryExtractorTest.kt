package me.rerere.fawntavern.data.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryExtractorTest {

    @Test
    fun `parses standard json envelope`() {
        val raw = """
            ```json
            {"memories":[
               {"type":"FACT","content":"用户对花生过敏"},
               {"type":"EPISODIC","content":"上周约定周末去爬山"}
            ]}
            ```
        """.trimIndent()
        val items = MemoryExtractor.parse(raw)
        assertEquals(2, items.size)
        assertEquals(MemoryType.FACT, items[0].type)
        assertEquals(MemoryType.EPISODIC, items[1].type)
        assertEquals("用户对花生过敏", items[0].content)
    }

    @Test
    fun `parses bare array without fences`() {
        val items = MemoryExtractor.parse(
            """[{"type":"fact","content":"她住在杭州"},{"type":"EPISODIC","content":"昨天看过一场电影"}]"""
        )
        assertEquals(2, items.size)
        assertEquals(MemoryType.FACT, items[0].type)
    }

    @Test
    fun `tolerates surrounding prose`() {
        val raw = "好的，结果如下：\n{\"memories\":[{\"type\":\"FACT\",\"content\":\"主角怕水\"}]}\n以上。"
        val items = MemoryExtractor.parse(raw)
        assertEquals(1, items.size)
        assertEquals("主角怕水", items[0].content)
    }

    @Test
    fun `garbage yields nothing`() {
        assertTrue(MemoryExtractor.parse("完全不是 json").isEmpty())
        assertTrue(MemoryExtractor.parse("{ broken json").isEmpty())
        assertTrue(MemoryExtractor.parse("{}").isEmpty())
    }

    @Test
    fun `unknown type falls back to fact and blank content is dropped`() {
        val items = MemoryExtractor.parse(
            """{"memories":[{"type":"WHATEVER","content":"新设定"},{"type":"FACT","content":"   "}]}"""
        )
        assertEquals(1, items.size)
        assertEquals(MemoryType.FACT, items[0].type)
        assertEquals("新设定", items[0].content)
    }

    @Test
    fun `sanitize collapses whitespace caps length and dedups`() {
        val long = "x".repeat(20) + "\n\t" + "y".repeat(210).let { "$it\n\n extra" }
        val items = MemoryExtractor.sanitize(
            listOf(
                MemoryExtractor.Item(MemoryType.FACT, "  用户  喜欢\n下雨天  "),
                MemoryExtractor.Item(MemoryType.FACT, "用户 喜欢 下雨天"),
                MemoryExtractor.Item(MemoryType.EPISODIC, long),
                MemoryExtractor.Item(MemoryType.EPISODIC, ""),
            ),
            limit = 2,
        )
        // 第 1、2 条折叠后同为「用户 喜欢 下雨天」，distinct 只留一条；余下名额由 long 补足
        assertEquals(2, items.size)
        assertEquals("用户 喜欢 下雨天", items[0].content)
        assertEquals(MemoryType.EPISODIC, items[1].type)
        assertTrue(items[1].content.length <= 240)
    }

    @Test
    fun `system prompt mentions both types and the item limit`() {
        val prompt = MemoryExtractor.systemPrompt(5)
        assertTrue(prompt.contains("FACT"))
        assertTrue(prompt.contains("EPISODIC"))
        assertTrue(prompt.contains("at most 5 items"))
        assertTrue(prompt.contains("JSON"))
    }

    @Test
    fun `user prompt labels speakers`() {
        val prompt = MemoryExtractor.userPrompt(
            whoUser = "阿明",
            whoChar = "小雨",
            messages = listOf(
                "user" to "明天有空吗",
                "assistant" to "有的，去公园吗",
            ),
        )
        assertTrue(prompt.contains("阿明: 明天有空吗"))
        assertTrue(prompt.contains("小雨: 有的，去公园吗"))
    }

    @Test
    fun `extract json returns null when no json present`() {
        assertTrue(MemoryExtractor.parse("").isEmpty())
        assertTrue(MemoryExtractor.parse("   ").isEmpty())
    }
}
