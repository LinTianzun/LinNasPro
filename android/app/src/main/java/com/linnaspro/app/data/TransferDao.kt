package com.linnaspro.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query

/**
 * 统一传输任务表:记录「下载 / 打包下载」任务的进度与结果
 * (与 TransferStore 的 SharedPreferences 键一一对应,主键为任务 id)。
 */
@Entity(tableName = "transfer")
data class TransferEntity(
    @PrimaryKey val id: String,
    val title: String,
    val url: String,
    val fileName: String,
    val kind: String,
    val treeUri: String,
    val total: Long,
    val done: Long,
    val state: String,
    val error: String,
    val localUri: String,
    val mime: String,
    val createdAt: Long,
    val speedBps: Long,
    val updatedAt: Long,
)

@Dao
interface TransferDao {
    @Query("SELECT * FROM transfer WHERE id = :id")
    fun get(id: String): TransferEntity?

    @Query("SELECT * FROM transfer")
    fun all(): List<TransferEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(e: TransferEntity)

    @Query("DELETE FROM transfer WHERE id = :id")
    fun delete(id: String)

    @Query("DELETE FROM transfer WHERE state IN ('done','cancelled','failed')")
    fun clearFinished()
}
