package me.rerere.fawntavern.data.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VectorMathTest {

    @Test
    fun `round trips values within quantization error`() {
        val original = listOf(0.5f, -0.25f, 0.123456f, 1f, 0f)
        val decoded = VectorMath.decode(VectorMath.encode(original))
        assertEquals(original.size, decoded.size)
        original.zip(decoded).forEach { (a, b) ->
            assertEquals(a.toDouble(), b.toDouble(), 1e-4)
        }
    }

    @Test
    fun `blank and dirty input decode to empty`() {
        assertTrue(VectorMath.decode("").isEmpty())
        assertTrue(VectorMath.decode("   ").isEmpty())
        assertTrue(VectorMath.decode("abc,def").isEmpty())
    }

    @Test
    fun `empty list encodes to empty string`() {
        assertEquals("", VectorMath.encode(emptyList()))
    }

    @Test
    fun `cosine of identical vectors is one`() {
        val v = listOf(1f, 2f, 3f)
        assertEquals(1.0, VectorMath.cosine(v, v), 1e-6)
    }

    @Test
    fun `cosine of orthogonal vectors is zero`() {
        assertEquals(0.0, VectorMath.cosine(listOf(1f, 0f), listOf(0f, 1f)), 1e-6)
    }

    @Test
    fun `cosine is sign agnostic only through direction`() {
        val a = listOf(1f, 2f, 3f)
        val b = listOf(2f, 4f, 6f)
        assertEquals(1.0, VectorMath.cosine(a, b), 1e-6)
    }

    @Test
    fun `cosine with empty or mismatched vectors is zero`() {
        assertEquals(0.0, VectorMath.cosine(emptyList(), listOf(1f)), 1e-9)
        assertEquals(0.0, VectorMath.cosine(listOf(1f), listOf(1f, 2f)), 1e-9)
    }

    @Test
    fun `normalize yields unit norm`() {
        val norm = VectorMath.normalize(listOf(3f, 4f))
        assertEquals(1.0f, kotlin.math.sqrt(norm[0] * norm[0] + norm[1] * norm[1]), 1e-6f)
    }

    @Test
    fun `estimate tokens counts cjk and latin separately`() {
        assertEquals(0, VectorMath.estimateTokens(""))
        val cjk = VectorMath.estimateTokens("记忆记忆")
        assertEquals(4, cjk)
        assertTrue(VectorMath.estimateTokens("memory memory") > 0)
        // 纯空白/标点不算字符，估值为 0（调用方只对真实内容做预算）
        assertEquals(0, VectorMath.estimateTokens(" "))
        assertEquals(0, VectorMath.estimateTokens("，！"))
    }
}
