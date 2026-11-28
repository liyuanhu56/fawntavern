package me.rerere.fawntavern.extension.builtin

import kotlinx.coroutines.CancellationException
import me.rerere.fawntavern.core.diagnostics.SafeLog
import me.rerere.fawntavern.data.api.ApiMessage
import me.rerere.fawntavern.data.memory.WorldBookPolicyParser
import me.rerere.fawntavern.extension.Extension
import me.rerere.fawntavern.extension.ExtensionInfo
import me.rerere.fawntavern.extension.ExtensionServices
import me.rerere.fawntavern.extension.GenerationContext
import me.rerere.fawntavern.extension.GenerationLifecycle
import org.json.JSONObject

/**
 * 官方扩展：世界书激活策略由 AI 自管。
 *
 * 用户提出的想法："可以让 AI 不管世界书是否常驻，然后 AI 自己找吗？或者给角色卡权限，
 * 让她自己决定常驻关键词还是关，有修改权。"
 *
 * 本扩展实现其中安全的一半：**AI 决定每条世界书是"常驻"还是"关键词触发"，并能改关键词**。
 * 刻意**不给** AI 改正文 / 位置 / 深度 / 概率的权限 —— 那些字段一改，上下文结构就会
 * 在用户不知情的情况下漂移；只有激活方式是可以安全自动化的。
 *
 * 决策在生成结束后产出，由宿主（HostServices.applyWorldBookPolicy）落盘。
 */
object WorldBookPolicyExtension : Extension, GenerationLifecycle {

    const val ID = "builtin.worldbook_policy"

    override val info = ExtensionInfo(
        id = ID,
        name = "World Book Policy",
        description = "让 AI 自己决定世界书条目是常驻还是关键词触发，并可调整关键词（不改条目正文）。",
        defaultEnabled = false,
    )

    /** 会话级状态：上次应用了几条决策（供 UI 展示）。 */
    private fun encodeState(applied: Int, reason: String): String =
        JSONObject().put("applied", applied).put("reason", reason.take(200)).toString()

    override suspend fun onGenerationComplete(ctx: GenerationContext, services: ExtensionServices) {
        val cfg = parseConfig(ctx.config)
        if (!cfg.enabled) return
        val briefs = runCatching { services.worldBookEntries() }.getOrDefault(emptyList())
        if (briefs.isEmpty()) return

        val raw = try {
            services.callModel(
                messages = listOf(
                    ApiMessage("system", policyPrompt(briefs)),
                    ApiMessage(
                        "user",
                        buildString {
                            append("Decide the activation of each lore book entry for the next turns.\n\n")
                            append("Current entries:\n")
                            briefs.forEach { append("- ").append(it).append('\n') }
                            append("\nRecent conversation (for context):\n")
                            ctx.session.messages.takeLast(6).forEach { m ->
                                val who = if (m.role == "assistant") ctx.charName.ifBlank { "Character" }
                                else ctx.userName.ifBlank { "User" }
                                append(who).append(": ").append(m.content.take(400)).append('\n')
                            }
                        },
                    ),
                ),
                params = null,
                modelId = cfg.modelId.ifBlank { null },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (error: Exception) {
            SafeLog.warn(TAG, "world_book_policy_model_failed", error)
            return
        }

        val parsed = WorldBookPolicyParser.parse(raw)
        if (parsed.decisions.isEmpty()) return
        val applied = runCatching { services.applyWorldBookPolicy(raw) }.getOrDefault(false)
        if (applied) {
            SafeLog.warn(TAG, "world_book_policy_applied: ${parsed.decisions.size}")
        }
    }

    private fun policyPrompt(briefs: List<String>): String =
        "You manage how a lore book (worldbook) activates. For each entry decide whether it should " +
            "be always-on (constant: included in every prompt) or keyword-triggered (only when the " +
            "conversation mentions those topics). Output ONLY JSON, no prose, no markdown fences. " +
            "Schema: {\"decisions\":[{\"book\":\"<book name>\",\"entry\":\"<entry comment or name>\"," +
            "\"constant\":true|false,\"keys\":[\"...\"],\"reason\":\"...\"}]}. " +
            "Rules: keep the entry text unchanged; only choose activation and keywords; " +
            "a keyword entry needs at least one keyword; use the exact book and entry names from the list; " +
            "output an empty list when the current setup is already right.\n\n" +
            briefs.joinToString("\n")

    // ── 配置 ──
    data class Config(
        val enabled: Boolean = true,
        val modelId: String = "",
    )

    fun parseConfig(blob: String): Config =
        if (blob.isBlank()) Config() else try {
            val o = JSONObject(blob)
            val d = Config()
            Config(
                enabled = o.optBoolean("enabled", d.enabled),
                modelId = o.optString("modelId", d.modelId),
            )
        } catch (_: Exception) {
            Config()
        }

    private const val TAG = "WorldBookPolicy"
}
