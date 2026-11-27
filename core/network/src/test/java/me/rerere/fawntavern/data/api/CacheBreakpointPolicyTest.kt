package me.rerere.fawntavern.data.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONArray
import org.json.JSONObject

/**
 * 断点策略测试：移植自 AndroidHarness 的 AnthropicCacheBreakpointsTest（滚动标记 + 首 user 锚），
 * 并补上 cicatavern 的做法（system 断点 + cacheHead 前缀切分）。
 */
class CacheBreakpointPolicyTest {

    private fun user(text: String) = JSONObject().put("role", "user").put("content", text)

    private fun assistantWithThinking() = JSONObject()
        .put("role", "assistant")
        .put(
            "content",
            JSONArray()
                .put(JSONObject().put("type", "thinking").put("thinking", "hmm"))
                .put(JSONObject().put("type", "text").put("text", "let me check"))
                .put(JSONObject().put("type", "redacted_thinking").put("data", "xxx")),
        )

    @Test
    fun `rolling breakpoint lands on last and anchor on first user`() {
        val messages = listOf(
            user("first user turn"),
            assistantWithThinking(),
            JSONObject().put("role", "user")
                .put("content", JSONArray().put(JSONObject().put("type", "tool_result").put("tool_use_id", "t1").put("content", "ok"))),
            JSONObject().put("role", "user").put("content", "second user turn"),
        )
        val marked = CacheBreakpointPolicy.apply(messages)
        assertEquals(4, marked.size)
        assertEquals("exactly two marked messages", 2, marked.count(CacheBreakpointPolicy::hasBreakpoint))
        assertTrue(marked[0].hasCache())
        assertFalse(marked[1].hasCache())
        assertFalse(marked[2].hasCache())
        assertTrue(marked[3].hasCache())
        // 一条消息至多一个断点（Anthropic 上限 4 个/请求）
        assertTrue(marked.all { CacheBreakpointPolicy.countBreakpoints(it) <= 1 })
    }

    @Test
    fun `prefix is byte stable when one message is appended`() {
        val base = listOf(
            user("hi"),
            JSONObject().put("role", "assistant").put("content", "reply"),
            JSONObject().put("role", "user").put("content", "third"),
        )
        val turn1 = CacheBreakpointPolicy.apply(base)
        assertTrue("turn1: last message carries the rolling breakpoint", turn1[2].hasCache())

        val turn2 = CacheBreakpointPolicy.apply(base + user("next turn"))
        // 旧末条本轮退化成无标记，且内容一字节未改（cache_control 不属于被缓存的前缀）
        assertEquals(base[2].toString(), turn2[2].toString())
        assertFalse(turn2[2].hasCache())
        assertTrue(turn2[3].hasCache())
        assertEquals(2, turn2.count(CacheBreakpointPolicy::hasBreakpoint))
    }

    @Test
    fun `single message conversation gets exactly one breakpoint`() {
        val marked = CacheBreakpointPolicy.apply(listOf(user("hello")))
        assertEquals(1, marked.count(CacheBreakpointPolicy::hasBreakpoint))
        assertTrue(marked[0].hasCache())
    }

    @Test
    fun `empty conversation is a no op`() {
        assertTrue(CacheBreakpointPolicy.apply(emptyList()).isEmpty())
    }

    @Test
    fun `string content is promoted to a text block`() {
        val marked = CacheBreakpointPolicy.apply(listOf(user("plain string content")))
        val content = marked[0].get("content")
        assertTrue(content is JSONArray)
        val block = (content as JSONArray).getJSONObject(0)
        assertEquals("text", block.getString("type"))
        assertEquals("plain string content", block.getString("text"))
        assertNotNull(block.optJSONObject("cache_control"))
    }

    @Test
    fun `thinking and redacted thinking blocks are never marked`() {
        val marked = CacheBreakpointPolicy.withCacheBreakpoint(assistantWithThinking())
        val blocks = marked.getJSONArray("content")
        assertNull(blocks.getJSONObject(0).optJSONObject("cache_control"))
        assertNotNull(blocks.getJSONObject(1).optJSONObject("cache_control"))
        assertNull(blocks.getJSONObject(2).optJSONObject("cache_control"))
    }

    @Test
    fun `assistant tool use trailing block can carry the breakpoint`() {
        val message = JSONObject()
            .put("role", "assistant")
            .put(
                "content",
                JSONArray()
                    .put(JSONObject().put("type", "text").put("text", "let me check"))
                    .put(JSONObject().put("type", "tool_use").put("id", "t1").put("name", "read_file")),
            )
        val marked = CacheBreakpointPolicy.withCacheBreakpoint(message)
        val blocks = marked.getJSONArray("content")
        assertNull(blocks.getJSONObject(0).optJSONObject("cache_control"))
        assertNotNull(blocks.getJSONObject(1).optJSONObject("cache_control"))
    }

    @Test
    fun `cache head splits long text into a marked prefix and a fresh tail`() {
        val long = "x".repeat(CacheBreakpointPolicy.CACHE_HEAD_MIN_CHARS + 500)
        val message = JSONObject()
            .put("role", "user")
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", long)))
        val marked = CacheBreakpointPolicy.withCacheHead(message)
        val blocks = marked.getJSONArray("content")
        assertEquals(2, blocks.length())
        assertEquals(CacheBreakpointPolicy.CACHE_HEAD_MIN_CHARS, blocks.getJSONObject(0).getString("text").length)
        assertNotNull(blocks.getJSONObject(0).optJSONObject("cache_control"))
        assertNull(blocks.getJSONObject(1).optJSONObject("cache_control"))
        assertEquals(500, blocks.getJSONObject(1).getString("text").length)
    }

    @Test
    fun `short messages are not split by cache head`() {
        val message = JSONObject()
            .put("role", "user")
            .put("content", JSONArray().put(JSONObject().put("type", "text").put("text", "short")))
        val marked = CacheBreakpointPolicy.withCacheHead(message)
        assertEquals(1, marked.getJSONArray("content").length())
    }

    @Test
    fun `system breakpoint is added once and not duplicated`() {
        val ttl = CacheBreakpointPolicy.Ttl.FIVE_MINUTES
        val first = CacheBreakpointPolicy.withSystemBreakpoint("You are helpful.", present = true, ttl = ttl)
        assertTrue(first is JSONArray)
        val array = first as JSONArray
        assertNotNull(array.getJSONObject(0).optJSONObject("cache_control"))
        val again = CacheBreakpointPolicy.withSystemBreakpoint(array, present = true, ttl = ttl)
        assertEquals(1, CacheBreakpointPolicy.countBreakpoints(JSONObject().put("content", again as JSONArray)))
    }

    @Test
    fun `blank system is untouched`() {
        val result = CacheBreakpointPolicy.withSystemBreakpoint("  ", present = true)
        assertEquals("  ", result)
    }

    @Test
    fun `one hour ttl is written when requested`() {
        val marked = CacheBreakpointPolicy.apply(listOf(user("hi")), ttl = CacheBreakpointPolicy.Ttl.ONE_HOUR)
        val block = (marked[0].get("content") as JSONArray).getJSONObject(0)
        assertEquals("1h", block.getJSONObject("cache_control").getString("ttl"))
    }

    @Test
    fun `five minute ttl has no explicit ttl field`() {
        val marked = CacheBreakpointPolicy.apply(listOf(user("hi")), ttl = CacheBreakpointPolicy.Ttl.FIVE_MINUTES)
        val block = (marked[0].get("content") as JSONArray).getJSONObject(0)
        assertFalse(block.getJSONObject("cache_control").has("ttl"))
    }

    @Test
    fun `source messages are not mutated`() {
        val source = user("immutable")
        val before = source.toString()
        CacheBreakpointPolicy.apply(listOf(source))
        assertEquals(before, source.toString())
    }

    private fun JSONObject.hasCache(): Boolean = CacheBreakpointPolicy.hasBreakpoint(this)
}
