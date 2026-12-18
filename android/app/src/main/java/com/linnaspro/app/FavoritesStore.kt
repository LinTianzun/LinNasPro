package com.linnaspro.app

import android.content.Context
import com.linnaspro.app.data.AppDatabase
import com.linnaspro.app.data.FavoriteEntity
import com.linnaspro.app.data.RecentEntity
import com.linnaspro.app.data.SearchEntity

/**
 * v1.8.0 本机偏好数据:收藏、最近访问、搜索历史。
 * 只存 vpath + 名称,不缓存文件内容;上限:最近 30 条、搜索历史 12 条。
 *
 * v1.8.37 起按「普通界面 / 保险箱」分库存储:两边的收藏与最近访问完全隔离,
 * 普通界面只看得到普通文件的数据,保险箱只看得到保险箱内的数据。
 *
 * Phase C2:存储从 SharedPreferences("linnas_user_prefs")迁到 Room
 * (favorite / recent / search 表);公开 API 与 scope 隔离语义不变。
 *
 * 全部为 suspend fun:Room 查询虽是本地 SQLite,但磁盘 IO 不应阻塞调用方
 * (此前在主线程 runBlocking,文件列表长按菜单 / 详情页加载时存在 ANR 风险)。
 * 调用方一律在协程作用域内调用(host.launch / lifecycleScope.launch 等)。
 */
object FavoritesStore {
    private const val MAX_RECENT = 30
    private const val MAX_SEARCH = 12

    data class Ref(val vpath: String, val name: String, val isDir: Boolean = false)

    internal fun scopeOf(vault: Boolean) = if (vault) "vault" else "normal"

    /**
     * N-A-3:把 server+user 作用域并入 scope,使收藏 / 最近访问在切换服务器或账号后互不串扰。
     *
     * 形如 "normal@<scopeKey>" / "vault@<scopeKey>",其中 <scopeKey> 来自 [ServerConfig.scopeKey]。
     * DAO 查询都按 `scope = :scope` 过滤,所以只要这里拼上作用域,既有查询语义不变,
     * 只是同 vpath 在不同 server+user 下会落到不同 scope 行。
     */
    private fun effectiveScope(vault: Boolean): String =
        "${scopeOf(vault)}@${ServerConfig.scopeKey()}"

    private fun favDao(ctx: Context) = AppDatabase.get(ctx).favoriteDao()
    private fun recentDao(ctx: Context) = AppDatabase.get(ctx).recentDao()
    private fun searchDao(ctx: Context) = AppDatabase.get(ctx).searchDao()

    // ---- 收藏 ----
    suspend fun favorites(ctx: Context, vault: Boolean = false): List<Ref> =
        favDao(ctx).list(effectiveScope(vault))
            .sortedBy { it.ord }.map { Ref(it.vpath, it.name, it.isDir) }

    suspend fun isFavorite(ctx: Context, vpath: String, vault: Boolean = false): Boolean =
        favDao(ctx).find(vpath, effectiveScope(vault)) != null

    /** 返回 true = 现在是收藏状态。 */
    suspend fun toggleFavorite(ctx: Context, ref: Ref, vault: Boolean = false): Boolean {
        val scope = effectiveScope(vault)
        val existing = favDao(ctx).find(ref.vpath, scope)
        return if (existing != null) {
            favDao(ctx).delete(ref.vpath, scope)
            false
        } else {
            val list = favDao(ctx).list(scope).sortedBy { it.ord }
            val order = list.minOfOrNull { it.ord } ?: 0
            favDao(ctx).upsert(
                FavoriteEntity(
                    key = "$scope:${ref.vpath}", vpath = ref.vpath, name = ref.name,
                    isDir = ref.isDir, scope = scope, ord = order - 1,
                    updatedAt = System.currentTimeMillis(),
                )
            )
            true
        }
    }

    /**
     * 直接设定收藏状态(幂等),供服务端收藏同步使用:
     * 先写服务端再回填本机缓存,离线时收藏页/菜单仍能看到上次状态。
     */
    suspend fun setFavorite(ctx: Context, ref: Ref, favorite: Boolean, vault: Boolean = false) {
        val scope = effectiveScope(vault)
        val dao = favDao(ctx)
        val existing = dao.find(ref.vpath, scope)
        if (favorite) {
            if (existing == null) {
                val list = dao.list(scope).sortedBy { it.ord }
                val order = list.minOfOrNull { it.ord } ?: 0
                dao.upsert(
                    FavoriteEntity(
                        key = "$scope:${ref.vpath}", vpath = ref.vpath, name = ref.name,
                        isDir = ref.isDir, scope = scope, ord = order - 1,
                        updatedAt = System.currentTimeMillis(),
                    )
                )
            }
        } else if (existing != null) {
            dao.delete(ref.vpath, scope)
        }
    }

    /** 用服务端列表整体覆盖本机缓存(新增的补上、服务端已删的删掉)。 */
    suspend fun replaceAll(ctx: Context, refs: List<Ref>, vault: Boolean = false) {
        val scope = effectiveScope(vault)
        val dao = favDao(ctx)
        val keep = refs.map { it.vpath }.toSet()
        dao.list(scope).filterNot { it.vpath in keep }.forEach { dao.delete(it.vpath, scope) }
        val existing = dao.list(scope).associateBy { it.vpath }
        var order = (dao.list(scope).minOfOrNull { it.ord } ?: 0)
        refs.forEach { ref ->
            if (existing[ref.vpath] == null) {
                order -= 1
                dao.upsert(
                    FavoriteEntity(
                        key = "$scope:${ref.vpath}", vpath = ref.vpath, name = ref.name,
                        isDir = ref.isDir, scope = scope, ord = order,
                        updatedAt = System.currentTimeMillis(),
                    )
                )
            }
        }
    }

    // ---- 最近访问 ----
    suspend fun recents(ctx: Context, vault: Boolean = false): List<Ref> =
        recentDao(ctx).list(effectiveScope(vault))
            .sortedBy { it.ord }.map { Ref(it.vpath, it.name, it.isDir) }

    suspend fun touchRecent(ctx: Context, ref: Ref, vault: Boolean = false) {
        val scope = effectiveScope(vault)
        recentDao(ctx).delete(ref.vpath, scope)
        val existing = recentDao(ctx).list(scope).sortedBy { it.ord }
        val order = existing.minOfOrNull { it.ord } ?: 0
        recentDao(ctx).upsert(
            RecentEntity(
                key = "$scope:${ref.vpath}", vpath = ref.vpath, name = ref.name,
                isDir = ref.isDir, scope = scope, ord = order - 1,
                updatedAt = System.currentTimeMillis(),
            )
        )
        // 裁剪到上限
        val all = recentDao(ctx).list(scope).sortedBy { it.ord }
        val overflow = all.drop(MAX_RECENT)
        overflow.forEach { recentDao(ctx).delete(it.vpath, scope) }
    }

    suspend fun clearRecents(ctx: Context, vault: Boolean = false) =
        recentDao(ctx).clearScope(effectiveScope(vault))

    // ---- 搜索历史(普通界面与保险箱共用,搜索只发生在普通界面) ----
    suspend fun searchHistory(ctx: Context): List<String> =
        searchDao(ctx).list().sortedBy { it.ord }.map { it.query }

    suspend fun addSearch(ctx: Context, q: String) {
        val query = q.trim()
        if (query.length < 2) return
        val dao = searchDao(ctx)
        val existing = dao.list().sortedBy { it.ord }
        dao.clearAll()
        val order = existing.minOfOrNull { it.ord } ?: 0
        val newList = buildList {
            add(SearchEntity(query = query, ord = order - 1, updatedAt = System.currentTimeMillis()))
            // 已有条目保持相对顺序,去掉相同 query(大小写不敏感)
            existing.filterNot { it.query.equals(query, ignoreCase = true) }
                .forEach { add(it) }
        }.take(MAX_SEARCH)
        newList.forEach { dao.upsert(it) }
    }

    suspend fun clearSearch(ctx: Context) = searchDao(ctx).clearAll()
}
