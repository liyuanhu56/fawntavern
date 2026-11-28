package me.rerere.fawntavern.extension

import android.content.Context
import me.rerere.fawntavern.core.diagnostics.SafeLog
import me.rerere.fawntavern.data.api.ApiConfig
import me.rerere.fawntavern.data.api.ApiMessage
import me.rerere.fawntavern.data.api.ApiProvider
import me.rerere.fawntavern.data.api.ChatApi
import me.rerere.fawntavern.data.api.GenParams
import me.rerere.fawntavern.data.chat.ChatSession
import me.rerere.fawntavern.data.memory.WorldBookPolicyDecision
import me.rerere.fawntavern.data.memory.WorldBookPolicyParser
import me.rerere.fawntavern.data.worldbook.WorldBookRepository
import me.rerere.fawntavern.domain.chat.ChatDataRepository

/** 宿主能力的 Android 组合实现；扩展模块不接触数据库和设置实现。 */
internal class HostServices(
    private val context: Context,
    private val config: ApiConfig,
    private val chatRepository: ChatDataRepository,
    private val modelPreference: (ExtensionModelPurpose) -> String?,
    /** 当前会话关联的世界书条目摘要（每行一条），供 AI 判断激活方式。 */
    private val worldBookBriefs: suspend () -> List<String> = { emptyList() },
) : ExtensionServices {

    override suspend fun callModel(messages: List<ApiMessage>, params: GenParams?, modelId: String?): String {
        val (provider, model) = resolve(modelId) ?: throw IllegalStateException("扩展 callModel：未配置可用模型")
        val content = StringBuilder()
        ChatApi.streamChat(
            provider = provider,
            modelId = model,
            messages = messages,
            params = params,
            isCancelled = { false },
            onDelta = { delta, _ -> content.append(delta) },
        )
        return content.toString()
    }

    override fun getExtState(session: ChatSession, extId: String): String = session.extState[extId].orEmpty()

    override suspend fun saveExtState(sessionId: String, extId: String, state: String) {
        val latest = chatRepository.get(sessionId) ?: return
        val next = latest.extState.toMutableMap()
        if (state.isBlank()) next.remove(extId) else next[extId] = state
        chatRepository.save(latest.copy(extState = next, updatedAt = System.currentTimeMillis()))
    }

    override fun preferredModel(purpose: ExtensionModelPurpose): String? = modelPreference(purpose)

    override suspend fun worldBookEntries(): List<String> = worldBookBriefs()

    /**
     * 把 AI 的世界书激活策略落到条目上。
     *
     * 只改两件事：条目的 `constant`（常驻 vs 关键词触发）与 `keys`（关键词列表）。
     * 条目正文、位置、深度、概率等一律不动 —— 那些改了会让上下文结构漂移。
     */
    override suspend fun applyWorldBookPolicy(json: String): Boolean {
        val parsed = WorldBookPolicyParser.parse(json)
        if (parsed.decisions.isEmpty()) return false
        var applied = 0
        // 按世界书名分组，一次加载一次落盘
        parsed.decisions.groupBy { it.bookName }.forEach { (bookName, decisions) ->
            if (bookName.isBlank()) return@forEach
            runCatching {
                val book = WorldBookRepository.load(context, bookName)
                var changed = false
                val entries = book.entries.toMutableMap()
                decisions.forEach { decision ->
                    val targetId = resolveEntryId(book.entries, decision) ?: return@forEach
                    val entry = entries[targetId] ?: return@forEach
                    val updated = entry.copy(
                        constant = decision.constant,
                        keys = if (decision.constant) entry.keys else decision.keys,
                    )
                    if (updated != entry) {
                        entries[targetId] = updated
                        changed = true
                        applied++
                    }
                }
                if (changed) WorldBookRepository.saveEntries(context, bookName, entries.values.toList())
            }.onFailure { SafeLog.warn(TAG, "world_book_policy_apply_failed", it) }
        }
        return applied > 0
    }

    /** 条目可用 id 指认，也可用书名 + 条目标题/备注指认。 */
    private fun resolveEntryId(
        entries: Map<Int, me.rerere.fawntavern.data.worldbook.WorldBookEntry>,
        decision: WorldBookPolicyDecision,
    ): Int? {
        if (decision.entryId in entries) return decision.entryId
        val label = decision.entryLabel
        if (label.isBlank()) return null
        val byComment = entries.values.firstOrNull { it.comment.equals(label, ignoreCase = true) }
            ?: entries.values.firstOrNull { it.content.take(60).contains(label, ignoreCase = true) }
        return byComment?.id
    }

    private fun resolve(modelId: String?): Pair<ApiProvider, String>? {
        val spec = modelId?.takeIf(String::isNotBlank) ?: config.currentModel
        if (spec.isBlank()) return null
        val hasProvider = spec.contains("::")
        val providerId = if (hasProvider) spec.substringBefore("::") else config.currentModel.substringBefore("::", "")
        val model = if (hasProvider) spec.substringAfter("::") else spec
        if (providerId.isBlank() || model.isBlank()) return null
        val provider = config.providers.find { it.id == providerId && it.enabled } ?: return null
        return provider to model
    }

    private companion object {
        const val TAG = "HostServices"
    }
}
