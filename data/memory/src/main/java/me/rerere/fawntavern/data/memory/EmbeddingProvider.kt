package me.rerere.fawntavern.data.memory

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.rerere.fawntavern.core.diagnostics.SafeLog
import me.rerere.fawntavern.data.api.ApiConfig
import me.rerere.fawntavern.data.api.ApiProvider
import me.rerere.fawntavern.data.api.Http
import me.rerere.fawntavern.data.api.PreferencesApiConfigRepository
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/** 语义通道的向量后端。默认未装配（词法通道即可用）；装配后按 id 持久化到记忆条目。 */
interface EmbeddingProvider {
    /** 返回与 [texts] 同序的向量；任一条失败抛异常（调用方自行兜底）。 */
    suspend fun embed(texts: List<String>): List<List<Float>>
}

/** OpenAI 兼容 `/embeddings` 实现（复用全局 OkHttp 客户端，不引入新的网络栈）。 */
class OpenAiCompatibleEmbeddingProvider(
    private val baseUrl: String,
    private val apiKey: String,
    private val model: String,
) : EmbeddingProvider {

    override suspend fun embed(texts: List<String>): List<List<Float>> = withContext(Dispatchers.IO) {
        require(texts.isNotEmpty()) { "embedding texts empty" }
        val input = JSONArray().apply { texts.forEach { put(it) } }
        val body = JSONObject()
            .put("model", model)
            .put("input", input)
            .toString()
            .toRequestBody(JSON_MEDIA)
        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + "/embeddings")
            .addHeader("Authorization", "Bearer $apiKey")
            .post(body)
            .build()
        Http.client.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("embeddings HTTP ${response.code}: ${text.take(200)}")
            }
            val data = JSONObject(text).optJSONArray("data")
                ?: throw IllegalStateException("embeddings response missing data")
            val out = ArrayList<List<Float>>(data.length())
            for (i in 0 until data.length()) {
                val vector = data.optJSONObject(i)?.optJSONArray("embedding")
                    ?: throw IllegalStateException("embeddings response missing embedding[$i]")
                val floats = ArrayList<Float>(vector.length())
                for (j in 0 until vector.length()) floats += vector.getDouble(j).toFloat()
                out += VectorMath.normalize(floats)
            }
            out
        }
    }

    private companion object {
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}

/**
 * 语义通道解析：从当前 API 配置里找一个可用的 OpenAI 兼容 provider
 * （优先当前会话所用的那个，省得再配一遍 key）。拿不到就返回 null，语义通道自动降级为词法-only。
 */
object EmbeddingProviderFactory {
    fun create(context: Context, model: String): EmbeddingProvider? {
        if (model.isBlank()) return null
        val config = runCatching { PreferencesApiConfigRepository(context).load() }.getOrNull()
            ?: return null
        val provider = resolveProvider(config) ?: return null
        return OpenAiCompatibleEmbeddingProvider(provider.baseUrl, provider.apiKey, model)
    }

    private fun resolveProvider(config: ApiConfig): ApiProvider? {
        val current = config.currentModel
        if (current.isNotBlank()) {
            config.providers.find { it.id == current.substringBefore("::") && it.enabled }?.let { return it }
        }
        return config.providers.firstOrNull {
            it.enabled && it.type == "openai" && it.baseUrl.isNotBlank() && it.apiKey.isNotBlank()
        }
    }
}

/** 供上层显式装配用（例如之后想给记忆库指定独立 provider）。 */
fun embeddingProviderFrom(baseUrl: String, apiKey: String, model: String): EmbeddingProvider? =
    if (baseUrl.isBlank() || apiKey.isBlank() || model.isBlank()) null
    else OpenAiCompatibleEmbeddingProvider(baseUrl, apiKey, model)

/** 记忆相关日志统一走 SafeLog（该对象目前只有 warn/error 两级），避免直接依赖 android.util.Log。 */
internal object MemoryLog {
    private const val TAG = "Memory"

    fun d(event: String) = SafeLog.warn(TAG, event)

    fun w(throwable: Throwable?, event: String) = SafeLog.warn(TAG, event, throwable)

    fun e(throwable: Throwable?, event: String) = SafeLog.error(TAG, event, throwable)
}
