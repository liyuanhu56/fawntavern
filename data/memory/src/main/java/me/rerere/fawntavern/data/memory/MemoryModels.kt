package me.rerere.fawntavern.data.memory

/**
 * 记忆类型（三层记忆中的前两层；第三层"滚动摘要"由 SummarizeExtension 负责）。
 *
 * - [FACT]：稳定事实，不随时间衰减（角色设定、人物关系、用户偏好、世界规则）。
 * - [EPISODIC]：情节/事件记忆，带时间衰减（发生过的事、约定、情绪状态）。
 */
enum class MemoryType {
    FACT,
    EPISODIC,
    ;

    val storageName: String get() = name

    companion object {
        fun fromStorage(raw: String?): MemoryType =
            entries.firstOrNull { it.name.equals(raw?.trim(), ignoreCase = true) } ?: FACT
    }
}

/**
 * 一条记忆。[charKey] 为角色卡文件名，空串 = 对所有角色可见的全局记忆。
 * [embedding] 为空表示该条尚未向量化，检索时只走词法通道。
 */
data class MemoryRecord(
    val id: Long = 0L,
    val type: MemoryType = MemoryType.FACT,
    val content: String = "",
    val charKey: String = "",
    val sessionId: String = "",
    val pinned: Boolean = false,
    val createdAt: Long = 0L,
    val lastUsedAt: Long = 0L,
    val useCount: Int = 0,
    val embedding: List<Float> = emptyList(),
) {
    /** 脱敏后的短预览，供日志/列表展示。 */
    fun preview(limit: Int = 80): String =
        content.replace('\n', ' ').trim().let { if (it.length <= limit) it else it.take(limit) + "…" }
}

/** 一次召回的中间结果：命中记录 + 归一化得分（仅用于排序与日志，不进入提示）。 */
data class MemoryHit(
    val record: MemoryRecord,
    val score: Double,
    val lexical: Double = 0.0,
    val vector: Double = 0.0,
    val decay: Double = 1.0,
)
