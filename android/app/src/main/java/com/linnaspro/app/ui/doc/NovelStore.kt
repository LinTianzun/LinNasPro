package com.linnaspro.app.ui.doc

import android.content.Context
import com.linnaspro.app.DocRemoteBookList
import com.linnaspro.app.DocRemoteBookmark
import com.linnaspro.app.DocRemoteProgress
import com.linnaspro.app.DocRemoteSaved
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max

/** 书架持久化状态:移出书架的 vpath、置顶、手动已读完、布局与筛选排序。 */
data class NovelShelfFlags(
    val removed: Set<String> = emptySet(),
    val pinned: Set<String> = emptySet(),
    val finished: Set<String> = emptySet(),
    val view: String = "grid",
    val filter: ShelfFilter = ShelfFilter.All,
    val sort: ShelfSort = ShelfSort.Recent,
)

/**
 * 小说阅读空间本地存储(与 [DocReaderStore] 共用 linnas_doc_reader 偏好文件):
 * 保留旧 key(bookmarks / book_lists / progress)不动,新增 novel_* key 存书架元数据、
 * 阅读统计、多条书签、书单描述与阅读器偏好。
 */
class NovelStore(context: Context, private val onSavedChanged: () -> Unit = {}) {
    private val appCtx = context.applicationContext
    private val prefs = appCtx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
    private val docStore = DocReaderStore(appCtx)

    // ---------- 书单(沿用 DocBookLists / DocReaderStore 的旧结构) ----------

    fun loadBookLists(): List<DocBookList> = docStore.loadBookLists().map { l ->
        if (l.updatedAt > 0) l
        else l.copy(updatedAt = maxOf(l.createdAt, l.items.maxOfOrNull { it.at } ?: 0L))
    }

    /** 保存书单并自动维护整单 updatedAt 与删除墓碑;内容未变化时不触发回调与同步。 */
    @Synchronized
    fun saveBookLists(lists: List<DocBookList>) {
        val old = loadBookLists()
        val now = System.currentTimeMillis()
        val oldById = old.associateBy { it.id }
        val newIds = lists.map { it.id }.toSet()
        var changed = old.size != lists.size || old.zip(lists).any { (a, b) -> a.id != b.id || a.name != b.name || a.items != b.items }
        val normalized = lists.take(DocBookLists.MAX_LISTS).map { l ->
            val prev = oldById[l.id]
            val same = prev != null && prev.name == l.name && prev.items == l.items
            val stamp = if (same) {
                maxOf(l.updatedAt, prev.updatedAt)
            } else {
                maxOf(now, (prev?.updatedAt ?: 0L) + 1L, l.updatedAt)
            }
            l.copy(updatedAt = stamp)
        }
        val tombs = loadListTombs().toMutableMap()
        for (oldList in old) {
            if (oldList.id !in newIds) {
                if (tombs[oldList.id] == null || (tombs[oldList.id]?.updatedAt ?: 0L) < oldList.updatedAt + 1) {
                    tombs[oldList.id] = DocRemoteBookList(
                        id = oldList.id,
                        name = oldList.name,
                        createdAt = oldList.createdAt,
                        updatedAt = maxOf(now, oldList.updatedAt + 1L),
                        deleted = true,
                        items = emptyList(),
                    )
                    changed = true
                }
            } else {
                if (tombs.remove(oldList.id) != null) changed = true
            }
        }
        if (normalized != old || changed) {
            docStore.saveBookLists(normalized)
            saveListTombs(tombs)
        }
        if (changed) onSavedChanged()
    }

    /**
     * 合并服务端书签 / 书单快照并写回本机;返回本机比服务端新的记录,供调用方回推。
     * 不触发 onSavedChanged(同步用的 NovelStore 实例回调为空,界面在 load/reload 时重读)。
     */
    @Synchronized
    fun mergeRemoteSaved(remote: DocRemoteSaved): DocRemoteSaved {
        val res = NovelSavedSync.merge(
            localBookmarks = loadBookmarks(),
            localLists = loadBookLists(),
            localBookmarkTombs = loadBookmarkTombs(),
            localListTombs = loadListTombs(),
            remote = remote,
        )
        writeBookmarksRaw(res.bookmarks)
        docStore.saveBookLists(res.lists)
        saveBookmarkTombs(res.bookmarkTombs)
        saveListTombs(res.listTombs)
        return DocRemoteSaved(bookmarks = res.pushBookmarks, bookLists = res.pushLists)
    }

    private fun loadBookmarkTombs(): Map<String, DocRemoteBookmark> {
        val o = jsonObj(prefs.getString(KEY_BOOKMARK_TOMBS, null))
        val out = LinkedHashMap<String, DocRemoteBookmark>()
        for (id in o.keys()) {
            val b = o.optJSONObject(id) ?: continue
            val vp = b.optString("vpath")
            val at = b.optLong("at", 0L).coerceAtLeast(0L)
            if (id.isBlank() || at <= 0) continue
            out[id] = DocRemoteBookmark(
                id = id,
                vpath = vp,
                name = b.optString("name"),
                page = b.optInt("page", 0).coerceAtLeast(0),
                pct = b.optInt("pct", 0).coerceIn(0, 100),
                chapter = b.optInt("chapter", 0).coerceAtLeast(0),
                para = b.optInt("para", 0).coerceAtLeast(0),
                chapterTitle = b.optString("chapterTitle"),
                snippet = b.optString("snippet"),
                platform = b.optString("platform"),
                at = at,
                deleted = true,
            )
        }
        return out
    }

    private fun saveBookmarkTombs(tombs: Map<String, DocRemoteBookmark>) {
        val o = JSONObject()
        tombs.entries.sortedByDescending { it.value.at }.take(NovelSavedSync.MAX_TOMBS).forEach { (id, b) ->
            o.put(
                id,
                JSONObject()
                    .put("id", b.id)
                    .put("vpath", b.vpath)
                    .put("name", b.name)
                    .put("page", b.page)
                    .put("pct", b.pct)
                    .put("chapter", b.chapter)
                    .put("para", b.para)
                    .put("chapterTitle", b.chapterTitle)
                    .put("snippet", b.snippet)
                    .put("platform", b.platform)
                    .put("at", b.at)
                    .put("deleted", true),
            )
        }
        prefs.edit().putString(KEY_BOOKMARK_TOMBS, o.toString()).apply()
    }

    private fun loadListTombs(): Map<String, DocRemoteBookList> {
        val o = jsonObj(prefs.getString(KEY_LIST_TOMBS, null))
        val out = LinkedHashMap<String, DocRemoteBookList>()
        for (id in o.keys()) {
            val l = o.optJSONObject(id) ?: continue
            val at = l.optLong("updatedAt", 0L).coerceAtLeast(0L)
            if (id.isBlank() || at <= 0) continue
            out[id] = DocRemoteBookList(
                id = id,
                name = l.optString("name"),
                createdAt = l.optLong("createdAt", 0L).coerceAtLeast(0L),
                updatedAt = at,
                deleted = true,
                items = emptyList(),
            )
        }
        return out
    }

    private fun saveListTombs(tombs: Map<String, DocRemoteBookList>) {
        val o = JSONObject()
        tombs.entries.sortedByDescending { it.value.updatedAt }.take(NovelSavedSync.MAX_LIST_TOMBS).forEach { (id, l) ->
            o.put(
                id,
                JSONObject()
                    .put("id", l.id)
                    .put("name", l.name)
                    .put("createdAt", l.createdAt)
                    .put("updatedAt", l.updatedAt)
                    .put("deleted", true),
            )
        }
        prefs.edit().putString(KEY_LIST_TOMBS, o.toString()).apply()
    }

    fun loadBooklistDescs(): Map<String, String> {
        val o = jsonObj(prefs.getString(KEY_LIST_DESC, null))
        val out = LinkedHashMap<String, String>()
        for (k in o.keys()) {
            val v = o.optString(k, "").trim()
            if (v.isNotEmpty()) out[k] = v
        }
        return out
    }

    fun setBooklistDesc(listId: String, desc: String) {
        val o = jsonObj(prefs.getString(KEY_LIST_DESC, null))
        val d = desc.trim().take(DESC_MAX)
        if (d.isEmpty()) o.remove(listId) else o.put(listId, d)
        prefs.edit().putString(KEY_LIST_DESC, o.toString()).apply()
    }

    fun removeBooklistDesc(listId: String) {
        val o = jsonObj(prefs.getString(KEY_LIST_DESC, null))
        o.remove(listId)
        prefs.edit().putString(KEY_LIST_DESC, o.toString()).apply()
    }

    // ---------- 书架开关 ----------

    fun loadShelfFlags(): NovelShelfFlags {
        val o = jsonObj(prefs.getString(KEY_SHELF, null))
        return NovelShelfFlags(
            removed = o.optJSONArray("removed").toStringSet(),
            pinned = o.optJSONArray("pinned").toStringSet(),
            finished = o.optJSONArray("finished").toStringSet(),
            view = o.optString("view", "grid").let { if (it == "list") "list" else "grid" },
            filter = enumOr(o.optString("filter", ""), ShelfFilter.All),
            sort = enumOr(o.optString("sort", ""), ShelfSort.Recent),
        )
    }

    fun saveShelfFlags(flags: NovelShelfFlags) {
        prefs.edit().putString(
            KEY_SHELF,
            JSONObject()
                .put("removed", flags.removed.toJsonArray())
                .put("pinned", flags.pinned.toJsonArray())
                .put("finished", flags.finished.toJsonArray())
                .put("view", flags.view)
                .put("filter", flags.filter.name)
                .put("sort", flags.sort.name)
                .toString(),
        ).apply()
    }

    fun setOnShelf(vpath: String, on: Boolean) {
        val flags = loadShelfFlags()
        val removed = if (on) flags.removed - vpath else flags.removed + vpath
        saveShelfFlags(flags.copy(removed = removed))
    }

    // ---------- 书籍元数据 / 进度 ----------

    fun loadMetas(): Map<String, NovelBookMeta> {
        val o = jsonObj(prefs.getString(KEY_META, null))
        val out = LinkedHashMap<String, NovelBookMeta>()
        for (vp in o.keys()) {
            val m = o.optJSONObject(vp) ?: continue
            out[vp] = NovelBookMeta(
                chapter = m.optInt("chapter", 0).coerceAtLeast(0),
                para = m.optInt("para", 0).coerceAtLeast(0),
                pct = m.optInt("pct", 0).coerceIn(0, 100),
                chapterTitle = m.optString("chapterTitle", ""),
                at = m.optLong("at", 0L),
                words = m.optInt("words", 0).coerceAtLeast(0),
                chapterCount = m.optInt("chapterCount", 0).coerceAtLeast(0),
                seconds = m.optLong("seconds", 0L).coerceAtLeast(0L),
                mode = m.optString("mode", ""),
            )
        }
        return out
    }

    fun loadMeta(vpath: String): NovelBookMeta? = loadMetas()[vpath]

    fun saveMeta(vpath: String, meta: NovelBookMeta) {
        if (vpath.isEmpty()) return
        val o = jsonObj(prefs.getString(KEY_META, null))
        o.put(
            vpath,
            JSONObject()
                .put("chapter", meta.chapter)
                .put("para", meta.para)
                .put("pct", meta.pct.coerceIn(0, 100))
                .put("chapterTitle", meta.chapterTitle)
                .put("at", meta.at)
                .put("words", meta.words)
                .put("chapterCount", meta.chapterCount)
                .put("seconds", meta.seconds)
                .put("mode", meta.mode),
        )
        // 元数据最多 500 本,超过按最后阅读时间淘汰最旧记录。
        if (o.length() > MAX_META) {
            val old = o.keys().asSequence()
                .map { it to (o.optJSONObject(it)?.optLong("at", 0L) ?: 0L) }
                .sortedBy { it.second }
                .take(o.length() - MAX_META)
            old.forEach { o.remove(it.first) }
        }
        prefs.edit().putString(KEY_META, o.toString()).apply()
        // 同步旧阅读器使用的进度结构,避免两份进度不一致。
        docStore.saveProgress(vpath, meta.para, meta.pct)
    }

    fun legacyProgress(): Map<String, NovelProgress> {
        val o = jsonObj(prefs.getString(KEY_LEGACY_PROGRESS, null))
        val out = LinkedHashMap<String, NovelProgress>()
        for (vp in o.keys()) {
            val p = o.optJSONObject(vp) ?: continue
            out[vp] = NovelProgress(
                page = p.optInt("page", 0),
                pct = p.optInt("pct", 0).coerceIn(0, 100),
                at = p.optLong("at", 0L),
            )
        }
        return out
    }

    /**
     * 合并一条服务端阅读进度(last-write-wins by at)。
     * 远端更新则落到本地 meta;本地更新则返回 true,由调用方把本机 meta 回传服务端。
     * 来自 Web 的进度(platform=web)用 mode="Pct" 占位,阅读器加载分页后按 pct 换算位置。
     */
    fun mergeRemoteProgress(vpath: String, remote: DocRemoteProgress): Boolean {
        if (vpath.isBlank() || remote.vpath != vpath) return false
        val local = loadMeta(vpath)
        if (local != null) {
            if (local.at > remote.at) return local.mode != "Pct"
            if (local.at == remote.at) return false
        } else {
            val legacyAt = legacyProgress()[vpath]?.at ?: 0L
            if (legacyAt >= remote.at) return false
        }
        val seconds = local?.seconds ?: 0L
        val isReset = remote.pct <= 0 && remote.chapter <= 0 && remote.para <= 0 && remote.page <= 0
        val next = when {
            isReset -> NovelBookMeta(
                words = remote.words,
                chapterCount = remote.chapterCount,
                seconds = seconds,
                at = 0L,
                mode = "",
            )
            remote.platform == "android" && remote.mode != "Pct" -> NovelBookMeta(
                chapter = remote.chapter,
                para = remote.para,
                pct = remote.pct,
                chapterTitle = remote.chapterTitle,
                at = remote.at,
                words = remote.words,
                chapterCount = remote.chapterCount,
                seconds = seconds,
                mode = remote.mode,
            )
            else -> NovelBookMeta(
                chapter = 0,
                para = 0,
                pct = remote.pct,
                chapterTitle = remote.chapterTitle,
                at = remote.at,
                words = remote.words,
                chapterCount = remote.chapterCount,
                seconds = seconds,
                mode = "Pct",
            )
        }
        saveMeta(vpath, next)
        return false
    }

    /** 合并全部远端进度;返回本机更新、需要回传服务端的条目。 */
    fun mergeRemoteProgressAll(items: List<DocRemoteProgress>): List<Pair<String, NovelBookMeta>> {
        val push = ArrayList<Pair<String, NovelBookMeta>>()
        val seen = HashSet<String>()
        for (it in items) {
            if (!seen.add(it.vpath)) continue
            if (mergeRemoteProgress(it.vpath, it)) {
                loadMeta(it.vpath)?.takeIf { m -> m.mode != "Pct" }?.let { m -> push += it.vpath to m }
            }
        }
        return push
    }

    // ---------- 阅读统计 ----------

    fun recordReading(prevPct: Int, newPct: Int, words: Int, seconds: Long, now: Long = System.currentTimeMillis()) {
        if (seconds <= 0L && newPct <= prevPct) return
        val o = jsonObj(prefs.getString(KEY_STATS, null))
        val days = o.optJSONObject("days") ?: JSONObject().also { o.put("days", it) }
        val key = NovelLogic.dayKey(now)
        val add = seconds.coerceAtLeast(0L)
        if (add > 0L) days.put(key, (days.optLong(key, 0L) + add).coerceAtMost(MAX_DAY_SECONDS))
        val delta = (newPct - prevPct).coerceAtLeast(0)
        if (delta > 0 && words > 0) {
            val addWords = (words.toLong() * delta / 100L).toInt()
            o.put("words", (o.optLong("words", 0L) + addWords).coerceAtMost(MAX_WORDS.toLong()))
        }
        // 只保留最近 60 天,避免无限增长。
        if (days.length() > 60) {
            val keep = days.keys().asSequence().sortedDescending().take(60).toSet()
            val fresh = JSONObject()
            for (k in keep) fresh.put(k, days.optLong(k, 0L))
            o.put("days", fresh)
        }
        prefs.edit().putString(KEY_STATS, o.toString()).apply()
    }

    fun loadStats(now: Long = System.currentTimeMillis()): NovelStats {
        val o = jsonObj(prefs.getString(KEY_STATS, null))
        val days = o.optJSONObject("days") ?: JSONObject()
        val map = HashMap<String, Long>()
        for (k in days.keys()) map[k] = days.optLong(k, 0L)
        val today = NovelLogic.dayKey(now)
        return NovelStats(
            todaySeconds = map[today] ?: 0L,
            weekSeconds = NovelLogic.weekSeconds(map, today),
            totalWords = o.optLong("words", 0L).toInt().coerceAtLeast(0),
            streakDays = NovelLogic.streakDays(map.filterValues { it > 0L }.keys, today),
        )
    }

    // ---------- 书签(每本书多条) ----------

    fun loadBookmarks(): List<NovelBookmark> {
        val arr = parseArray(prefs.getString(KEY_NOVEL_BOOKMARKS, null))
        val out = ArrayList<NovelBookmark>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id", "")
            val vp = o.optString("vpath", "")
            if (id.isEmpty() || vp.isEmpty()) continue
            out += NovelBookmark(
                id = id,
                vpath = vp,
                bookName = o.optString("bookName", ""),
                chapter = o.optString("chapter", ""),
                snippet = o.optString("snippet", ""),
                para = o.optInt("para", 0).coerceAtLeast(0),
                pct = o.optInt("pct", 0).coerceIn(0, 100),
                at = o.optLong("at", 0L),
                chapterIndex = o.optInt("ci", -1),
            )
        }
        return out.sortedByDescending { it.at }
    }

    /** 保存书签并自动维护删除墓碑(at 取 max(now, 旧 at+1)),供跨设备同步识别删除。 */
    @Synchronized
    fun saveBookmarks(list: List<NovelBookmark>) {
        val old = loadBookmarks()
        val limited = list.take(MAX_BOOKMARKS)
        if (old == limited) return
        val now = System.currentTimeMillis()
        val newIds = limited.map { it.id }.toSet()
        val tombs = loadBookmarkTombs().toMutableMap()
        var changed = false
        for (b in old) {
            if (b.id !in newIds) {
                val prev = tombs[b.id]
                val at = maxOf(now, b.at + 1L, prev?.at ?: 0L)
                tombs[b.id] = NovelSavedSync.bookmarkToRemote(b).copy(at = at, deleted = true)
                changed = true
            }
        }
        for (b in limited) {
            if (tombs.remove(b.id) != null) changed = true
        }
        writeBookmarksRaw(limited)
        saveBookmarkTombs(tombs)
        if (changed || old != limited) onSavedChanged()
    }

    private fun writeBookmarksRaw(list: List<NovelBookmark>) {
        val arr = JSONArray()
        list.take(MAX_BOOKMARKS).forEach { b ->
            arr.put(
                JSONObject()
                    .put("id", b.id)
                    .put("vpath", b.vpath)
                    .put("bookName", b.bookName)
                    .put("chapter", b.chapter)
                    .put("snippet", b.snippet)
                    .put("para", b.para)
                    .put("pct", b.pct)
                    .put("at", b.at)
                    .put("ci", b.chapterIndex),
            )
        }
        prefs.edit().putString(KEY_NOVEL_BOOKMARKS, arr.toString()).apply()
    }

    fun bookmarkedVpaths(): Set<String> {
        val novel = loadBookmarks().map { it.vpath }.toSet()
        val legacy = docStore.loadBookmarks().map { it.vpath }.toSet()
        return novel + legacy
    }

    fun hasBookmarkAt(vpath: String, chapter: String, para: Int): Boolean =
        loadBookmarks().any { it.vpath == vpath && it.chapter == chapter && it.para == para }

    /** 清掉旧版单书签存储里某本书的记录,避免迁移后删除新书签又被旧记录“复活”。 */
    private fun clearLegacyBookmark(vpath: String) {
        val legacy = docStore.loadBookmarks()
        if (legacy.any { it.vpath == vpath }) {
            docStore.saveBookmarks(legacy.filter { it.vpath != vpath })
        }
    }

    /** 旧版单书签(只有 page/pct)首次进入阅读器时迁移成新书签,保留用户已有记录。 */
    fun migrateLegacyBookmark(vpath: String, bookName: String) {
        val legacyList = docStore.loadBookmarks()
        val legacy = legacyList.firstOrNull { it.vpath == vpath } ?: return
        if (loadBookmarks().none { it.vpath == vpath }) {
            addBookmark(
                vpath = vpath,
                bookName = bookName,
                chapter = "",
                snippet = "",
                para = legacy.page,
                pct = legacy.pct,
                now = System.currentTimeMillis(),
            )
        }
        // 无论本次是否新建书签,迁移完成后旧记录都交棒给新存储,否则删空新书签后会被重新迁回。
        docStore.saveBookmarks(legacyList.filter { it.vpath != vpath })
    }

    fun addBookmark(
        vpath: String,
        bookName: String,
        chapter: String,
        snippet: String,
        para: Int,
        pct: Int,
        chapterIndex: Int = -1,
        now: Long = System.currentTimeMillis(),
    ): NovelBookmark? {
        if (vpath.isEmpty()) return null
        val list = loadBookmarks().toMutableList()
        if (list.any { it.vpath == vpath && it.chapter == chapter && it.para == para }) return null
        val bm = NovelBookmark(
            id = "bm_" + now.toString(36) + "_" + (1000..9999).random(),
            vpath = vpath,
            bookName = bookName,
            chapter = chapter,
            snippet = snippet.trim().take(120),
            para = para.coerceAtLeast(0),
            pct = pct.coerceIn(0, 100),
            at = now,
            chapterIndex = chapterIndex,
        )
        list.add(0, bm)
        saveBookmarks(list)
        return bm
    }

    fun removeBookmark(id: String) {
        val all = loadBookmarks()
        val target = all.firstOrNull { it.id == id } ?: return
        saveBookmarks(all.filter { it.id != id })
        clearLegacyBookmark(target.vpath)
    }

    /** 一次移除某本书的全部书签(含旧版遗留记录),供书架动作单使用。 */
    fun removeBookmarksFor(vpath: String) {
        if (vpath.isEmpty()) return
        saveBookmarks(loadBookmarks().filter { it.vpath != vpath })
        clearLegacyBookmark(vpath)
    }

    fun toggleBookmarkAt(
        vpath: String,
        bookName: String,
        chapter: String,
        snippet: String,
        para: Int,
        pct: Int,
    ): Boolean {
        val existing = loadBookmarks().firstOrNull { it.vpath == vpath && it.chapter == chapter && it.para == para }
        if (existing != null) {
            removeBookmark(existing.id)
            return false
        }
        return addBookmark(vpath, bookName, chapter, snippet, para, pct) != null
    }

    // ---------- 阅读器偏好 ----------

    fun loadPrefs(): NovelReaderPrefs {
        val o = jsonObj(prefs.getString(KEY_PREFS, null))
        if (o.length() == 0) return NovelReaderPrefs()
        return NovelReaderPrefs(
            theme = enumOr(o.optString("theme", ""), NovelThemePref.Paper),
            themeFollowSystem = o.optBoolean("themeFollowSystem", false),
            fontSize = o.optInt("fontSize", 19).coerceIn(NovelReaderPrefs.FONT_MIN, NovelReaderPrefs.FONT_MAX),
            bold = o.optBoolean("bold", false),
            font = enumOr(o.optString("font", ""), NovelFont.Sans),
            lineHeight = o.optDouble("lineHeight", 1.72).toFloat()
                .coerceIn(NovelReaderPrefs.LINE_MIN, NovelReaderPrefs.LINE_MAX),
            paragraphGap = o.optInt("paragraphGap", 20)
                .coerceIn(NovelReaderPrefs.GAP_MIN, NovelReaderPrefs.GAP_MAX),
            pageMargin = o.optInt("pageMargin", 18)
                .coerceIn(NovelReaderPrefs.MARGIN_MIN, NovelReaderPrefs.MARGIN_MAX),
            readMode = enumOr(o.optString("readMode", ""), NovelReadMode.Scroll),
            chapterAnim = o.optBoolean("chapterAnim", true),
            zoneTap = o.optBoolean("zoneTap", true),
            volumeKeyPage = o.optBoolean("volumeKeyPage", false),
            autoScrollSpeed = o.optInt("autoScrollSpeed", 24)
                .coerceIn(NovelReaderPrefs.SPEED_MIN, NovelReaderPrefs.SPEED_MAX),
            doublePage = o.optBoolean("doublePage", false),
            audioRate = o.optDouble("audioRate", 1.2).toFloat()
                .coerceIn(NovelReaderPrefs.RATE_MIN, NovelReaderPrefs.RATE_MAX),
            audioGap = o.optInt("audioGap", 0).coerceIn(0, NovelReaderPrefs.AUDIO_GAP_MAX),
            audioZhOnly = o.optBoolean("audioZhOnly", true),
            audioAutoFollow = o.optBoolean("audioAutoFollow", true),
            showReadingInfo = o.optBoolean("showReadingInfo", true),
            letterSpacing = o.optDouble("letterSpacing", 0.0).toFloat()
                .coerceIn(NovelReaderPrefs.LETTER_MIN, NovelReaderPrefs.LETTER_MAX),
            firstLineIndent = o.optBoolean("firstLineIndent", true),
            justifyText = o.optBoolean("justifyText", false),
            keepScreenOn = o.optBoolean("keepScreenOn", false),
        )
    }

    fun savePrefs(p: NovelReaderPrefs) {
        prefs.edit().putString(
            KEY_PREFS,
            JSONObject()
                .put("theme", p.theme.name)
                .put("themeFollowSystem", p.themeFollowSystem)
                .put("fontSize", p.fontSize.coerceIn(NovelReaderPrefs.FONT_MIN, NovelReaderPrefs.FONT_MAX))
                .put("bold", p.bold)
                .put("font", p.font.name)
                .put("lineHeight", p.lineHeight.toDouble()
                    .coerceIn(NovelReaderPrefs.LINE_MIN.toDouble(), NovelReaderPrefs.LINE_MAX.toDouble()))
                .put("paragraphGap", p.paragraphGap.coerceIn(NovelReaderPrefs.GAP_MIN, NovelReaderPrefs.GAP_MAX))
                .put("pageMargin", p.pageMargin.coerceIn(NovelReaderPrefs.MARGIN_MIN, NovelReaderPrefs.MARGIN_MAX))
                .put("readMode", p.readMode.name)
                .put("chapterAnim", p.chapterAnim)
                .put("zoneTap", p.zoneTap)
                .put("volumeKeyPage", p.volumeKeyPage)
                .put("autoScrollSpeed", p.autoScrollSpeed.coerceIn(NovelReaderPrefs.SPEED_MIN, NovelReaderPrefs.SPEED_MAX))
                .put("doublePage", p.doublePage)
                .put("audioRate", p.audioRate.toDouble()
                    .coerceIn(NovelReaderPrefs.RATE_MIN.toDouble(), NovelReaderPrefs.RATE_MAX.toDouble()))
                .put("audioGap", p.audioGap.coerceIn(0, NovelReaderPrefs.AUDIO_GAP_MAX))
                .put("audioZhOnly", p.audioZhOnly)
                .put("audioAutoFollow", p.audioAutoFollow)
                .put("showReadingInfo", p.showReadingInfo)
                .put("letterSpacing", p.letterSpacing.toDouble()
                    .coerceIn(NovelReaderPrefs.LETTER_MIN.toDouble(), NovelReaderPrefs.LETTER_MAX.toDouble()))
                .put("firstLineIndent", p.firstLineIndent)
                .put("justifyText", p.justifyText)
                .put("keepScreenOn", p.keepScreenOn)
                .toString(),
        ).apply()
    }

    // ---------- helpers ----------

    private fun jsonObj(raw: String?): JSONObject = try {
        if (raw.isNullOrBlank()) JSONObject() else JSONObject(raw)
    } catch (_: Exception) {
        JSONObject()
    }

    private fun parseArray(raw: String?): JSONArray = try {
        if (raw.isNullOrBlank()) JSONArray() else JSONArray(raw)
    } catch (_: Exception) {
        JSONArray()
    }

    private fun JSONArray?.toStringSet(): Set<String> {
        if (this == null) return emptySet()
        val out = HashSet<String>()
        for (i in 0 until length()) {
            val s = optString(i, "")
            if (s.isNotEmpty()) out += s
        }
        return out
    }

    private fun Set<String>.toJsonArray(): JSONArray {
        val arr = JSONArray()
        forEach { arr.put(it) }
        return arr
    }

    private inline fun <reified T : Enum<T>> enumOr(raw: String, fallback: T): T =
        try {
            if (raw.isBlank()) fallback else enumValueOf<T>(raw)
        } catch (_: Exception) {
            fallback
        }

    private companion object {
        const val PREF = "linnas_doc_reader"
        const val KEY_LEGACY_PROGRESS = "progress"
        const val KEY_SHELF = "novel_shelf"
        const val KEY_META = "novel_meta"
        const val KEY_STATS = "novel_stats"
        const val KEY_NOVEL_BOOKMARKS = "novel_bookmarks"
        const val KEY_BOOKMARK_TOMBS = "novel_bookmark_tombs"
        const val KEY_LIST_TOMBS = "novel_list_tombs"
        const val KEY_PREFS = "novel_prefs"
        const val KEY_LIST_DESC = "novel_booklist_desc"
        const val DESC_MAX = 60
        const val MAX_META = 500
        const val MAX_BOOKMARKS = 400
        const val MAX_DAY_SECONDS = 24 * 3600L
        const val MAX_WORDS = 200_000_000
    }
}