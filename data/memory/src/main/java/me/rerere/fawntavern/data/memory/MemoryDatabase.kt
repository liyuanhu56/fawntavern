package me.rerere.fawntavern.data.memory

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/** 记忆库数据库。版本 1，schema 不入导出集（独立库，随主库一起备份/恢复）。 */
@Database(entities = [MemoryEntity::class], version = 1, exportSchema = false)
internal abstract class MemoryDatabase : RoomDatabase() {

    abstract fun dao(): MemoryDao

    companion object {
        const val NAME = "memories.db"

        @Volatile
        private var instance: MemoryDatabase? = null

        fun get(context: Context): MemoryDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(
                context.applicationContext,
                MemoryDatabase::class.java,
                NAME,
            ).build().also { instance = it }
        }
    }
}
