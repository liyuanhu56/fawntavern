package me.rerere.fawntavern.data.memory

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** 一次召回的结果：注入文本 + 调试行 + 命中数。 */
data class MemoryRecall(
    val block: String = "",
    val debug: String = "",
    val count: Int = 0,
) {
    val hasContent: Boolean get() = block.isNotBlank()
}

/**
 * 记忆库门面：Room 持久化 + 设置存储 + 检索装配。
 *
 * 采用项目既有范式（`object` + Context 参数，无 DI 容器）：App 启动时 [init] 一次，
 * 之后扩展（platform 层）与 UI（app 层）都不必再持有 Context。
 */
object MemoryStore {
    /** 「想起」的时间窗：这一轮生成前后 90 秒内被召回的条目都算。 */
    const val RECALL_WINDOW_MS = 90_000L

    /** 扫描上限：记忆库大时也不会拖慢渲染。 */
    private const val MAX_RECALL_SCAN = 500

    @Volatile
    private var app: Context? = null

    /** 应用启动时调用一次（见 AndroidChatFeatureDependencies 的 initialize）。 */
    fun init(context: Context) {
        app = context.applicationContext
    }

    private fun requireContext(): Context =
        app ?: error("MemoryStore.init(context) 尚未调用（应在应用启动时初始化）")

    private fun prefs(): SharedPreferences =
        requireContext().getSharedPreferences("memory_rag", Context.MODE_PRIVATE)

    private fun dao() = MemoryDatabase.get(requireContext()).dao()

    // ── 设置 ──

    val settings: MemorySettings get() = MemorySettingsStore.get(prefs())

    fun updateSettings(transform: (MemorySettings) -> MemorySettings) {
        MemorySettingsStore.set(prefs(), transform(settings))
    }

    // ── 读写 ──

    fun observeRecords(): Flow<List<MemoryRecord>> =
        dao().observeAll().map { rows -> rows.map { it.toRecord() } }

    suspend fun records(limit: Int = MemoryRetriever.MAX_CANDIDATES): List<MemoryRecord> =
        withContext(Dispatchers.IO) { dao().candidates(limit).map { it.toRecord() } }

    /** 写入一条；同 type+charKey+content 已存在时忽略（返回既有 id），避免抽取器重复灌库。 */
    suspend fun add(record: MemoryRecord): Long = withContext(Dispatchers.IO) {
        val now = if (record.createdAt > 0) record.createdAt else System.currentTimeMillis()
        val existing = dao().findDuplicate(record.content.trim(), record.type.storageName, record.charKey)
        if (existing != null) return@withContext existing
        dao().insert(MemoryEntity.from(record.copy(createdAt = now, lastUsedAt = if (record.lastUsedAt > 0) record.lastUsedAt else now)))
    }

    suspend fun setPinned(id: Long, pinned: Boolean) = withContext(Dispatchers.IO) {
        dao().setPinned(id, pinned)
    }

    suspend fun delete(id: Long) = withContext(Dispatchers.IO) { dao().delete(id) }

    suspend fun clear() = withContext(Dispatchers.IO) { dao().deleteAll() }

    suspend fun count(): Int = withContext(Dispatchers.IO) { dao().count() }

    /**
     * 最近被召回过的条目（按 lastUsedAt 倒序）。
     *
     * 召回时 [markUsed] 会更新 lastUsedAt，因此"最近 N 分钟内被召回"就是
     * 这一轮想起的东西 —— UI 用它渲染「想起」标签行，无需扩展写消息。
     */
    suspend fun recentlyRecalled(
        sinceMs: Long = System.currentTimeMillis() - RECALL_WINDOW_MS,
        charKey: String = "",
        limit: Int = 8,
    ): List<MemoryRecord> = withContext(Dispatchers.IO) {
        dao().candidates(MAX_RECALL_SCAN)
            .asSequence()
            .map { it.toRecord() }
            .filter { it.lastUsedAt >= sinceMs }
            .filter { charKey.isBlank() || it.charKey.isEmpty() || it.charKey == charKey }
            .sortedByDescending { it.lastUsedAt }
            .take(limit)
            .toList()
    }

    /** 命中后更新 lastUsedAt/useCount（AI 侧自动维护，不打扰用户）。 */
    suspend fun markUsed(ids: List<Long>) {
        if (ids.isEmpty()) return
        withContext(Dispatchers.IO) { dao().markUsed(ids, System.currentTimeMillis()) }
    }

    // ── 检索 ──

    /**
     * 召回 + 渲染。[charKey] 为当前角色卡文件名（空 = 普通聊天）。
     * 全程 try/catch：检索失败不能拖垮生成流程。
     */
    suspend fun recall(query: String, charKey: String): MemoryRecall {
        val s = settings
        if (!s.enabled) return MemoryRecall()
        var usedIds: List<Long> = emptyList()
        val result = try {
            val records = records()
            if (records.isEmpty()) return MemoryRecall()
            val provider: EmbeddingProvider? =
                if (s.embeddingEnabled) EmbeddingProviderFactory.create(requireContext(), s.embeddingModel) else null
            val effective = MemoryRetriever(provider)
            val hits = effective.retrieve(query, records, s, charKey)
            usedIds = hits.map { it.record.id }
            MemoryRecall(
                block = effective.format(hits),
                debug = effective.debugLine(hits),
                count = hits.size,
            )
        } catch (t: Throwable) {
            MemoryLog.w(t, "recall_failed")
            MemoryRecall()
        }
        if (usedIds.isNotEmpty()) runCatching { markUsed(usedIds) }
        return result
    }

    /** 补向量：给还没有 embedding 的条目批量嵌入（语义通道开启后调用一次）。 */
    suspend fun backfillEmbeddings(): Int = withContext(Dispatchers.IO) {
        val s = settings
        if (!s.embeddingEnabled) return@withContext 0
        val provider = EmbeddingProviderFactory.create(requireContext(), s.embeddingModel)
            ?: return@withContext 0
        var done = 0
        while (true) {
            val batch = dao().withoutEmbedding(32)
            if (batch.isEmpty()) break
            for (row in batch) {
                val vector = runCatching { provider.embed(listOf(row.content)).firstOrNull() }.getOrNull()
                    ?: continue
                dao().update(row.copy(embedding = VectorMath.encode(vector)))
                done++
            }
            if (batch.size < 32) break
        }
        done
    }
}
