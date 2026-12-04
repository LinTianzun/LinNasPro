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
 *
 * C2 起这张表同时是「下载队列」的持久化载体:
 * [addedAt] 记录入队时间(先进先出排队),[lastAccess] 记录最近一次离线播放时间
 * (超出容量上限时按它从旧到新清理)。status 取值见 OfflineStore.ST_*。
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
    /** 入队时间(毫秒);0 = 历史数据,读取时按 0 排在最前。 */
    val addedAt: Long = 0L,
    /** 最近一次访问时间(毫秒):离线播放 / 打开缓存文件时刷新。 */
    val lastAccess: Long = 0L,
)

@Dao
interface OfflineDao {
    @Query("SELECT * FROM offline WHERE vpath = :vpath")
    fun get(vpath: String): OfflineEntity?

    @Query("SELECT * FROM offline")
    fun all(): List<OfflineEntity>

    /** 队列顺序:先入队的先下载。 */
    @Query("SELECT * FROM offline ORDER BY addedAt ASC, name ASC")
    fun allOrdered(): List<OfflineEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(e: OfflineEntity)

    @Query("DELETE FROM offline WHERE vpath = :vpath")
    fun delete(vpath: String)

    @Query("DELETE FROM offline")
    fun clearAll()

    @Query("SELECT COALESCE(SUM(bytes),0) FROM offline")
    fun totalBytes(): Long

    /** 已占用容量:完成项按最终大小,未完成项按已下载字节数。 */
    @Query("SELECT COALESCE(SUM(CASE WHEN status = 'done' THEN size ELSE bytes END),0) FROM offline")
    fun usedBytes(): Long

    /** 超限清理的候选:已完成的缓存,按最近访问时间从旧到新。 */
    @Query("SELECT * FROM offline WHERE status = 'done' ORDER BY lastAccess ASC, addedAt ASC")
    fun doneByLastAccess(): List<OfflineEntity>

    @Query("UPDATE offline SET lastAccess = :at WHERE vpath = :vpath")
    fun touch(vpath: String, at: Long)
}