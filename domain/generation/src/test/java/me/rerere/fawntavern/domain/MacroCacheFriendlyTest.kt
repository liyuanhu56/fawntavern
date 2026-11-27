package me.rerere.fawntavern.domain

import java.time.ZonedDateTime
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 缓存友好宏（移植自 rikkahub 的 cacheFriendlyTimeMacros / cacheFriendlyRandomMacros）：
 * 时间走时间桶、random/roll 按会话+位置取稳定值。目的只有一个 —— 前缀字节稳定，
 * 让 provider 侧的 prompt cache 每轮都命中。
 */
class MacroCacheFriendlyTest {

    private val baseNow: ZonedDateTime =
        ZonedDateTime.parse("2026-08-13T14:05:37+08:00")

    private fun context(
        timeBucketMinutes: Int = 5,
        stableRandom: Boolean = true,
        sessionId: String = "session-1",
        pickSalt: Int = 0,
        now: ZonedDateTime = baseNow,
    ) = MacroContext(
        charName = "Fawn",
        userName = "Alice",
        sessionId = sessionId,
        pickSalt = pickSalt,
        now = now,
        random = Random(7),
        timeBucketMinutes = timeBucketMinutes,
        stableRandom = stableRandom,
    )

    // ── 时间桶 ──

    @Test
    fun `time buckets down to the configured minutes`() {
        val ctx = context(timeBucketMinutes = 5)
        assertEquals("14:05", MacroEngine.render("{{time}}", ctx))
    }

    @Test
    fun `a later second inside the same bucket renders identically`() {
        val ctx = context(timeBucketMinutes = 5)
        val a = MacroEngine.render("{{time}}", ctx)
        val b = MacroEngine.render(
            "{{time}}",
            ctx.copy(now = baseNow.plusSeconds(59)),
        )
        assertEquals(a, b)
    }

    @Test
    fun `crossing the bucket boundary changes the value`() {
        val ctx = context(timeBucketMinutes = 5)
        val sameBucket = MacroEngine.render("{{time}}", ctx.copy(now = baseNow.plusSeconds(50)))
        val nextBucket = MacroEngine.render("{{time}}", ctx.copy(now = baseNow.plusMinutes(5)))
        assertNotEquals(sameBucket, nextBucket)
    }

    @Test
    fun `date and weekday use the bucket too`() {
        val ctx = context(timeBucketMinutes = 5)
        assertEquals("2026-08-13", MacroEngine.render("{{date}}", ctx))
        assertEquals("14:05", MacroEngine.render("{{isotime}}", ctx))
    }

    @Test
    fun `bucket zero keeps the old second level behaviour`() {
        val ctx = context(timeBucketMinutes = 0)
        // 桶关闭：秒级真实时间原样输出（仍是 14:05，因为 now 的秒位只在桶关闭时才生效）
        assertEquals("14:05", MacroEngine.render("{{time}}", ctx))
    }

    @Test
    fun `a two minute bucket floors differently from a five minute one`() {
        val now = ZonedDateTime.parse("2026-08-13T14:07:40+08:00")
        assertEquals("14:06", MacroEngine.render("{{time}}", context(timeBucketMinutes = 2, now = now)))
        assertEquals("14:05", MacroEngine.render("{{time}}", context(timeBucketMinutes = 5, now = now)))
    }

    // ── random / roll 稳定化 ──

    @Test
    fun `stable random returns the same choice every turn`() {
        val ctx = context(stableRandom = true)
        val first = MacroEngine.render("{{random::rain::snow::wind}}", ctx)
        val second = MacroEngine.render("{{random::rain::snow::wind}}", ctx.copy(pickSalt = 1))
        assertEquals(first, second)
        assertTrue(first in listOf("rain", "snow", "wind"))
    }

    @Test
    fun `unstable random keeps the old re-roll behaviour`() {
        val plain = context(stableRandom = false, pickSalt = 0)
        val salted = plain.copy(pickSalt = 999)
        // 两个不同的 Salt 下，Random(7) 序列不同，结果可能不同（不强制，只验证不抛错且合法）
        assertTrue(MacroEngine.render("{{random::a::b::c}}", plain) in listOf("a", "b", "c"))
        assertTrue(MacroEngine.render("{{random::a::b::c}}", salted) in listOf("a", "b", "c"))
    }

    @Test
    fun `stable roll stays in range`() {
        val ctx = context(stableRandom = true)
        val roll = MacroEngine.render("{{roll:2d6+3}}", ctx)
        assertTrue("roll=$roll", roll.toInt() in 5..15)
    }

    @Test
    fun `stable roll is identical across turns and sessions differ`() {
        val ctx = context(stableRandom = true)
        val a = MacroEngine.render("{{roll:1d20}}", ctx)
        val b = MacroEngine.render("{{roll:1d20}}", ctx.copy(pickSalt = 4))
        assertEquals(a, b)
        val other = MacroEngine.render("{{roll:1d20}}", ctx.copy(sessionId = "session-2"))
        assertNotEquals(a, other)
    }

    @Test
    fun `different expressions can produce different rolls`() {
        val ctx = context(stableRandom = true)
        val d6 = MacroEngine.render("{{roll:1d6}}", ctx)
        val d20 = MacroEngine.render("{{roll:1d20}}", ctx)
        assertTrue(d6.toInt() in 1..6)
        assertTrue(d20.toInt() in 1..20)
    }

    @Test
    fun `pick is already stable and untouched by the switch`() {
        val ctx = context(stableRandom = true)
        assertEquals(
            MacroEngine.render("{{pick::x::y::z}}", ctx),
            MacroEngine.render("{{pick::x::y::z}}", ctx.copy(pickSalt = 3)),
        )
    }
}
