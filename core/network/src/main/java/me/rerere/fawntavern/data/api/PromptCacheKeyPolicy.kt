package me.rerere.fawntavern.data.api

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * `prompt_cache_key` 开关（移植自 AndroidHarness 的 PromptCachePolicy）。
 *
 * OpenAI 文档化了 `prompt_cache_key` 用于粘性路由；OpenRouter 接受它；
 * 其他网关可能自动缓存但会**拒绝**这些请求字段（上游 issue #42 的教训）。
 * 因此只在已知安全的 host 上打开，其余一律不带，宁可少一个优化也不能让请求 400。
 */
internal object PromptCacheKeyPolicy {

    private val SUPPORTED = setOf("api.openai.com", "openrouter.ai", "api.deepseek.com")

    fun supportsKey(baseUrl: String): Boolean =
        baseUrl.toHttpUrlOrNull()?.host?.lowercase() in SUPPORTED

    /**
     * 返回本会话的缓存键；host 不支持时返回 null（调用方据此不加字段）。
     *
     * 同一个会话用同一个键，服务商才能把"同一前缀"归到同一缓存桶；
     * 会话不同则键不同，避免互相污染。
     */
    fun keyFor(baseUrl: String, sessionId: String): String? {
        if (!supportsKey(baseUrl)) return null
        if (sessionId.isBlank()) return null
        return "ft-$sessionId"
    }
}
