package me.rerere.fawntavern.data.memory

import kotlin.math.pow
import kotlin.math.roundToLong

/**
 * 记忆检索：词法（CJK 二元组 + BM25）与语义（余弦，可选）双通道混合，EPISODIC 带时间衰减。
 *
 * 设计取舍（对齐 kairos 的尾向量召回链 + rikkahub 的语义记忆，但去掉倒排/重排两个重型件）：
 * - 候选集由 SQL 侧按「钉住优先 + 时间倒序」取出（上限 [MAX_CANDIDATES]），排序在内存完成。
 *   候选量级只有数百~数千条，内存打分足够快，且省掉 FTS 表与 contentEntity 同步的坑。
 * - 语义通道默认关闭：未配置 embedding 时只走词法，**零额外费用**。
 * - 输出确定有序（钉住 → 得分 → 时间 → id），同一输入必然同一输出 —— 这是缓存命中率的前提。
 */
class MemoryRetriever(
    private val embeddingProvider: EmbeddingProvider? = null,
) {
    companion object {
        const val MAX_CANDIDATES = 2_000
    }

    suspend fun retrieve(
        query: String,
        records: List<MemoryRecord>,
        settings: MemorySettings,
        charKey: String = "",
        now: Long = System.currentTimeMillis(),
    ): List<MemoryHit> {
        if (records.isEmpty()) return emptyList()
        val queryTerms = CjkTokenizer.queryTerms(query)
        val scoped = records.filter { settings.charScoped.not() || it.charKey.isEmpty() || it.charKey == charKey }
        if (scoped.isEmpty()) return emptyList()

        // ── 通道 1：词法 ──
        val docCounts = scoped.map { CjkTokenizer.termCounts(it.content) }
        val lexicalRaw = LexicalScorer.score(queryTerms, docCounts)
        val lexical = LexicalScorer.normalize(lexicalRaw)

        // ── 通道 2：语义（可选） ──
        var vector = DoubleArray(scoped.size)
        val provider = if (settings.embeddingEnabled) embeddingProvider else null
        if (provider != null && queryTerms.isNotEmpty()) {
            val qv = runCatching { provider.embed(listOf(query)).firstOrNull() }.getOrNull()
            if (qv != null && qv.isNotEmpty()) {
                vector = DoubleArray(scoped.size) { VectorMath.cosine(qv, scoped[it].embedding).coerceAtLeast(0.0) }
            }
        }

        val halfLifeDays = settings.episodicHalfLifeDays.coerceAtLeast(1f)
        val hits = ArrayList<MemoryHit>(scoped.size)
        for (i in scoped.indices) {
            val record = scoped[i]
            val decay = if (record.type == MemoryType.EPISODIC) {
                val ageDays = ((now - record.createdAt).coerceAtLeast(0L)) / 86_400_000.0
                (0.5 + 0.5 * 2.0.pow(-ageDays / halfLifeDays)).coerceIn(0.0, 1.0)
            } else {
                1.0
            }
            val base = maxOf(lexical[i], vector[i])
            val score = if (record.pinned) maxOf(base, 1.0) else base * decay
            hits += MemoryHit(
                record = record,
                score = score,
                lexical = lexical[i],
                vector = vector[i],
                decay = decay,
            )
        }
        if (hits.isEmpty()) return emptyList()
        val max = hits.maxOf { it.score }
        if (max <= 0.0) return emptyList()

        val threshold = settings.similarityThreshold.toDouble()
        val surviving = hits.filter { it.record.pinned || it.score >= threshold }
        if (surviving.isEmpty()) return emptyList()

        val ordered = surviving.sortedWith(
            compareByDescending<MemoryHit> { it.record.pinned }
                .thenByDescending { it.score }
                .thenByDescending { it.record.createdAt }
                .thenByDescending { it.record.id }
        )
        val limited = ordered.take(settings.ragLimit.coerceIn(1, 20))
        val budgeted = applyTokenBudget(limited, settings.tokenBudget)
        return budgeted
    }

    private fun applyTokenBudget(hits: List<MemoryHit>, budget: Int): List<MemoryHit> {
        var used = 0
        return hits.takeWhile { hit ->
            val cost = VectorMath.estimateTokens(hit.record.content)
            if (used + cost > budget && used > 0) false else { used += cost; true }
        }
    }

    /** 命中条目渲染为注入文本。头部固定不变（前缀字节稳定），只有条目列表随召回结果变化。 */
    fun format(hits: List<MemoryHit>): String {
        if (hits.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("以下是检索到的长期记忆（未经请求不会主动改变设定）：")
        for (hit in hits) {
            sb.append("\n- [")
            sb.append(if (hit.record.type == MemoryType.FACT) "事实" else "情节")
            sb.append("] ")
            sb.append(hit.record.content.trim())
        }
        return sb.toString()
    }

    /** 供日志/UI 的单行摘要。 */
    fun debugLine(hits: List<MemoryHit>): String =
        hits.joinToString(" | ") { h ->
            "#${h.record.id}(${h.record.type.name},lex=${fmt(h.lexical)},vec=${fmt(h.vector)},dec=${fmt(h.decay)})"
        }

    private fun fmt(value: Double): String = ((value * 1000).roundToLong() / 1000.0).toString()
}
