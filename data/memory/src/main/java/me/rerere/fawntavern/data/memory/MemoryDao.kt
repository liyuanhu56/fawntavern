package me.rerere.fawntavern.data.memory

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** 记忆表读写。检索排序在 Kotlin 侧完成（见 [MemoryRetriever]），SQL 只做取数与写回。 */
@Dao
interface MemoryDao {

    @Insert
    suspend fun insert(entity: MemoryEntity): Long

    @Update
    suspend fun update(entity: MemoryEntity)

    @Query("SELECT * FROM memories ORDER BY pinned DESC, createdAt DESC, id DESC")
    fun observeAll(): Flow<List<MemoryEntity>>

    /** 全量候选（按钉住优先 + 时间倒序）；检索前给一个上限，避免长列表拖慢每轮生成。 */
    @Query("SELECT * FROM memories ORDER BY pinned DESC, createdAt DESC, id DESC LIMIT :limit")
    suspend fun candidates(limit: Int): List<MemoryEntity>

    @Query("SELECT * FROM memories WHERE pinned = 1 ORDER BY createdAt DESC, id DESC")
    suspend fun pinned(): List<MemoryEntity>

    @Query("SELECT COUNT(*) FROM memories")
    suspend fun count(): Int

    @Query("SELECT id FROM memories WHERE content = :content AND type = :type AND charKey = :charKey LIMIT 1")
    suspend fun findDuplicate(content: String, type: String, charKey: String): Long?

    @Query("UPDATE memories SET pinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: Long, pinned: Boolean)

    @Query("UPDATE memories SET lastUsedAt = :now, useCount = useCount + 1 WHERE id IN (:ids)")
    suspend fun markUsed(ids: List<Long>, now: Long)

    @Query("DELETE FROM memories WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM memories")
    suspend fun deleteAll()

    /** 给仍为空向量的条目补向量时使用。 */
    @Query("SELECT * FROM memories WHERE embedding = '' ORDER BY id DESC LIMIT :limit")
    suspend fun withoutEmbedding(limit: Int): List<MemoryEntity>
}
