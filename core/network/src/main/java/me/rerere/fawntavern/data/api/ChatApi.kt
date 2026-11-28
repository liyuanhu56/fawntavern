package me.rerere.fawntavern.data.api

import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 流式聊天补全入口：按 provider.type 路由到对应的 [ProviderAdapter]
 * （openai 兼容 / google / claude），并负责 IO 调度与停止信号。
 */
object ChatApi {

    /** 用户主动停止生成时抛出 */
    class Stopped : Exception()

    /**
     * 流式聊天补全（单轮）。messages 为拼装完成的完整消息数组（PromptBuilder 产出，
     * 多轮工具循环时含工具调用轮次），params 为采样参数（来自关联预设，null = 服务端默认），
     * tools 为下发给模型的函数工具（空 = 不发）。
     * onDelta 在 IO 线程回调增量 (正文, 思考内容)。
     * 返回本轮收尾信息（含模型发起的工具调用，由调用方执行并续轮）；
     * 返回前保证连接已关闭；HTTP 错误抛 IllegalStateException；用户停止抛 [Stopped]。
     *
     * 停止有两条路径：读循环每收到一行检查一次 isCancelled（快路径）；
     * 另有监视协程轮询 isCancelled 并 cancel() OkHttp Call —— 覆盖模型思考期间
     * 服务器长时间不发数据、线程阻塞在 read() 上的情况。
     */
    suspend fun streamChat(
        provider: ApiProvider,
        modelId: String,
        messages: List<ApiMessage>,
        params: GenParams?,
        tools: List<ToolSpec> = emptyList(),
        isCancelled: () -> Boolean,
        onDelta: (content: String, reasoning: String) -> Unit,
    ): StreamEnd = withContext(Dispatchers.IO) {
        // 调用方只给模型 ID；自定义请求头/请求体、内置工具等元数据在这里从提供商配置里找回
        val model = provider.model(modelId) ?: ModelInfo(id = modelId)
        val stopped: () -> Unit = { if (isCancelled()) throw Stopped() }
        val callRef = AtomicReference<okhttp3.Call?>(null)
        val watcher = launch {
            while (isActive) {
                if (isCancelled()) {
                    callRef.get()?.cancel()
                    break
                }
                delay(100)
            }
        }
        try {
            // 瞬时拥塞（503 认证降级 / 429 限速）最多补发一次：这类错误等 1 秒基本就过，
            // 但重发本身也花钱，多试无益。
            var retried = false
            lateinit var result: StreamEnd
            do {
                try {
                    result = adapterFor(provider.type).stream(
                        provider, model, messages, params, tools, onDelta, stopped,
                        onCall = { callRef.set(it) },
                    )
                    break
                } catch (error: ApiRequestException) {
                    val retryMs = if (retried) null else retryAfterMs(error)
                    if (retryMs == null) throw error
                    retried = true
                    stopped()
                    delay(retryMs)
                }
                catch (e: IOException) {
                    // Call.cancel() 导致的读中断归一为 Stopped；真实网络错误原样抛出
                    if (isCancelled()) throw Stopped() else throw e
                }
            } while (true)
            result
        } finally {
            watcher.cancel()
        }
    }

    /**
     * 瞬时拥塞的重试窗口（毫秒）；不需要重试返回 null。
     *
     * 只处理服务商明确说的"等一会儿"：带 retry_after 的按它等，否则按 1 秒兜底。
     * 认证库降级、配额耗尽之类不在本职责内 —— 前者等 1 秒通常也过，后者重发也没用。
     */
    private fun retryAfterMs(error: ApiRequestException): Long? {
        val text = error.cause?.message ?: error.message ?: return null
        val limited = text.contains("overloaded", true) || text.contains("rate limit", true) ||
            text.contains("429") || text.contains("503")
        if (!limited) return null
        val seconds = Regex("(?i)retry_after\\D*(\\d+)")
            .find(text)?.groupValues?.get(1)?.toIntOrNull()
        return (seconds?.takeIf { it in 1..30 } ?: 1) * 1000L
    }

    private fun adapterFor(type: String): ProviderAdapter = when (type) {
        "google" -> GoogleAdapter
        "claude" -> ClaudeAdapter
        "gradio" -> GradioImageAdapter
        else -> OpenAiAdapter
    }
}
