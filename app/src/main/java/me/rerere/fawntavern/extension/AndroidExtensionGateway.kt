package me.rerere.fawntavern.extension

import android.content.Context
import me.rerere.fawntavern.data.api.ApiConfig
import me.rerere.fawntavern.data.character.CharacterRepository
import me.rerere.fawntavern.data.settings.DefaultModelRole
import me.rerere.fawntavern.data.settings.DefaultModelStore
import me.rerere.fawntavern.data.worldbook.WorldBookRepository
import me.rerere.fawntavern.domain.chat.ChatDataRepository

internal class AndroidExtensionGateway(
    context: Context,
    private val chatRepository: ChatDataRepository,
) : ExtensionGateway {
    private val appContext = context.applicationContext

    override fun enabledExtensions(): List<Extension> = ExtensionStore.enabledExtensions(appContext)

    override fun config(id: String): String = ExtensionStore.getConfig(appContext, id)

    override fun services(apiConfig: ApiConfig, sessionId: String): ExtensionServices = HostServices(
        context = appContext,
        config = apiConfig,
        chatRepository = chatRepository,
        modelPreference = { purpose ->
            when (purpose) {
                ExtensionModelPurpose.SUMMARY -> DefaultModelStore
                    .get(appContext, DefaultModelRole.SUMMARY.storageKey)
                    .model
                    .takeIf(String::isNotBlank)
            }
        },
        // 当前会话关联的世界书条目摘要：AI 用它判断每条该常驻还是关键词触发
        worldBookBriefs = {
            val session = if (sessionId.isNotBlank()) chatRepository.get(sessionId) else null
            val charFile = session?.charFile.orEmpty()
            if (charFile.isBlank()) {
                emptyList()
            } else {
                val card = runCatching { CharacterRepository.load(appContext, charFile) }.getOrNull()
                val briefs = mutableListOf<String>()
                card?.enabledWorldBookIds.orEmpty().forEach { id ->
                    val book = runCatching { WorldBookRepository.loadById(appContext, id) }.getOrNull()
                        ?: return@forEach
                    book.entries.values.forEach { entry ->
                        briefs += buildString {
                            append("book=").append(book.name)
                            append(" | entry=").append(entry.comment.ifBlank { entry.id.toString() })
                            append(" | id=").append(entry.id)
                            append(" | ").append(
                                if (entry.constant) "constant" else "keys=" + entry.keys.joinToString(",")
                            )
                        }
                    }
                }
                briefs
            }
        },
    )
}
