package me.rerere.fawntavern.data.memory

import org.json.JSONArray
import org.json.JSONObject

/**
 * 世界书条目的「AI 自管」决策（对应用户提出的"让 AI 自己决定常驻还是关键词触发，并给修改权"）。
 *
 * 思路：AI 在生成时如果发现某条世界书该常驻（每次都要在）或该改成关键词触发
 * （只在特定话题出现时才在），就产出一条决策；宿主把它落到世界书条目上。
 *
 * 决策的载荷刻意做成**纯数据 + 严格校验**：AI 只能改「激活方式」和「关键词」，
 * 碰不到条目正文、位置、深度、概率等会造成上下文结构漂移的字段。
 */
data class WorldBookPolicyDecision(
    /** 目标世界书条目的 id（宿主内部 id，不是文件名） */
    val entryId: Int,
    /** 目标世界书名（AI 用名字指认，宿主再解析成 id） */
    val bookName: String = "",
    /** 目标条目的标题/备注（AI 用它指认具体条目） */
    val entryLabel: String = "",
    /** true = 改为常驻（每次都注入）；false = 改为关键词触发 */
    val constant: Boolean,
    /** 关键词触发时使用的关键词列表 */
    val keys: List<String> = emptyList(),
    /** AI 给出的理由（写进日志，便于回溯是谁改的） */
    val reason: String = "",
) {
    fun toJson(): String = JSONObject()
        .put("entryId", entryId)
        .put("bookName", bookName)
        .put("entryLabel", entryLabel)
        .put("constant", constant)
        .put("keys", JSONArray(keys))
        .put("reason", reason)
        .toString()
}

/**
 * 解析 AI 输出的世界书策略决策。容错：只接受白名单字段，非法条目丢弃。
 *
 * 期望格式（JSON 数组或带 `decisions` 的对象）：
 * ```json
 * {"decisions":[
 *   {"book":"设定集","entry":"海边的灯塔","constant":true,"reason":"每场都提到"},
 *   {"book":"设定集","entry":"港口","constant":false,"keys":["港口","码头"],"reason":"只在港口场景"}
 * ]}
 * ```
 * 条目可用 `entry`（条目标题/备注）或 `entryId`（数字 id）指认。
 */
object WorldBookPolicyParser {

    data class Parsed(
        val decisions: List<WorldBookPolicyDecision> = emptyList(),
        /** 解析失败的原始内容（用于日志） */
        val raw: String = "",
    )

    fun parse(raw: String): Parsed {
        if (raw.isBlank()) return Parsed()
        val text = extractJson(raw) ?: return Parsed(raw = raw)
        return try {
            // 顶层是数组时直接当决策数组；否则找 decisions 字段
            val array = if (text.trimStart().startsWith("[")) {
                JSONArray(text)
            } else {
                JSONObject(text).optJSONArray("decisions")
            } ?: return Parsed(raw = raw)
            val out = ArrayList<WorldBookPolicyDecision>()
            for (i in 0 until array.length()) {
                val o = array.optJSONObject(i) ?: continue
                val constant = o.optBoolean("constant", false)
                val keys = (0 until (o.optJSONArray("keys")?.length() ?: 0)).mapNotNull { j ->
                    o.optJSONArray("keys")?.optString(j)?.trim()?.takeIf { it.isNotBlank() }
                }
                // 常驻条目不需要关键词；关键词条目至少要一个关键词，否则等于把条目禁用了
                if (!constant && keys.isEmpty()) continue
                val entryId = o.optInt("entryId", -1)
                val book = o.optString("book", "").trim()
                val entry = o.optString("entry", "").trim()
                if (entryId < 0 && (book.isBlank() || entry.isBlank())) continue
                out += WorldBookPolicyDecision(
                    entryId = entryId,
                    bookName = book,
                    entryLabel = entry,
                    constant = constant,
                    keys = keys,
                    reason = o.optString("reason", "").trim().take(200),
                )
            }
            Parsed(decisions = out, raw = raw)
        } catch (_: Exception) {
            Parsed(raw = raw)
        }
    }

    /** 抽取 AI 给世界书策略用的提示词。 */
    fun systemPrompt(entries: List<WorldBookEntryBrief>): String {
        val sb = StringBuilder()
        sb.append(
            "You manage how a lore book (worldbook) activates. For each entry decide whether it should " +
                "be always-on (constant: included in every prompt) or keyword-triggered (only when the " +
                "conversation mentions those topics). Output ONLY JSON, no prose, no markdown fences. " +
                "Schema: {\"decisions\":[{\"book\":\"<book name>\",\"entry\":\"<entry comment or name>\"," +
                "\"constant\":true|false,\"keys\":[\"...\"],\"reason\":\"...\"}]}. " +
                "Rules: keep the entry text unchanged; only choose activation and keywords; " +
                "a keyword entry needs at least one keyword; use the exact book and entry names from the list; " +
                "output an empty list when the current setup is already right.",
        )
        if (entries.isNotEmpty()) {
            sb.append("\n\nCurrent entries:\n")
            entries.forEach { e ->
                sb.append("- ").append(e.bookName).append(" / ").append(e.label)
                sb.append(" [").append(if (e.constant) "constant" else "keys=" + e.keys.joinToString(",")).append("]\n")
            }
        }
        return sb.toString()
    }

    private fun extractJson(raw: String): String? {
        var text = raw.trim()
        if (text.startsWith("```")) {
            text = text.removePrefix("```json").removePrefix("```").trim()
            if (text.endsWith("```")) text = text.dropLast(3).trim()
        }
        // 顶层是数组：取到与之配对的右方括号（不能用 lastIndexOf(']')，会被嵌套数组截断）
        if (text.startsWith("[")) {
            return bracketSlice(text, '[', ']')
        }
        val objStart = text.indexOf('{')
        if (objStart < 0) return null
        return bracketSlice(text.substring(objStart), '{', '}')
    }

    /** 从 [text] 开头取到与首个 open 配对的 close（含两端）。 */
    private fun bracketSlice(text: String, open: Char, close: Char): String? {
        var depth = 0
        var inString = false
        var escaped = false
        text.forEachIndexed { index, c ->
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                return@forEachIndexed
            }
            when (c) {
                '"' -> inString = true
                open -> depth++
                close -> {
                    depth--
                    if (depth == 0) return text.substring(0, index + 1)
                }
            }
        }
        return null
    }
}

/** 供提示词列举用的条目摘要。 */
data class WorldBookEntryBrief(
    val bookName: String,
    val label: String,
    val constant: Boolean,
    val keys: List<String>,
)
