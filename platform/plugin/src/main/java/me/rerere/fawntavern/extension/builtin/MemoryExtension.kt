package me.rerere.fawntavern.extension.builtin

import kotlinx.coroutines.CancellationException
import me.rerere.fawntavern.core.diagnostics.SafeLog
import me.rerere.fawntavern.data.api.ApiMessage
import me.rerere.fawntavern.data.memory.MemoryExtractor
import me.rerere.fawntavern.data.memory.MemoryRecord
import me.rerere.fawntavern.data.memory.MemoryStore
import me.rerere.fawntavern.extension.ExtDepthPiece
import me.rerere.fawntavern.extension.Extension
import me.rerere.fawntavern.extension.ExtensionInfo
import me.rerere.fawntavern.extension.ExtensionServices
import me.rerere.fawntavern.extension.GenerationContext
import me.rerere.fawntavern.extension.GenerationLifecycle
import me.rerere.fawntavern.extension.PromptContext
import me.rerere.fawntavern.extension.PromptContribution
import me.rerere.fawntavern.extension.PromptContributor
import org.json.JSONObject

/**
 * 官方扩展：长期记忆 RAG（对应 rikkahub 的语义记忆 + kairos 的尾向量召回链）。
 *
 * 三层记忆中的前两层由本扩展负责：
 * - **FACT**（稳定事实）：不衰减，钉住优先；
 * - **EPISODIC**（情节）：按半衰期衰减，越新越靠前；
 * - 第三层"滚动摘要"沿用 SummarizeExtension（preHistory 旁路注入，天然在静态前缀里）。
 *
 * 关键点：召回结果以 **depth = 1** 注入 —— 即插在**最后一条 USER 消息之前**。
 * 这样系统提示 / 角色卡 / 世界书 / 摘要构成的前缀字节完全不动，每轮都能命中 prompt cache；
 * 变化的只有尾部那一小段记忆列表。
 *
 * 写入：生成结束后把新对话压成 FACT/EPISODIC 条目（水位 coveredUpTo 前进，重复消息不重复抽）。
 */
object MemoryExtension : Extension, PromptContributor, GenerationLifecycle {

    const val ID = "builtin.memory"

    override val info = ExtensionInfo(
        id = ID,
        name = "Memory",
        description = "长期记忆 RAG：抽取 FACT/EPISODIC 记忆，并在末尾 USER 消息前注入最相关的若干条（不影响提示前缀缓存）。",
        defaultEnabled = true,
    )

    // ── 会话级状态：已抽取到的消息水位 ──
    private data class State(val coveredUpTo: Int = 0)

    private fun parseState(blob: String): State =
        if (blob.isBlank()) State() else try {
            JSONObject(blob).let { State(it.optInt("coveredUpTo", 0)) }
        } catch (_: Exception) {
            State()
        }

    private fun encodeState(state: State): String =
        JSONObject().put("coveredUpTo", state.coveredUpTo).toString()

    override suspend fun contribute(ctx: PromptContext): PromptContribution {
        if (!MemoryStore.settings.enabled) return PromptContribution.EMPTY
        val query = ctx.session.messages.lastOrNull { it.role == "user" && it.content.isNotBlank() }?.content
            ?: return PromptContribution.EMPTY
        val charKey = ctx.session.charFile
        val recall = MemoryStore.recall(query, charKey)
        if (recall.debug.isNotBlank() && MemoryStore.settings.logging) {
            SafeLog.warn(TAG, "recall: ${recall.debug}")
        }
        if (!recall.hasContent) return PromptContribution.EMPTY
        return PromptContribution(
            depthInjections = listOf(
                ExtDepthPiece(
                    content = recall.block,
                    role = "system",
                    // depth = 1 → 插在最后一条历史消息之前（尾部注入，前缀零改动）
                    depth = 1,
                )
            )
        )
    }

    override suspend fun onGenerationComplete(ctx: GenerationContext, services: ExtensionServices) {
        val settings = MemoryStore.settings
        if (!settings.enabled || !settings.autoExtract) return
        val session = ctx.session
        if (session.messages.isEmpty()) return
        val state = parseState(ctx.extState)
        val from = state.coveredUpTo.coerceIn(0, session.messages.size)
        if (from >= session.messages.size) return
        val fresh = session.messages.drop(from)
            .filter { it.role == "user" || it.role == "assistant" }
            .filter { it.content.isNotBlank() }
        if (fresh.isEmpty()) {
            services.saveExtState(session.id, ID, encodeState(State(session.messages.size)))
            return
        }

        val charKey = session.charFile
        val items = MemoryExtractor.sanitize(
            try {
                val raw = services.callModel(
                    messages = listOf(
                        ApiMessage("system", MemoryExtractor.systemPrompt()),
                        ApiMessage(
                            "user",
                            MemoryExtractor.userPrompt(
                                whoUser = ctx.userName.ifBlank { "User" },
                                whoChar = ctx.charName.ifBlank { "Character" },
                                messages = fresh.map { it.role to it.content },
                            ),
                        ),
                    ),
                    params = null,
                    modelId = settings.extractionModelId.ifBlank { null },
                )
                MemoryExtractor.parse(raw)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        )
        items.forEach { item ->
            runCatching {
                MemoryStore.add(
                    MemoryRecord(
                        type = item.type,
                        content = item.content,
                        charKey = if (settings.charScoped) charKey else "",
                        sessionId = session.id,
                    )
                )
            }.onFailure { SafeLog.warn(TAG, "memory_add_failed", it) }
        }
        services.saveExtState(
            session.id,
            ID,
            encodeState(State(session.messages.size)),
        )
    }

    private const val TAG = "MemoryExt"
}
