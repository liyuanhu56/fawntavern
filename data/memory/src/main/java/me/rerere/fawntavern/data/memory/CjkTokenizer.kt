package me.rerere.fawntavern.data.memory

/**
 * 中英混排分词（纯 Kotlin，可 JVM 单测）。
 *
 * 策略（与 Lucene CJKAnalyzer 同类做法，中文大词 + CJK 二元组兜底）：
 * - 拉丁/数字串按整词切分，保留内部连字符/撇号/下划线/点；
 * - CJK 连续段输出全部**单字**，段长 ≥ 2 时追加**二元组**（bigram），
 *   这样「记忆检索」也能对上「忆检索」这类切分错位的查询；
 * - 整段（≤ 6 字）与四字词各作为一个 token，命中长短语时更稳；
 * - 单字 token 权重低（见 [termWeight]），避免「的/了」这类字刷分。
 */
object CjkTokenizer {

    /** ASCII/CJK 单词：含内部连字符/撇号/下划线/点 */
    private val LATIN = Regex("[a-zA-Z0-9]+(?:['’._-][a-zA-Z0-9]+)*")

    /** 单字符是否属于参与索引的 CJK 区（表意 + 日文假名 + 兼容区）。 */
    fun isCjk(c: Char): Boolean {
        val cp = c.code
        return cp in 0x3400..0x4DBF ||
            cp in 0x4E00..0x9FFF ||
            cp in 0x3040..0x30FF ||
            cp in 0xF900..0xFAFF
    }

    fun tokenize(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val out = ArrayList<String>()
        val lowered = text.lowercase()
        var index = 0
        while (index < lowered.length) {
            val c = lowered[index]
            when {
                isCjk(c) -> {
                    var end = index + 1
                    while (end < lowered.length && isCjk(lowered[end])) end++
                    emitRun(lowered.substring(index, end), out)
                    index = end
                }
                c.isLetterOrDigit() -> {
                    val latin = LATIN.find(lowered, index)
                    val stop = if (latin != null && latin.range.first == index) {
                        index + latin.value.length
                    } else {
                        index + 1
                    }
                    out += lowered.substring(index, stop)
                    index = stop
                }
                else -> index++
            }
        }
        return out
    }

    private fun emitRun(run: String, out: MutableList<String>) {
        val chars = run.toCharArray()
        chars.forEach { out += it.toString() }
        for (i in 0 until chars.size - 1) out += "${chars[i]}${chars[i + 1]}"
        if (chars.size in 2..6) out += run
        if (chars.size > 1 && chars.size % 2 == 0) {
            for (i in 0 until chars.size - 3) out += String(chars, i, 4)
        }
    }

    /** 单个 token 的权重：长 token 更有区分度，单字降权。 */
    fun termWeight(token: String): Double = if (token.length >= 2) 1.0 else 0.3

    /** 只保留有效 token，保持原顺序与重复次数（词频统计需要重复计数）。 */
    fun terms(text: String): List<String> = tokenize(text).filter { it.isNotBlank() }

    /** 词频表。 */
    fun termCounts(text: String): Map<String, Int> = terms(text).groupingBy { it }.eachCount()

    /** 查询 token（去重，按权重倒序，保证同分时排序稳定）。 */
    fun queryTerms(text: String): List<String> =
        terms(text).distinct().sortedByDescending { CjkTokenizer.termWeight(it) }
}
