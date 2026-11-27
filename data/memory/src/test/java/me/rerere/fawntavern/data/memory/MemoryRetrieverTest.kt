package me.rerere.fawntavern.data.memory

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.runBlocking

class MemoryRetrieverTest {

    private val now = 1_700_000_000_000L

    private fun record(
        id: Long,
        content: String,
        type: MemoryType = MemoryType.FACT,
        createdAgoMs: Long = 0L,
        pinned: Boolean = false,
        charKey: String = "",
        embedding: List<Float> = emptyList(),
    ) = MemoryRecord(
        id = id,
        type = type,
        content = content,
        charKey = charKey,
        pinned = pinned,
        createdAt = now - createdAgoMs,
        embedding = embedding,
    )

    private val settings = MemorySettings(ragLimit = 3, similarityThreshold = 0.2f, episodicHalfLifeDays = 14f)

    @Test
    fun `lexical hit is recalled and ordered first`() = runBlocking {
        val retriever = MemoryRetriever()
        val records = listOf(
            record(1L, "用户喜欢喝冰美式，不加糖", charKey = "cardA"),
            record(2L, "主角的佩剑叫断水", charKey = "cardA"),
        )
        val hits = retriever.retrieve("冰美式", records, settings, "cardA", now)
        assertTrue(hits.isNotEmpty())
        assertEquals(1L, hits.first().record.id)
    }

    @Test
    fun `unrelated memory is filtered by threshold`() = runBlocking {
        val retriever = MemoryRetriever()
        val records = listOf(record(1L, "房间里有一只橘猫在睡觉"))
        val hits = retriever.retrieve("杭州明天限行吗", records, settings, "", now)
        assertTrue(hits.isEmpty())
    }

    @Test
    fun `pinned memory always survives`() = runBlocking {
        val retriever = MemoryRetriever()
        val records = listOf(
            record(1L, "房间角落有一盏落地灯", pinned = true),
            record(2L, "用户的名字叫做阿明"),
        )
        val hits = retriever.retrieve("阿明", records, settings, "", now)
        assertTrue(hits.any { it.record.id == 1L })
    }

    @Test
    fun `pinned come first in deterministic order`() = runBlocking {
        val retriever = MemoryRetriever()
        val records = listOf(
            record(1L, "设定：这是个海边小镇"),
            record(2L, "设定：镇上有间旧书店", pinned = true),
        )
        val hits = retriever.retrieve("海边小镇", records, settings, "", now)
        assertEquals(2L, hits.first().record.id)
    }

    @Test
    fun `episodic decay pushes older events down`() = runBlocking {
        val retriever = MemoryRetriever()
        val records = listOf(
            record(1L, "上周一起去了海边", type = MemoryType.EPISODIC, createdAgoMs = 30L * 86_400_000L),
            record(2L, "昨天一起去了海边", type = MemoryType.EPISODIC, createdAgoMs = 1L * 86_400_000L),
        )
        val hits = retriever.retrieve("海边", records, settings, "", now)
        assertTrue(hits.size == 2)
        assertEquals(2L, hits.first().record.id)
        assertTrue(hits.first().decay > hits.last().decay)
    }

    @Test
    fun `rag limit caps the injected count`() = runBlocking {
        val retriever = MemoryRetriever()
        val records = (1..10).map { record(it.toLong(), "第 $it 号记忆：海边小镇的传说") }
        val hits = retriever.retrieve("海边小镇", records, settings, "", now)
        assertTrue(hits.size <= settings.ragLimit)
    }

    @Test
    fun `token budget truncates tail entries`() = runBlocking {
        val retriever = MemoryRetriever()
        val records = (1..6).map {
            record(it.toLong(), "海边小镇的第 $it 个故事，" + "内容".repeat(30))
        }
        val tight = settings.copy(tokenBudget = 60)
        val hits = retriever.retrieve("海边小镇", records, tight, "", now)
        val used = hits.sumOf { VectorMath.estimateTokens(it.record.content) }
        assertTrue("budget should cap the injected tokens", used <= 60 + 60)
        assertTrue(hits.isNotEmpty())
        assertTrue(hits.size < records.size)
    }

    @Test
    fun `char scope isolates other characters`() = runBlocking {
        val retriever = MemoryRetriever()
        val records = listOf(
            record(1L, "她习惯在夜里喝一杯热牛奶", charKey = "cardA"),
            record(2L, "他习惯在夜里喝一杯热牛奶", charKey = "cardB"),
        )
        val hits = retriever.retrieve("夜里 热牛奶", records, settings, "cardA", now)
        assertTrue(hits.none { it.record.charKey == "cardB" })
    }

    @Test
    fun `format header is stable and fixed`() = runBlocking {
        val retriever = MemoryRetriever()
        val records = listOf(
            record(1L, "用户怕黑", type = MemoryType.FACT),
            record(2L, "上周去过一次游乐园", type = MemoryType.EPISODIC),
        )
        val hits = retriever.retrieve("怕黑", records, settings, "", now)
        val block = retriever.format(hits)
        // 头部固定不变（前缀字节稳定），条目列表随后
        assertFalse(block.isEmpty())
        val first = block.lines().first()
        val other = retriever.format(
            retriever.retrieve("游乐园", records, settings, "", now)
        )
        assertEquals(first, other.lines().first())
        assertTrue(block.contains("- [事实] 用户怕黑"))
        assertTrue(block.startsWith("以下是检索到的长期记忆（未经请求不会主动改变设定）："))
    }

    @Test
    fun `empty recall renders nothing`() {
        assertEquals("", MemoryRetriever().format(emptyList()))
    }
}
