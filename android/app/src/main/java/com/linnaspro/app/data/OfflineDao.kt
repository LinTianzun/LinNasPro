package com.linnaspro.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * 离线缓存登记表:按 vpath 记录进度与状态(与 OfflineStore 的 SharedPreferences 键一一对应)。
 * 文件本身仍在 getExternalFilesDir("offline"),表只存元数据。
 */
@Entity(tableName = "offline")
data class OfflineEntity(
    @PrimaryKey val vpath: String,
    val name: String,
    val size: Long,
    val bytes: Long,
    val status: String,
    val msg: String,
    val taskId: String,
    val speedBps: Long,
    val savedUri: String,
)

@Dao
interface OfflineDao {
    @Query("SELECT * FROM offline WHERE vpath = :vpath")
    fun get(vpath: String): OfflineEntity?

    @Query("SELECT * FROM offline")
    fun all(): List<OfflineEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(e: OfflineEntity)

    @Query("DELETE FROM offline WHERE vpath = :vpath")
    fun delete(vpath: String)

    @Query("DELETE FROM offline")
    fun clearAll()

    @Query("SELECT COALESCE(SUM(bytes),0) FROM offline")
    fun totalBytes(): Long
}
