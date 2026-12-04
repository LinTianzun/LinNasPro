package com.linnaspro.app.ui.search

import android.content.Context
import org.json.JSONArray

/** V6 搜索页的本地搜索历史(最多 8 条,最新在前;支持整条清空与单条删除)。 */
object SearchHistory {
    private const val PREFS = "search_history"
    private const val KEY = "items"
    private const val MAX = 8

    fun list(ctx: Context): List<String> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
        }.getOrDefault(emptyList())
    }

    fun add(ctx: Context, q: String) {
        val t = q.trim()
        if (t.isEmpty()) return
        val next = (listOf(t) + list(ctx).filterNot { it.equals(t, ignoreCase = true) }).take(MAX)
        write(ctx, next)
    }

    /** 删除单条历史(找不到时不做任何改动)。 */
    fun remove(ctx: Context, q: String) {
        val items = list(ctx)
        if (items.none { it == q }) return
        write(ctx, items.filterNot { it == q })
    }

    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }

    private fun write(ctx: Context, items: List<String>) {
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }
}
