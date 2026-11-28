package me.rerere.fawntavern.data.memory

/**
 * 记忆抽取：把一段新对话压成 FACT / EPISODIC 条目（rikkahub 的 FACT/EPISODIC 分类原样搬）。
 *
 * 只做"纯逻辑"：拼提示词、解析结果、去重/限流。真正调模型由上层
 * （MemoryExtension）借 [services.callModel] 完成 —— 这样抽取器可 JVM 单测，
 * 也不需要在 data 层拿到 API 配置。
 */
object MemoryExtractor {

    /** 单轮最多抽取条数，防止一次灌爆记忆库。 */
    const val MAX_ITEMS_PER_TURN = 6

    private const val SYSTEM =
        "You extract long-term roleplay memory from a conversation fragment. " +
            "Output ONLY JSON, no prose, no markdown fences. " +
            "Schema: {\"memories\":[{\"type\":\"FACT|EPISODIC\",\"content\":\"...\"}]}. " +
            "FACT = stable facts (character identity, relationships, user preferences, world rules, agreed settings). " +
            "EPISODIC = time-bound events (what happened, promises, emotional state, in-progress plans). " +
            "Rules: write in the same language as the fragment; keep each content under 120 characters; " +
            "skip small talk, greetings and anything already implied by the current situation; " +
            "at most %d items; output an empty list when there is nothing worth remembering."

    data class Item(val type: MemoryType, val content: String)

    fun systemPrompt(limit: Int = MAX_ITEMS_PER_TURN): String = SYSTEM.format(limit)

    /** 组装用户侧输入：[who] 前缀 + 逐条对话。 */
    fun userPrompt(whoUser: String, whoChar: String, messages: List<Pair<String, String>>): String {
        if (messages.isEmpty()) return ""
        return buildString {
            append("Extract memory from the following exchange:\n\n")
            messages.forEach { (role, content) ->
                val who = if (role == "assistant") whoChar else whoUser
                append(who).append(": ").append(content.trim()).append('\n')
            }
        }.trim()
    }

    /**
     * 解析模型输出。容错：缺 ```json 围栏直接剥、外层 ["..."] 也接受；
     * 解析失败返回空列表（宁可漏记，不可污染记忆库）。
     */
    fun parse(raw: String): List<Item> {
        if (raw.isBlank()) return emptyList()
        val json = extractJson(raw) ?: return emptyList()
        return try {
            val array = if (json.trimStart().startsWith("[")) {
                json
            } else {
                org.json.JSONObject(json).optJSONArray("memories")?.toString()
            }
            val list = org.json.JSONArray(array ?: return emptyList())
            val out = ArrayList<Item>(list.length())
            for (i in 0 until list.length()) {
                val o = list.optJSONObject(i) ?: continue
                val type = MemoryType.fromStorage(o.optString("type"))
                val content = o.optString("content").trim()
                if (content.isEmpty()) continue
                out += Item(type, content)
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    /** 清洗：去空白、截断、限流；空内容丢掉。 */
    fun sanitize(items: List<Item>, limit: Int = MAX_ITEMS_PER_TURN): List<Item> =
        items.asSequence()
            .map { it.copy(type = MemoryType.fromStorage(it.type.storageName), content = it.content.replace(Regex("\\s+"), " ").trim()) }
            .filter { it.content.isNotEmpty() && it.content.length <= MAX_CONTENT }
            .distinctBy { it.content }
            .take(limit)
            .toList()

    private const val MAX_CONTENT = 240

    private fun extractJson(raw: String): String? {
        var text = raw.trim()
        if (text.startsWith("```")) {
            text = text.removePrefix("```json").removePrefix("```").trim()
            if (text.endsWith("```")) text = text.dropLast(3).trim()
        }
        // 顶层是数组：取到与之配对的右方括号（lastIndexOf 会被嵌套结构截断）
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
