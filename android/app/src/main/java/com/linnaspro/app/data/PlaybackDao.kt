package com.linnaspro.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * 续播记忆表:按 vpath 记录上次播放位置(与 PlaybackStore 的 SharedPreferences 键一一对应)。
 */
@Entity(tableName = "playback")
data class PlaybackEntity(
    @PrimaryKey val vpath: String,
    val positionMs: Long,
    val durationMs: Long,
    val timestampMs: Long,
)

@Dao
interface PlaybackDao {
    @Query("SELECT * FROM playback WHERE vpath = :vpath")
    fun get(vpath: String): PlaybackEntity?

    @Query("SELECT * FROM playback")
    fun all(): List<PlaybackEntity>

    /** 批量读取:列表页进入目录时一次取回,避免每绑定一行就查一次库(AND-P-04)。 */
    @Query("SELECT * FROM playback WHERE vpath IN (:vpaths)")
    fun getMany(vpaths: List<String>): List<PlaybackEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(e: PlaybackEntity)

    @Query("DELETE FROM playback WHERE vpath = :vpath")
    fun delete(vpath: String)

    @Query("SELECT * FROM playback")
    fun observeAll(): Flow<List<PlaybackEntity>>
}
