package me.rerere.fawntavern.extension

import me.rerere.fawntavern.data.api.ApiConfig

interface ExtensionGateway {
    fun enabledExtensions(): List<Extension>
    fun config(id: String): String

    /**
     * 为一次生成创建宿主服务。[sessionId] 是当前会话（空 = 不知道会话）。
     * 需要"按会话提供上下文"的扩展（如世界书策略）用它拿到会话关联的资源。
     */
    fun services(apiConfig: ApiConfig, sessionId: String = ""): ExtensionServices
}
