package me.rerere.fawntavern.data.memory

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 记忆条目。刻意用独立库（memories.db）而非并入 ChatDatabase：这样未来给 ChatDatabase
 * 加 schema 迁移时不用担心牵连记忆表，也便于单独清理。
 */
@Entity(tableName = "memories")
data class MemoryEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    /** [MemoryType] 的 name；旧数据库里脏值按 FACT 兜底。 */
    val type: String = MemoryType.FACT.name,
    val content: String = "",
    /** 角色卡文件名；"" = 全局。 */
    @ColumnInfo(name = "charKey", defaultValue = "")
    val charKey: String = "",
    /** 抽取来源会话，便于回溯；手工添加时为空。 */
    @ColumnInfo(name = "sessionId", defaultValue = "")
    val sessionId: String = "",
    @ColumnInfo(defaultValue = "0")
    val pinned: Boolean = false,
    val createdAt: Long = 0L,
    val lastUsedAt: Long = 0L,
    @ColumnInfo(defaultValue = "0")
    val useCount: Int = 0,
    /** 向量：紧凑 JSON 数字串（"0.12,-0.4"），空 = 未向量化。 */
    @ColumnInfo(defaultValue = "")
    val embedding: String = "",
) {
    fun toRecord(): MemoryRecord = MemoryRecord(
        id = id,
        type = MemoryType.fromStorage(type),
        content = content,
        charKey = charKey,
        sessionId = sessionId,
        pinned = pinned,
        createdAt = createdAt,
        lastUsedAt = lastUsedAt,
        useCount = useCount,
        embedding = VectorMath.decode(embedding),
    )

    companion object {
        fun from(record: MemoryRecord): MemoryEntity = MemoryEntity(
            id = record.id,
            type = record.type.storageName,
            content = record.content,
            charKey = record.charKey,
            sessionId = record.sessionId,
            pinned = record.pinned,
            createdAt = record.createdAt,
            lastUsedAt = record.lastUsedAt,
            useCount = record.useCount,
            embedding = VectorMath.encode(record.embedding),
        )
    }
}
