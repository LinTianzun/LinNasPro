package com.linnaspro.app

import android.content.Context
import com.linnaspro.app.data.AppDatabase
import com.linnaspro.app.data.FavoriteEntity
import com.linnaspro.app.data.RecentEntity
import com.linnaspro.app.data.SearchEntity
import kotlinx.coroutines.runBlocking

/**
 * v1.8.0 本机偏好数据:收藏、最近访问、搜索历史。
 * 只存 vpath + 名称,不缓存文件内容;上限:最近 30 条、搜索历史 12 条。
 *
 * v1.8.37 起按「普通界面 / 保险箱」分库存储:两边的收藏与最近访问完全隔离,
 * 普通界面只看得到普通文件的数据,保险箱只看得到保险箱内的数据。
 *
 * Phase C2:存储从 SharedPreferences("linnas_user_prefs")迁到 Room
 * (favorite / recent / search 表);公开 API 与 scope 隔离语义不变。
 */
object FavoritesStore {
    private const val MAX_RECENT = 30
    private const val MAX_SEARCH = 12

    data class Ref(val vpath: String, val name: String, val isDir: Boolean = false)

    internal fun scopeOf(vault: Boolean) = if (vault) "vault" else "normal"

    private fun favDao(ctx: Context) = AppDatabase.get(ctx).favoriteDao()
    private fun recentDao(ctx: Context) = AppDatabase.get(ctx).recentDao()
    private fun searchDao(ctx: Context) = AppDatabase.get(ctx).searchDao()

    // ---- 收藏 ----
    fun favorites(ctx: Context, vault: Boolean = false): List<Ref> =
        runBlocking { favDao(ctx).list(scopeOf(vault)) }
            .sortedBy { it.ord }.map { Ref(it.vpath, it.name, it.isDir) }

    fun isFavorite(ctx: Context, vpath: String, vault: Boolean = false): Boolean =
        runBlocking { favDao(ctx).find(vpath, scopeOf(vault)) } != null

    /** 返回 true = 现在是收藏状态。 */
    fun toggleFavorite(ctx: Context, ref: Ref, vault: Boolean = false): Boolean {
        val scope = scopeOf(vault)
        val existing = runBlocking { favDao(ctx).find(ref.vpath, scope) }
        return if (existing != null) {
            runBlocking { favDao(ctx).delete(ref.vpath, scope) }
            false
        } else {
            val list = runBlocking { favDao(ctx).list(scope) }.sortedBy { it.ord }
            val order = list.minOfOrNull { it.ord } ?: 0
            runBlocking {
                favDao(ctx).upsert(
                    FavoriteEntity(
                        key = "$scope:${ref.vpath}", vpath = ref.vpath, name = ref.name,
                        isDir = ref.isDir, scope = scope, ord = order - 1,
                        updatedAt = System.currentTimeMillis(),
                    )
                )
            }
            true
        }
    }

    // ---- 最近访问 ----
    fun recents(ctx: Context, vault: Boolean = false): List<Ref> =
        runBlocking { recentDao(ctx).list(scopeOf(vault)) }
            .sortedBy { it.ord }.map { Ref(it.vpath, it.name, it.isDir) }

    fun touchRecent(ctx: Context, ref: Ref, vault: Boolean = false) {
        val scope = scopeOf(vault)
        runBlocking { recentDao(ctx).delete(ref.vpath, scope) }
        val existing = runBlocking { recentDao(ctx).list(scope) }.sortedBy { it.ord }
        val order = existing.minOfOrNull { it.ord } ?: 0
        runBlocking {
            recentDao(ctx).upsert(
                RecentEntity(
                    key = "$scope:${ref.vpath}", vpath = ref.vpath, name = ref.name,
                    isDir = ref.isDir, scope = scope, ord = order - 1,
                    updatedAt = System.currentTimeMillis(),
                )
            )
        }
        // 裁剪到上限
        val all = runBlocking { recentDao(ctx).list(scope) }.sortedBy { it.ord }
        val overflow = all.drop(MAX_RECENT)
        overflow.forEach { runBlocking { recentDao(ctx).delete(it.vpath, scope) } }
    }

    fun clearRecents(ctx: Context, vault: Boolean = false) =
        runBlocking { recentDao(ctx).clearScope(scopeOf(vault)) }

    // ---- 搜索历史(普通界面与保险箱共用,搜索只发生在普通界面) ----
    fun searchHistory(ctx: Context): List<String> =
        runBlocking { searchDao(ctx).list() }.sortedBy { it.ord }.map { it.query }

    fun addSearch(ctx: Context, q: String) {
        val query = q.trim()
        if (query.length < 2) return
        val dao = searchDao(ctx)
        val existing = runBlocking { dao.list() }.sortedBy { it.ord }
        runBlocking { dao.clearAll() }
        val order = existing.minOfOrNull { it.ord } ?: 0
        val newList = buildList {
            add(SearchEntity(query = query, ord = order - 1, updatedAt = System.currentTimeMillis()))
            // 已有条目保持相对顺序,去掉相同 query(大小写不敏感)
            existing.filterNot { it.query.equals(query, ignoreCase = true) }
                .forEach { add(it) }
        }.take(MAX_SEARCH)
        newList.forEach { runBlocking { dao.upsert(it) } }
    }

    fun clearSearch(ctx: Context) = runBlocking { searchDao(ctx).clearAll() }
}
