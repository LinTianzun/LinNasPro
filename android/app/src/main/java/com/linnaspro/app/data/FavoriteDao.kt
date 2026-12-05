package com.linnaspro.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import com.linnaspro.app.delete

/**
 * 收藏/最近访问条目表。普通界面与保险箱用 [scope] 隔离("normal" / "vault")。
 * [order] 为列表内顺序(0 = 最新);收藏与最近各成一组。
 *
 * 全部 suspend:Room 会把这些调用派发到后台线程执行,调用方(FavoritesStore 等)
 * 无需再自行 runBlocking / 切线程。
 */
@Entity(tableName = "favorite")
data class FavoriteEntity(
    @PrimaryKey val key: String,
    val vpath: String,
    val name: String,
    val isDir: Boolean,
    /** "normal" / "vault" */
    val scope: String,
    /** 列表内顺序(0 = 最新);`order` 是 SQL 保留字,故用 ord。 */
    val ord: Int,
    val updatedAt: Long,
)

@Dao
interface FavoriteDao {
    @Query("SELECT * FROM favorite WHERE scope = :scope ORDER BY ord ASC")
    suspend fun list(scope: String): List<FavoriteEntity>

    @Query("SELECT * FROM favorite WHERE vpath = :vpath AND scope = :scope LIMIT 1")
    suspend fun find(vpath: String, scope: String): FavoriteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: FavoriteEntity)

    @Query("DELETE FROM favorite WHERE vpath = :vpath AND scope = :scope")
    suspend fun delete(vpath: String, scope: String)

    @Query("DELETE FROM favorite WHERE scope = :scope")
    suspend fun clearScope(scope: String)

    @Query("DELETE FROM favorite")
    suspend fun clearAll()
}

/** 最近访问条目表(同上,独立成表以便分页/统计)。 */
@Entity(tableName = "recent")
data class RecentEntity(
    @PrimaryKey val key: String,
    val vpath: String,
    val name: String,
    val isDir: Boolean,
    val scope: String,
    /** 列表内顺序(0 = 最新);`order` 是 SQL 保留字,故用 ord。 */
    val ord: Int,
    val updatedAt: Long,
)

@Dao
interface RecentDao {
    @Query("SELECT * FROM recent WHERE scope = :scope ORDER BY ord ASC")
    suspend fun list(scope: String): List<RecentEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: RecentEntity)

    @Query("DELETE FROM recent WHERE vpath = :vpath AND scope = :scope")
    suspend fun delete(vpath: String, scope: String)

    @Query("DELETE FROM recent WHERE scope = :scope")
    suspend fun clearScope(scope: String)
}

/** 搜索历史条目表(普通界面与保险箱共用)。 */
@Entity(tableName = "search")
data class SearchEntity(
    @PrimaryKey val query: String,
    /** 列表内顺序(0 = 最新);`order` 是 SQL 保留字,故用 ord。 */
    val ord: Int,
    val updatedAt: Long,
)

@Dao
interface SearchDao {
    @Query("SELECT * FROM search ORDER BY ord ASC")
    suspend fun list(): List<SearchEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: SearchEntity)

    @Query("DELETE FROM search")
    suspend fun clearAll()
}
