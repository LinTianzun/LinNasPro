package com.linnaspro.app.ui.doc

import android.content.Context
import com.linnaspro.app.R
import org.json.JSONArray
import org.json.JSONObject

/** 一条持久化的文档书签 / 书单条目(vpath + 阅读位置)。 */
data class DocSaved(
    val vpath: String,
    val name: String,
    val page: Int = 0,
    val pct: Int = 0,
    val size: Long = 0,
    val modTime: Long = 0,
    /** 条目最后更新时间(毫秒),跨设备书单同步保留该时间。 */
    val at: Long = 0,
)

/**
 * 文档阅读器本地持久化:书签、多书单、每篇文档的阅读进度。
 * 使用应用私有 SharedPreferences(JSON 字符串),不涉及账号敏感信息。
 */
class DocReaderStore(context: Context) {
    private val appCtx = context.applicationContext
    private val prefs = appCtx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    fun loadBookmarks(): List<DocSaved> = parseItems(prefs.getString(KEY_BOOKMARKS, null))

    fun saveBookmarks(list: List<DocSaved>) {
        prefs.edit().putString(KEY_BOOKMARKS, itemsToJson(list)).apply()
    }

    /** 读取全部书单;仅当新结构(KEY_LISTS)从未写入过时,才把旧版单一书单迁移为「我的书单」。 */
    fun loadBookLists(): List<DocBookList> {
        val raw = prefs.getString(KEY_LISTS, null)
        // 已写入过书单结构(哪怕用户删空成 [])就不再回退旧数据,否则删除最后一个书单会把旧书单复活。
        if (raw != null) return parseLists(raw)
        val legacy = parseItems(prefs.getString(KEY_SHELF_LEGACY, null))
        if (legacy.isEmpty()) return emptyList()
        return listOf(
            DocBookList(
                id = "legacy-shelf",
                name = appCtx.getString(R.string.doc_default_booklist),
                createdAt = System.currentTimeMillis(),
                items = legacy,
                updatedAt = legacy.maxOfOrNull { it.at } ?: 0L,
            ),
        )
    }

    fun saveBookLists(lists: List<DocBookList>) {
        prefs.edit().putString(KEY_LISTS, listsToJson(lists)).apply()
    }

    /** 读取某篇文档上次停下来时的页码(0-based,0 表示未记录)。 */
    fun pageFor(vpath: String): Int {
        val all = parseProgress(prefs.getString(KEY_PROGRESS, null))
        return all.optJSONObject(vpath)?.optInt("page", 0) ?: 0
    }

    fun pctFor(vpath: String): Int {
        val all = parseProgress(prefs.getString(KEY_PROGRESS, null))
        return all.optJSONObject(vpath)?.optInt("pct", 0) ?: 0
    }

    fun saveProgress(vpath: String, page: Int, pct: Int) {
        if (vpath.isEmpty()) return
        val all = parseProgress(prefs.getString(KEY_PROGRESS, null))
        all.put(
            vpath,
            JSONObject()
                .put("page", page.coerceAtLeast(0))
                .put("pct", pct.coerceIn(0, 100))
                .put("at", System.currentTimeMillis()),
        )
        // 只保留最近 200 条,避免本地偏好无限增长。
        if (all.length() > 200) {
            val entries = all.keys().asSequence().map { it to (all.optJSONObject(it)?.optLong("at") ?: 0L) }
                .sortedByDescending { it.second }.toList()
            entries.drop(200).forEach { all.remove(it.first) }
        }
        prefs.edit().putString(KEY_PROGRESS, all.toString()).apply()
    }

    private fun parseLists(raw: String?): List<DocBookList> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id", "")
                    val name = o.optString("name", "").trim()
                    if (id.isEmpty() || name.isEmpty()) continue
                    val items = parseItemsArray(o.optJSONArray("items"))
                    if (any { it.id == id || it.name.equals(name, ignoreCase = true) }) continue
                    add(DocBookList(id = id, name = name.take(DocBookLists.NAME_MAX), createdAt = o.optLong("createdAt", 0), updatedAt = o.optLong("updatedAt", 0), items = items))
                    if (size >= DocBookLists.MAX_LISTS) break
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseItems(raw: String?): List<DocSaved> {
        if (raw.isNullOrBlank()) return emptyList()
        return try {
            parseItemsArray(JSONArray(raw))
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseItemsArray(arr: JSONArray?): List<DocSaved> {
        if (arr == null) return emptyList()
        val seen = HashSet<String>()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val vp = o.optString("vpath", "")
                if (vp.isEmpty() || !seen.add(vp)) continue
                add(
                    DocSaved(
                        vpath = vp,
                        name = o.optString("name", vp.substringAfterLast('/')),
                        page = o.optInt("page", 0),
                        pct = o.optInt("pct", 0),
                        size = o.optLong("size", 0),
                        modTime = o.optLong("modTime", 0),
                        at = o.optLong("at", 0),
                    ),
                )
                if (size >= DocBookLists.MAX_ITEMS) break
            }
        }
    }

    private fun itemToJson(d: DocSaved): JSONObject = JSONObject()
        .put("vpath", d.vpath)
        .put("name", d.name)
        .put("page", d.page)
        .put("pct", d.pct)
        .put("size", d.size)
        .put("modTime", d.modTime)
        .put("at", d.at)

    private fun itemsToJson(list: List<DocSaved>): String {
        val arr = JSONArray()
        list.take(DocBookLists.MAX_ITEMS).forEach { arr.put(itemToJson(it)) }
        return arr.toString()
    }

    private fun listsToJson(lists: List<DocBookList>): String {
        val arr = JSONArray()
        lists.take(DocBookLists.MAX_LISTS).forEach { l ->
            val items = JSONArray()
            l.items.take(DocBookLists.MAX_ITEMS).forEach { items.put(itemToJson(it)) }
            arr.put(
                JSONObject()
                    .put("id", l.id)
                    .put("name", l.name)
                    .put("createdAt", l.createdAt)
                    .put("updatedAt", l.updatedAt)
                    .put("items", items),
            )
        }
        return arr.toString()
    }

    private fun parseProgress(raw: String?): JSONObject = try {
        if (raw.isNullOrBlank()) JSONObject() else JSONObject(raw)
    } catch (_: Exception) {
        JSONObject()
    }

    private companion object {
        const val PREF = "linnas_doc_reader"
        const val KEY_BOOKMARKS = "bookmarks"
        const val KEY_LISTS = "book_lists"
        const val KEY_SHELF_LEGACY = "shelf"
        const val KEY_PROGRESS = "progress"
    }
}