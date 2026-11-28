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
 * 写入时机：**跟着压缩走**（与 cicatavern 同款）—— 摘要扩展折叠掉一段历史后，
 * 本扩展把**刚被折叠的那段原文**抽成 FACT/EPISODIC 条目。这样记忆簿记的是
 * "已经离开上下文、但值得记住的事"，而不是每轮都往库里灌，噪音低得多。
 * 摘要扩展没开时退回"每轮抽"（可在设置里切换）。
 */
object MemoryExtension : Extension, PromptContributor, GenerationLifecycle {

    const val ID = "builtin.memory"

    /** 摘要扩展的 id：读它的会话状态，判断刚折叠了多少轮 */
    private const val SUMMARIZE_ID = "builtin.summarize"

    override val info = ExtensionInfo(
        id = ID,
        name = "Memory",
        description = "长期记忆 RAG：抽取 FACT/EPISODIC 记忆，并在末尾 USER 消息前注入最相关的若干条（不影响提示前缀缓存）。",
        defaultEnabled = true,
    )

    // ── 会话级状态：已抽取到的消息水位 + 最近一次召回的条目（供 UI 显示「想起」） ──
    private data class State(val coveredUpTo: Int = 0)

    private fun parseState(blob: String): State =
        if (blob.isBlank()) State() else try {
            JSONObject(blob).let { State(it.optInt("coveredUpTo", 0)) }
        } catch (_: Exception) {
            State()
        }

    private fun encodeState(state: State): String =
        JSONObject().put("coveredUpTo", state.coveredUpTo).toString()

    /**
     * 召回结果单独存一个 extState 键：UI 层直接读它渲染「想起」标签行。
     * 与抽取水位分开，避免两者互相覆盖。
     */
    private const val RECALL_KEY = "recall"

    private fun encodeRecall(tags: List<String>): String =
        JSONObject().put("tags", org.json.JSONArray(tags)).toString()

    /** 摘要扩展的状态：折叠到第几条、当前摘要字数 */
    private data class SummaryState(val covered: Int = 0, val chars: Int = 0)

    private fun parseSummaryState(blob: String?): SummaryState =
        if (blob.isNullOrBlank()) SummaryState() else try {
            val o = JSONObject(blob)
            SummaryState(o.optInt("covered", 0), o.optString("summary").length)
        } catch (_: Exception) {
            SummaryState()
        }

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
        // 把本轮召回的条目标题写进会话状态，UI 层据此渲染「想起」标签行
        runCatching {
            val tags = recall.tags
            if (tags.isNotEmpty()) {
                ctx.session.extState[RECALL_KEY] = encodeRecall(tags)
            }
        }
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

        // 压缩优先：摘要扩展刚折叠到 covered，那段 [from, covered) 就是"离开上下文但值得记住"的原文
        val summary = parseSummaryState(ctx.session.extState[SUMMARIZE_ID])
        val compactMode = settings.extractOnCompact && summary.covered > from
        val until = if (compactMode) summary.covered.coerceAtMost(session.messages.size) else session.messages.size

        if (until <= from) return
        val fresh = session.messages.subList(from, until)
            .filter { it.role == "user" || it.role == "assistant" }
            .filter { it.content.isNotBlank() }
        if (fresh.isEmpty()) {
            services.saveExtState(session.id, ID, encodeState(State(until)))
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
            encodeState(State(until)),
        )
    }

    private const val TAG = "MemoryExt"
}
