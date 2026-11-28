package me.rerere.fawntavern.extension

import me.rerere.fawntavern.data.api.ApiMessage
import me.rerere.fawntavern.data.api.GenParams
import me.rerere.fawntavern.data.chat.ChatSession

/**
 * 宿主提供给扩展的服务面（由 ViewModel 侧实现，持有 API 配置 / 当前模型 / Context）。
 *
 * - [callModel]：一次性补全。底层 API 只有流式（[me.rerere.fawntavern.data.api.ChatApi.streamChat]），
 *   这里把流式 delta 累积成整段返回。[modelId] 为空时使用当前会话所用模型。当前仅原生扩展
 *   可以访问该服务；隔离插件进程不暴露模型调用。
 * - [getExtState] / [saveExtState]：读写本扩展在某会话的状态 blob（JSON 串）。保存采用
 *   "读最新会话 → 只补本扩展字段 → 落盘"，避免覆盖并发写入的其他字段。
 */
interface ExtensionServices {
    suspend fun callModel(
        messages: List<ApiMessage>,
        params: GenParams? = null,
        modelId: String? = null,
    ): String

    fun getExtState(session: ChatSession, extId: String): String

    suspend fun saveExtState(sessionId: String, extId: String, state: String)

    fun preferredModel(purpose: ExtensionModelPurpose): String? = null

    /**
     * 当前会话关联的世界书条目摘要（供 AI 判断该怎么管激活方式）。
     * 宿主负责收集；扩展只读。
     */
    suspend fun worldBookEntries(): List<String> = emptyList()

    /**
     * 应用世界书激活策略（AI 自主管理世界书）。
     *
     * [json] 是决策载荷（见 WorldBookPolicyParser 的格式）。宿主负责把它落到
     * 具体世界书条目上 —— 扩展不碰存储，也不碰条目正文，只决定"常驻还是关键词"。
     * 返回 true = 至少有一条决策被应用。
     */
    suspend fun applyWorldBookPolicy(json: String): Boolean = false
}

enum class ExtensionModelPurpose { SUMMARY }

/** 隔离插件进程可回调的最小宿主能力，不向 platform 暴露数据库实现。 */
fun interface PluginHostCapabilities {
    suspend fun savePluginState(sessionId: String, pluginId: String, state: String)
}
