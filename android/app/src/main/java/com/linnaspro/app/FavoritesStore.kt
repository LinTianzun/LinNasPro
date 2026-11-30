package com.linnaspro.app

import android.content.Context
import org.json.JSONArray

/**
 * v1.8.0 本机偏好数据:收藏、最近访问、搜索历史。
 * 只存 vpath + 名称,不缓存文件内容;上限:最近 30 条、搜索历史 12 条。
 *
 * v1.8.37 起按「普通界面 / 保险箱」分库存储:两边的收藏与最近访问完全隔离,
 * 普通界面只看得到普通文件的数据,保险箱只看得到保险箱内的数据。
 */
object FavoritesStore {
    private const val PREF = "linnas_user_prefs"
    private const val K_FAV = "favorites"
    private const val K_RECENT = "recent"
    private const val K_FAV_VAULT = "favorites_vault"
    private const val K_RECENT_VAULT = "recent_vault"
    private const val K_SEARCH = "search_history"
    private const val MAX_RECENT = 30
    private const val MAX_SEARCH = 12

    data class Ref(val vpath: String, val name: String, val isDir: Boolean = false)

    private fun sp(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /** 返回 (收藏键, 最近键)。普通界面与保险箱必须使用不同的键,避免数据互相串。 */
    internal fun scopeKeys(vault: Boolean): Pair<String, String> =
        if (vault) K_FAV_VAULT to K_RECENT_VAULT else K_FAV to K_RECENT

    private fun favKey(vault: Boolean) = scopeKeys(vault).first
    private fun recentKey(vault: Boolean) = scopeKeys(vault).second

    // ---- 收藏 ----
    fun favorites(ctx: Context, vault: Boolean = false): List<Ref> =
        decode(sp(ctx).getString(favKey(vault), null))

    fun isFavorite(ctx: Context, vpath: String, vault: Boolean = false): Boolean =
        favorites(ctx, vault).any { it.vpath == vpath }

    /** 返回 true = 现在是收藏状态。 */
    fun toggleFavorite(ctx: Context, ref: Ref, vault: Boolean = false): Boolean {
        val key = favKey(vault)
        val list = favorites(ctx, vault).toMutableList()
        val idx = list.indexOfFirst { it.vpath == ref.vpath }
        return if (idx >= 0) {
            list.removeAt(idx); save(ctx, key, list); false
        } else {
            list.add(0, ref); save(ctx, key, list); true
        }
    }

    // ---- 最近访问 ----
    fun recents(ctx: Context, vault: Boolean = false): List<Ref> =
        decode(sp(ctx).getString(recentKey(vault), null))

    fun touchRecent(ctx: Context, ref: Ref, vault: Boolean = false) {
        val list = recents(ctx, vault).filterNot { it.vpath == ref.vpath }.toMutableList()
        list.add(0, ref)
        save(ctx, recentKey(vault), list.take(MAX_RECENT))
    }

    fun clearRecents(ctx: Context, vault: Boolean = false) =
        sp(ctx).edit().remove(recentKey(vault)).apply()

    // ---- 搜索历史(普通界面与保险箱共用,搜索只发生在普通界面) ----
    fun searchHistory(ctx: Context): List<String> = try {
        val arr = JSONArray(sp(ctx).getString(K_SEARCH, "[]") ?: "[]")
        (0 until arr.length()).map { arr.getString(it) }
    } catch (_: Exception) {
        emptyList()
    }

    fun addSearch(ctx: Context, q: String) {
        val query = q.trim()
        if (query.length < 2) return
        val list = searchHistory(ctx).filterNot { it.equals(query, ignoreCase = true) }.toMutableList()
        list.add(0, query)
        val arr = JSONArray()
        list.take(MAX_SEARCH).forEach { arr.put(it) }
        sp(ctx).edit().putString(K_SEARCH, arr.toString()).apply()
    }

    fun clearSearch(ctx: Context) = sp(ctx).edit().remove(K_SEARCH).apply()

    // ---- 编解码 ----
    private fun save(ctx: Context, key: String, list: List<Ref>) {
        val arr = JSONArray()
        for (r in list) {
            arr.put(org.json.JSONObject().put("v", r.vpath).put("n", r.name).put("d", r.isDir))
        }
        sp(ctx).edit().putString(key, arr.toString()).apply()
    }

    private fun decode(raw: String?): List<Ref> = try {
        val arr = JSONArray(raw ?: "[]")
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            Ref(o.optString("v"), o.optString("n"), o.optBoolean("d"))
        }
    } catch (_: Exception) {
        emptyList()
    }
}
