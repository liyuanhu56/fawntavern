package me.rerere.fawntavern.data.memory

/**
 * 记忆/RAG 设置。默认值对齐 rikkahub-sillytavern 的 `Assistant.kt` 记忆字段：
 * 开箱即用（enabled + 自动抽取 + ragLimit 6 + 阈值 0.2），语义通道默认关（省 embedding 费用）。
 */
data class MemorySettings(
    /** 总开关：关掉后不注入、不抽取。 */
    val enabled: Boolean = true,
    /** 单轮最多注入的记忆条数（rikkahub 的 ragLimit）。 */
    val ragLimit: Int = 6,
    /** 相似度下限；越高越只取强相关片段（rikkahub 的 ragSimilarityThreshold）。 */
    val similarityThreshold: Float = 0.2f,
    /** 注入文本的 token 预算上限（超出则按序丢弃尾部）。 */
    val tokenBudget: Int = 800,
    /** EPISODIC 记忆的时间衰减半衰期（天）；越大衰减越慢。 */
    val episodicHalfLifeDays: Float = 14f,
    /** 自动抽取新记忆（关掉后只召回、不写入）。 */
    val autoExtract: Boolean = true,
    /**
     * 抽取时机：true = 跟着压缩走（摘要扩展折叠掉一段历史后才抽，
     * 记的是"已离开上下文但值得记住的事"，噪音低，与 cicatavern 同款）；
     * false = 每轮生成后都抽（更及时，但记忆库容易灌水）。
     */
    val extractOnCompact: Boolean = true,
    /** 抽取用模型；空 = 跟随当前会话模型。 */
    val extractionModelId: String = "",
    /** 是否启用语义通道（需要 embedding 提供商）。 */
    val embeddingEnabled: Boolean = false,
    /** OpenAI 兼容 embedding 模型名。 */
    val embeddingModel: String = "",
    /** 记忆默认归属角色（新记忆写入时的 charKey）；空 = 全局。 */
    val defaultCharKey: String = "",
    /** 检索时是否只看当前角色 + 全局；关 = 全库。 */
    val charScoped: Boolean = true,
    /** 输出召回日志（Prompt 日志/排障用）。 */
    val logging: Boolean = false,
) {
    val clamping: MemorySettings
        get() = copy(
            ragLimit = ragLimit.coerceIn(1, 20),
            tokenBudget = tokenBudget.coerceIn(100, 8000),
            similarityThreshold = similarityThreshold.coerceIn(0f, 0.95f),
            episodicHalfLifeDays = episodicHalfLifeDays.coerceIn(1f, 365f),
        )
}

/** 设置持久化：SharedPreferences 扁平键（对齐 `PreferencesStore` 范式）。 */
object MemorySettingsStore {

    private const val PREFS = "memory_rag"
    private const val K_ENABLED = "enabled"
    private const val K_RAG_LIMIT = "ragLimit"
    private const val K_THRESHOLD = "similarityThreshold"
    private const val K_TOKEN_BUDGET = "tokenBudget"
    private const val K_HALF_LIFE = "episodicHalfLifeDays"
    private const val K_AUTO_EXTRACT = "autoExtract"
    private const val K_EXTRACT_ON_COMPACT = "extractOnCompact"
    private const val K_EXTRACTION_MODEL = "extractionModelId"
    private const val K_EMBEDDING_ENABLED = "embeddingEnabled"
    private const val K_EMBEDDING_MODEL = "embeddingModel"
    private const val K_DEFAULT_CHAR_KEY = "defaultCharKey"
    private const val K_CHAR_SCOPED = "charScoped"
    private const val K_LOGGING = "logging"

    fun get(prefs: android.content.SharedPreferences): MemorySettings {
        val defaults = MemorySettings()
        return MemorySettings(
            enabled = prefs.getBoolean(K_ENABLED, defaults.enabled),
            ragLimit = prefs.getInt(K_RAG_LIMIT, defaults.ragLimit),
            similarityThreshold = prefs.getFloat(K_THRESHOLD, defaults.similarityThreshold),
            tokenBudget = prefs.getInt(K_TOKEN_BUDGET, defaults.tokenBudget),
            episodicHalfLifeDays = prefs.getFloat(K_HALF_LIFE, defaults.episodicHalfLifeDays),
            autoExtract = prefs.getBoolean(K_AUTO_EXTRACT, defaults.autoExtract),
            extractOnCompact = prefs.getBoolean(K_EXTRACT_ON_COMPACT, defaults.extractOnCompact),
            extractionModelId = prefs.getString(K_EXTRACTION_MODEL, defaults.extractionModelId) ?: "",
            embeddingEnabled = prefs.getBoolean(K_EMBEDDING_ENABLED, defaults.embeddingEnabled),
            embeddingModel = prefs.getString(K_EMBEDDING_MODEL, defaults.embeddingModel) ?: "",
            defaultCharKey = prefs.getString(K_DEFAULT_CHAR_KEY, defaults.defaultCharKey) ?: "",
            charScoped = prefs.getBoolean(K_CHAR_SCOPED, defaults.charScoped),
            logging = prefs.getBoolean(K_LOGGING, defaults.logging),
        ).clamping
    }

    fun set(prefs: android.content.SharedPreferences, settings: MemorySettings) {
        val s = settings.clamping
        prefs.edit()
            .putBoolean(K_ENABLED, s.enabled)
            .putInt(K_RAG_LIMIT, s.ragLimit)
            .putFloat(K_THRESHOLD, s.similarityThreshold)
            .putInt(K_TOKEN_BUDGET, s.tokenBudget)
            .putFloat(K_HALF_LIFE, s.episodicHalfLifeDays)
            .putBoolean(K_AUTO_EXTRACT, s.autoExtract)
            .putBoolean(K_EXTRACT_ON_COMPACT, s.extractOnCompact)
            .putString(K_EXTRACTION_MODEL, s.extractionModelId)
            .putBoolean(K_EMBEDDING_ENABLED, s.embeddingEnabled)
            .putString(K_EMBEDDING_MODEL, s.embeddingModel)
            .putString(K_DEFAULT_CHAR_KEY, s.defaultCharKey)
            .putBoolean(K_CHAR_SCOPED, s.charScoped)
            .putBoolean(K_LOGGING, s.logging)
            .apply()
    }
}
