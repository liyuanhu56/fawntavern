package me.rerere.fawntavern.data.memory

import kotlin.math.sqrt

/** 向量工具：余弦相似度 + 紧凑编解码（省数据库体积，也便于将来换二进制索引）。 */
object VectorMath {

    /** 编码成 "0.123,-0.456" 这样的紧凑串；空向量返回空串（表示未向量化）。 */
    fun encode(values: List<Float>): String {
        if (values.isEmpty()) return ""
        val sb = StringBuilder(values.size * 8)
        values.forEachIndexed { i, v ->
            if (i > 0) sb.append(',')
            sb.append((v * 100_000f).toInt().coerceIn(-100_000, 100_000))
        }
        return sb.toString()
    }

    /** 解码；空串或脏数据返回空列表（调用方据此只走词法通道）。 */
    fun decode(raw: String): List<Float> {
        if (raw.isBlank()) return emptyList()
        val parts = raw.split(',')
        if (parts.isEmpty()) return emptyList()
        val out = ArrayList<Float>(parts.size)
        for (p in parts) {
            val i = p.trim().toIntOrNull() ?: return emptyList()
            out += i / 100_000f
        }
        return out
    }

    /** 余弦相似度；任一向量为空或长度不一致返回 0。 */
    fun cosine(a: List<Float>, b: List<Float>): Double {
        if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0.0
        var dot = 0.0
        var na = 0.0
        var nb = 0.0
        for (i in a.indices) {
            val x = a[i].toDouble()
            val y = b[i].toDouble()
            dot += x * y
            na += x * x
            nb += y * y
        }
        if (na <= 0.0 || nb <= 0.0) return 0.0
        return dot / (sqrt(na) * sqrt(nb))
    }

    /** L2 归一化（原地语义：返回新列表）。 */
    fun normalize(values: List<Float>): List<Float> {
        if (values.isEmpty()) return values
        var sum = 0.0
        for (f in values) sum += f.toDouble() * f.toDouble()
        val norm = sqrt(sum)
        if (norm <= 0.0) return values
        return values.map { (it.toFloat() / norm.toFloat()) }
    }

    /** 粗估 token 数：CJK 约 1 token/字，拉丁约 1 token/4 字符；纯空白/标点视为 0。 */
    fun estimateTokens(text: String): Int {
        var cjk = 0
        var other = 0
        for (c in text) {
            when {
                CjkTokenizer.isCjk(c) -> cjk++
                c.isLetterOrDigit() -> other++
            }
        }
        return cjk + other / 4
    }
}
