package me.rerere.fawntavern.data.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptCacheKeyPolicyTest {

    @Test
    fun `openai and openrouter accept the cache key`() {
        assertTrue(PromptCacheKeyPolicy.supportsKey("https://api.openai.com/v1"))
        assertTrue(PromptCacheKeyPolicy.supportsKey("https://openrouter.ai/api/v1"))
        assertTrue(PromptCacheKeyPolicy.supportsKey("https://api.deepseek.com"))
    }

    @Test
    fun `unknown gateways are refused so the request is not rejected`() {
        assertTrue(!PromptCacheKeyPolicy.supportsKey("https://api.moonshot.cn/v1"))
        assertTrue(!PromptCacheKeyPolicy.supportsKey(""))
        assertTrue(!PromptCacheKeyPolicy.supportsKey("not a url"))
    }

    @Test
    fun `a session id produces a stable key`() {
        val a = PromptCacheKeyPolicy.keyFor("https://api.openai.com/v1", "session-1")
        val b = PromptCacheKeyPolicy.keyFor("https://api.openai.com/v1", "session-1")
        assertEquals(a, b)
        assertEquals("ft-session-1", a)
    }

    @Test
    fun `different sessions get different keys`() {
        val a = PromptCacheKeyPolicy.keyFor("https://api.openai.com/v1", "session-1")
        val b = PromptCacheKeyPolicy.keyFor("https://api.openai.com/v1", "session-2")
        assertTrue(a != b)
    }

    @Test
    fun `no key without a session or on unsupported hosts`() {
        assertNull(PromptCacheKeyPolicy.keyFor("https://api.openai.com/v1", ""))
        assertNull(PromptCacheKeyPolicy.keyFor("https://api.moonshot.cn/v1", "session-1"))
    }
}
