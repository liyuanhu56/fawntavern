package me.rerere.fawntavern.data.memory

/**
 * 词法通道打分：对候选集做一次 BM25-lite 加权（无需倒排索引，候选集只有数百~数千条）。
 *
 * - idf 在**本次候选集内**计算（N 为候选数、df 为含该词的候选数），因此结果只依赖
 *   候选快照与查询文本：同一输入必然同一输出（提示前缀稳定性的前提）。
 * - 每条得分按查询侧总权重归一化到 0..1，方便与向量余弦同量纲比较。
 */
object LexicalScorer {

    private const val B = 0.75
    private const val K1 = 1.2

    /** [queryTerms] 为 [CjkTokenizer.queryTerms] 的结果；[docCounts] 与 [docs] 同序。 */
    fun score(
        queryTerms: List<String>,
        docs: List<Map<String, Int>>,
        docLengths: IntArray? = null,
    ): DoubleArray {
        if (queryTerms.isEmpty() || docs.isEmpty()) return DoubleArray(docs.size)
        val n = docs.size
        val lengths = docLengths ?: IntArray(n) { docs[it].values.sum() }
        val avg = if (n == 0) 1.0 else lengths.average()
        val weights = queryTerms.map(CjkTokenizer::termWeight)
        val queryWeight = weights.sum().coerceAtLeast(1e-9)
        val scores = DoubleArray(n)

        queryTerms.forEachIndexed { i, term ->
            val qw = weights[i]
            var df = 0
            for (map in docs) if (map.containsKey(term)) df++
            val idf = ln(1.0 + (n - df + 0.5) / (df + 0.5))
            for (d in 0 until n) {
                val tf = docs[d][term] ?: continue
                val len = lengths[d].coerceAtLeast(1).toDouble()
                val tfSat = tf * (K1 + 1.0) / (tf + K1 * (1.0 - B + B * len / avg.coerceAtLeast(1.0)))
                scores[d] += qw * idf * tfSat
            }
        }
        for (d in scores.indices) scores[d] = scores[d] / queryWeight
        return scores
    }

    /**
     * 0..1 归一的辅助函数：把任意非负得分压到 (0, 1)。
     * 用 `s / (s + k)` 的饱和曲线，k 取候选集内最高得分的 1/4，保证相对次序且上界可控。
     */
    fun normalize(raw: DoubleArray): DoubleArray {
        if (raw.isEmpty()) return raw
        val max = raw.max()
        if (max <= 0.0) return DoubleArray(raw.size)
        val k = max / 4.0
        return DoubleArray(raw.size) { raw[it] / (raw[it] + k) }
    }

    private fun ln(value: Double): Double = Math.log(value)
}
