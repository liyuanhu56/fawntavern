package me.rerere.fawntavern.data.api

import org.json.JSONArray
import org.json.JSONObject

/**
 * Prompt cache 断点策略（合并 AndroidHarness + cicatavern 两家做法）。
 *
 * Anthropic/DeepSeek/Kimi 这类按前缀逐字节计费的缓存，命中率取决于**断点位置**：
 * 断点此前的内容被缓存，此后重新计费。两家开源项目的做法互补：
 *
 * - **AndroidHarness**（AnthropicCacheBreakpointsTest）：两个断点 ——
 *   首个 user 消息做"锚点"（不随对话增长，前缀永远命中）+ 最后一条消息做
 *   "滚动标记"（每轮写一次缓存，下一轮从这里读）。约束：每条消息至多一个断点，
 *   绝不落在 thinking / redacted_thinking 块上（Anthropic 要求 4 个/请求的上限，
 *   system + tools 已占两个）。
 * - **cicatavern**（providers.mjs）：system prompt 打断点 + 消息内容按 `cacheHead`
 *   切两段（前段标记、后段不标记），让下一轮从"上一次请求缓存到哪里"接着读，
 *   避免整条消息重发导致缓存作废；临时注入的 `tail` 条目不打断点。
 *
 * 本类把两者合并：**锚点（system + 首个 user）+ 滚动标记（最后一条）+ cacheHead 前缀段**。
 * 纯函数、无 IO，可 JVM 单测（见 CacheBreakpointPolicyTest）。
 */
internal object CacheBreakpointPolicy {

    private const val EPHEMERAL = "ephemeral"

    /** 单条消息内的 cacheHead 切分长度；短于此值不切（切了也是浪费一个断点）。 */
    const val CACHE_HEAD_MIN_CHARS = 2_000

    /** cache_control 的 TTL 档：5m（默认）与 1h。 */
    enum class Ttl { FIVE_MINUTES, ONE_HOUR }

    private fun cacheControl(ttl: Ttl): JSONObject = JSONObject().apply {
        put("type", EPHEMERAL)
        if (ttl == Ttl.ONE_HOUR) put("ttl", "1h")
    }

    /** 可承载断点的内容块类型：thinking / redacted_thinking 一律排除。 */
    private fun markable(type: String): Boolean = type != "thinking" && type != "redacted_thinking"

    /**
     * 给**单条**消息的最后一个可标记块加断点。字符串内容先提升为 text 块数组
     * （Anthropic 的 cache_control 只存在于块上，不能挂在字符串 content 上）。
     */
    fun withCacheBreakpoint(message: JSONObject, ttl: Ttl = Ttl.FIVE_MINUTES): JSONObject {
        val content = message.opt("content")
        if (content is JSONArray) {
            val lastIndex = (0 until content.length()).lastOrNull { i ->
                val block = content.optJSONObject(i) ?: return@lastOrNull false
                markable(block.optString("type"))
            } ?: return message
            val block = content.optJSONObject(lastIndex) ?: return message
            block.put("cache_control", cacheControl(ttl))
            return message.put("content", content)
        }
        // 字符串 content：提升为 [{type:text, text, cache_control}]
        val text = message.optString("content")
        if (text.isEmpty()) return message
        val block = JSONObject()
            .put("type", "text")
            .put("text", text)
            .put("cache_control", cacheControl(ttl))
        return message.put("content", JSONArray().put(block))
    }

    /**
     * 对整个消息列表应用断点。返回新列表（原对象不改动，便于对比/复用）。
     *
     * 规则：
     * 1. **锚点**：首个 user 消息（stable anchor）。对话增长时它的字节不变，
     *    前缀永久命中；这也是 AndroidHarness 与 cicatavern 都有的做法。
     * 2. **滚动标记**：最后一个非 tail 消息。每轮写一次、下轮读一次。
     * 3. **cacheHead**：对长消息按 [CACHE_HEAD_MIN_CHARS] 切两段，前段标记 ——
     *    下一轮请求会逐字节复用这一段（cicatavern 的 cacheHead 增量读）。
     * 4. 每条消息至多一个断点；thinking / redacted_thinking 块不承载。
     */
    fun apply(
        messages: List<JSONObject>,
        ttl: Ttl = Ttl.FIVE_MINUTES,
        tailFlags: List<Boolean>? = null,
    ): List<JSONObject> {
        if (messages.isEmpty()) return messages
        val lastIndex = messages.indices.lastOrNull { i ->
            // tail 消息本轮注入、下轮消失，打断点等于教服务商缓存一段不会再现的内容
            tailFlags?.getOrNull(i)?.not() ?: true
        } ?: return messages
        val firstUserIndex = messages.indexOfFirst { it.optString("role") == "user" }
            .takeIf { it >= 0 } ?: 0

        return messages.mapIndexed { index, original ->
            val message = JSONObject(original.toString())
            val isAnchor = index == firstUserIndex
            val isRolling = index == lastIndex
            when {
                // 首条 user 同时是锚点和末条：只放一个断点（一条消息至多一个）
                isRolling && isAnchor -> withCacheBreakpoint(withCacheHead(message, ttl), ttl)
                // 末条 = 滚动标记：每轮写一次缓存，下一轮从这里读
                isRolling -> withCacheBreakpoint(message, ttl)
                // 首条 user = 稳定锚点：对话增长时它的字节不变，前缀永久命中
                isAnchor -> withCacheBreakpoint(message, ttl)
                else -> message
            }
        }
    }

    /**
     * cacheHead 切分：长文本切成"已缓存前段（带断点）+ 新内容后段"。
     * 只有本轮请求会新增的内容才值得切；短消息不切。
     */
    fun withCacheHead(message: JSONObject, ttl: Ttl = Ttl.FIVE_MINUTES): JSONObject {
        val content = message.opt("content") ?: return message
        if (content !is JSONArray) return message
        val last = (0 until content.length()).lastOrNull { i ->
            val block = content.optJSONObject(i) ?: return@lastOrNull false
            block.optString("type") == "text"
        } ?: return message
        val block = content.optJSONObject(last) ?: return message
        val text = block.optString("text")
        if (text.length < CACHE_HEAD_MIN_CHARS) return message
        val head = text.substring(0, CACHE_HEAD_MIN_CHARS)
        val tail = text.substring(CACHE_HEAD_MIN_CHARS)
        val headBlock = JSONObject()
            .put("type", "text")
            .put("text", head)
            .put("cache_control", cacheControl(ttl))
        content.remove(last)
        content.put(headBlock)
        content.put(JSONObject().put("type", "text").put("text", tail))
        return message.put("content", content)
    }

    /** 顶层 system 字段（字符串或块数组）也打断点 —— 前缀里最大的那块。 */
    fun withSystemBreakpoint(system: Any, present: Boolean, ttl: Ttl = Ttl.FIVE_MINUTES): Any? {
        if (!present || system == null) return system
        return when (system) {
            is String -> if (system.isBlank()) system else JSONArray().put(
                JSONObject().put("type", "text").put("text", system)
                    .put("cache_control", cacheControl(ttl))
            )
            is JSONArray -> {
                val first = system.optJSONObject(0) ?: return system
                if (first.has("cache_control")) return system
                first.put("cache_control", cacheControl(ttl))
                system
            }
            else -> system
        }
    }

    /** 统计一条消息上的断点数（测试与日志用）。 */
    fun countBreakpoints(message: JSONObject): Int {
        val content = message.opt("content") ?: return if (message.has("cache_control")) 1 else 0
        return when (content) {
            is JSONArray -> (0 until content.length()).count { i ->
                content.optJSONObject(i)?.has("cache_control") == true
            }
            else -> if (message.has("cache_control")) 1 else 0
        }
    }

    fun hasBreakpoint(message: JSONObject): Boolean = countBreakpoints(message) > 0
}
