package com.linnaspro.app

import com.linnaspro.app.ui.doc.NovelBookMeta
import com.linnaspro.app.ui.doc.NovelReadMode
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

// ---------- 媒体 / 检索 / 合集 API:C② 从 LinNasClient.kt 拆出 ----------

/** 跨设备播放进度：没有记录或调用失败时返回 null。 */
internal fun LinNasProClient.getPlayback(vpath: String): PlaybackPos? = try {
    val o = JSONObject(get("/api/playback", mapOf("vpath" to vpath)))
    if (!o.optBoolean("found")) null else PlaybackPos(
        (o.optDouble("position") * 1000).toLong(),
        (o.optDouble("duration") * 1000).toLong(),
    )
} catch (_: Exception) {
    null
}

internal fun LinNasProClient.putPlayback(vpath: String, positionMs: Long, durationMs: Long) {
    try {
        post(
            "/api/playback",
            JSONObject()
                .put("vpath", vpath)
                .put("position", positionMs / 1000.0)
                .put("duration", durationMs / 1000.0)
                .toString(),
        )
    } catch (_: Exception) {
    }
}

/** 从服务端「继续观看」删除一条记录:position=0 走服务端 playbackMinSeconds 删除分支。 */
internal fun LinNasProClient.playbackRemove(vpath: String) {
    try {
        post("/api/playback", JSONObject().put("vpath", vpath).put("position", 0).put("duration", 0).toString())
    } catch (_: Exception) {
    }
}

// ---------- 文档 / 小说阅读进度跨设备同步(/api/doc/progress) ----------

/** 服务端保存的阅读进度;platform=web 的 page 是全文页码,Android 应以 pct 换算恢复。 */
data class DocRemoteProgress(
    val vpath: String,
    val chapter: Int = 0,
    val para: Int = 0,
    val page: Int = 0,
    val pct: Int = 0,
    val chapterTitle: String = "",
    val mode: String = "",
    val platform: String = "",
    val words: Int = 0,
    val chapterCount: Int = 0,
    val at: Long = 0L,
)

private fun JSONObject.toDocRemoteProgress(): DocRemoteProgress? {
    val vp = optString("vpath")
    if (vp.isBlank()) return null
    return DocRemoteProgress(
        vpath = vp,
        chapter = optInt("chapter", 0).coerceAtLeast(0),
        para = optInt("para", 0).coerceAtLeast(0),
        page = optInt("page", 0).coerceAtLeast(0),
        pct = optInt("pct", 0).coerceIn(0, 100),
        chapterTitle = optString("chapterTitle"),
        mode = optString("mode"),
        platform = optString("platform"),
        words = optInt("words", 0).coerceAtLeast(0),
        chapterCount = optInt("chapterCount", 0).coerceAtLeast(0),
        at = optLong("at", 0L),
    )
}

/** 单本阅读进度;没有记录 / 离线 / 旧服务端时返回 null。 */
internal fun LinNasProClient.docProgressGet(vpath: String): DocRemoteProgress? = try {
    val o = JSONObject(get("/api/doc/progress", mapOf("vpath" to vpath), readTimeoutSec = 10))
    if (!o.optBoolean("found")) null else o.optJSONObject("progress")?.toDocRemoteProgress()
} catch (_: Exception) {
    null
}

/** 当前账号全部阅读进度;失败返回空列表,调用方保持本机进度。 */
internal fun LinNasProClient.docProgressList(): List<DocRemoteProgress> = try {
    val o = JSONObject(get("/api/doc/progress", readTimeoutSec = 10))
    val arr = o.optJSONArray("items") ?: return emptyList()
    (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.toDocRemoteProgress() }
} catch (_: Exception) {
    emptyList()
}

/** 上传本机阅读进度;mode="Pct" 是从 Web 换算来的临时恢复位置,不回写覆盖远端。 */
internal fun LinNasProClient.putDocProgress(vpath: String, meta: NovelBookMeta): Boolean {
    if (vpath.isBlank() || meta.mode == "Pct") return false
    return try {
        val paged = meta.mode == NovelReadMode.Horizontal.name || meta.mode == NovelReadMode.Vertical.name
        val body = JSONObject()
            .put("vpath", vpath)
            .put("chapter", meta.chapter.coerceAtLeast(0))
            .put("para", meta.para.coerceAtLeast(0))
            .put("page", if (paged) meta.para.coerceAtLeast(0) else 0)
            .put("pct", meta.pct.coerceIn(0, 100))
            .put("chapterTitle", meta.chapterTitle)
            .put("mode", meta.mode)
            .put("platform", "android")
            .put("words", meta.words.coerceAtLeast(0))
            .put("chapterCount", meta.chapterCount.coerceAtLeast(0))
            .put("at", meta.at.coerceAtLeast(0L))
            .toString()
        post("/api/doc/progress", body)
        true
    } catch (_: Exception) {
        false
    }
}

// ---------- 文档书签 / 书单跨设备同步(/api/doc/saved) ----------

data class DocRemoteBookmark(
    val id: String,
    val vpath: String,
    val name: String = "",
    val page: Int = 0,
    val pct: Int = 0,
    val chapter: Int = 0,
    val para: Int = 0,
    val chapterTitle: String = "",
    val snippet: String = "",
    val platform: String = "",
    val at: Long = 0L,
    val deleted: Boolean = false,
)

data class DocRemoteListItem(
    val path: String,
    val name: String = "",
    val size: Long = 0L,
    val modTime: Long = 0L,
    val page: Int = 0,
    val pct: Int = 0,
    val at: Long = 0L,
)

data class DocRemoteBookList(
    val id: String,
    val name: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val deleted: Boolean = false,
    val items: List<DocRemoteListItem> = emptyList(),
)

data class DocRemoteSaved(
    val bookmarks: List<DocRemoteBookmark> = emptyList(),
    val bookLists: List<DocRemoteBookList> = emptyList(),
)

private fun JSONObject.toRemoteBookmark(): DocRemoteBookmark? {
    val id = optString("id").trim()
    val vp = optString("vpath")
    if (id.isEmpty()) return null
    return DocRemoteBookmark(
        id = id,
        vpath = vp,
        name = optString("name"),
        page = optInt("page", 0).coerceAtLeast(0),
        pct = optInt("pct", 0).coerceIn(0, 100),
        chapter = optInt("chapter", 0).coerceAtLeast(0),
        para = optInt("para", 0).coerceAtLeast(0),
        chapterTitle = optString("chapterTitle"),
        snippet = optString("snippet"),
        platform = optString("platform"),
        at = optLong("at", 0L).coerceAtLeast(0L),
        deleted = optBoolean("deleted", false),
    )
}

private fun JSONObject.toRemoteListItem(): DocRemoteListItem? {
    val p = optString("path")
    if (p.isBlank() || !p.startsWith("/") || p.contains("..")) return null
    return DocRemoteListItem(
        path = p,
        name = optString("name"),
        size = optLong("size", 0L).coerceAtLeast(0L),
        modTime = optLong("modTime", 0L).coerceAtLeast(0L),
        page = optInt("page", 0).coerceAtLeast(0),
        pct = optInt("pct", 0).coerceIn(0, 100),
        at = optLong("at", 0L).coerceAtLeast(0L),
    )
}

private fun JSONObject.toRemoteBookList(): DocRemoteBookList? {
    val id = optString("id").trim()
    if (id.isEmpty()) return null
    val arr = optJSONArray("items") ?: JSONArray()
    val items = (0 until minOf(arr.length(), 200)).mapNotNull { i -> arr.optJSONObject(i)?.toRemoteListItem() }
    return DocRemoteBookList(
        id = id,
        name = optString("name"),
        createdAt = optLong("createdAt", 0L).coerceAtLeast(0L),
        updatedAt = optLong("updatedAt", 0L).coerceAtLeast(0L),
        deleted = optBoolean("deleted", false),
        items = items,
    )
}

private fun JSONObject.toRemoteSaved(): DocRemoteSaved {
    val bmArr = optJSONArray("bookmarks") ?: JSONArray()
    val listArr = optJSONArray("booklists") ?: JSONArray()
    return DocRemoteSaved(
        bookmarks = (0 until minOf(bmArr.length(), 800)).mapNotNull { i -> bmArr.optJSONObject(i)?.toRemoteBookmark() },
        bookLists = (0 until minOf(listArr.length(), 60)).mapNotNull { i -> listArr.optJSONObject(i)?.toRemoteBookList() },
    )
}

private fun DocRemoteBookmark.toJson(): JSONObject = JSONObject()
    .put("id", id)
    .put("vpath", vpath)
    .put("name", name)
    .put("page", page)
    .put("pct", pct)
    .put("chapter", chapter)
    .put("para", para)
    .put("chapterTitle", chapterTitle)
    .put("snippet", snippet)
    .put("platform", platform)
    .put("at", at)
    .put("deleted", deleted)

private fun DocRemoteBookList.toJson(): JSONObject {
    val arr = JSONArray()
    items.take(200).forEach { it ->
        arr.put(
            JSONObject()
                .put("path", it.path)
                .put("name", it.name)
                .put("size", it.size)
                .put("modTime", it.modTime)
                .put("page", it.page)
                .put("pct", it.pct)
                .put("at", it.at),
        )
    }
    return JSONObject()
        .put("id", id)
        .put("name", name)
        .put("createdAt", createdAt)
        .put("updatedAt", updatedAt)
        .put("deleted", deleted)
        .put("items", if (deleted) JSONArray() else arr)
}

/** 当前账号全部书签 / 书单快照(含删除墓碑);失败返回 null,由调用方保持本机数据。 */
internal fun LinNasProClient.docSavedGet(): DocRemoteSaved? = try {
    JSONObject(get("/api/doc/saved", readTimeoutSec = 10)).toRemoteSaved()
} catch (_: Exception) {
    null
}

/** 增量合并书签 / 书单并返回服务端合并后的全量快照;失败返回 null。 */
internal fun LinNasProClient.docSavedSync(
    bookmarks: List<DocRemoteBookmark> = emptyList(),
    lists: List<DocRemoteBookList> = emptyList(),
): DocRemoteSaved? = try {
    val bm = JSONArray()
    bookmarks.forEach { bm.put(it.toJson()) }
    val bl = JSONArray()
    lists.forEach { bl.put(it.toJson()) }
    val body = JSONObject().put("bookmarks", bm).put("booklists", bl).toString()
    JSONObject(post("/api/doc/saved", body)).toRemoteSaved()
} catch (_: Exception) {
    null
}

// ---- 相册备份偏好(服务端按账号保存,重装 App 后可恢复) ----

data class BackupPrefs(val dir: String, val keys: List<String>, val lastTs: Long)

/** 最近播放/继续观看(/api/playback/recent)。 */
internal fun LinNasProClient.playbackRecent(limit: Int = 20): List<PlaybackRecent> {
    val o = JSONObject(get("/api/playback/recent", mapOf("limit" to limit.toString())))
    val arr = o.optJSONArray("items") ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        val e = arr.optJSONObject(i) ?: return@mapNotNull null
        PlaybackRecent(
            vpath = e.optString("vpath"),
            position = e.optDouble("position"),
            duration = e.optDouble("duration"),
            updated = e.optLong("updated"),
        )
    }
}

/** 媒体库列表(media3 索引):type = video/image/audio。 */
/**
 * 分页拉取全部文档(最多 [max] 本):用于小说书架与媒体入口藏书数,避免只显示前 500 本。
 * 单页拉取失败会向上抛出,由调用方决定提示或降级。
 */
internal fun LinNasProClient.allDocs(max: Int = 5000, lib: String? = null): List<Entry> {
    val pageSize = 500
    val out = ArrayList<Entry>()
    var offset = 0
    while (out.size < max) {
        val batch = media("doc", offset, pageSize, lib)
        if (batch.isEmpty()) break
        out += batch
        if (batch.size < pageSize) break
        offset += batch.size
    }
    return if (out.size > max) out.subList(0, max) else out
}

internal fun LinNasProClient.media(
    type: String,
    offset: Int = 0,
    limit: Int = 200,
    lib: String? = null,
    sort: String = "",
): List<Entry> {
    val params = mutableMapOf(
        "type" to type, "offset" to offset.toString(), "limit" to limit.toString())
    // v6 #3:按库筛选(/api/media 的 lib 参数);空串/ null 表示全部库。
    if (!lib.isNullOrEmpty()) params["lib"] = lib
    // 排序口径对齐 Web:最新(taken)/名称(name)/大小(size),空串沿用服务端默认。
    if (sort.isNotEmpty()) params["sort"] = sort
    val text = get("/api/media", params)
    val arr = JSONArray(text)
    return (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        Entry(
            name = o.optString("name"),
            isDir = false,
            size = o.optLong("size"),
            modTime = o.optLong("modTime"),
            vpath = o.optString("path"),
        )
    }
}

/** 文档章节/卷:2.0.60 起服务端附带结构化字段,旧服务端缺省时保持向后兼容。 */
data class DocChapterData(
    val title: String,
    val text: String,
    val level: Int = 0,
    val kind: String = "",
    val volume: String = "",
    val volumeIndex: Int = 0,
    val number: Int = 0,
    val startLine: Int = 0,
    val endLine: Int = 0,
    val confidence: Float = 0f,
    val anomalies: List<String> = emptyList(),
)

/** 服务端 TXT 目录解析告警(低置信度 / 序号异常等),用于阅读器提示,不阻塞阅读。 */
data class DocParseWarning(
    val code: String = "",
    val message: String = "",
    val chapter: String = "",
    val line: Int = 0,
)

data class DocReadData(
    val name: String,
    val format: String,
    val size: Long,
    val modTime: Long,
    val supported: Boolean,
    val reason: String,
    val text: String,
    val chapters: List<DocChapterData>,
    val words: Int,
    val warnings: List<DocParseWarning> = emptyList(),
)

private fun JSONObject.stringList(name: String): List<String> {
    val arr = optJSONArray(name) ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i -> arr.optString(i).takeIf { it.isNotBlank() } }
}

/** 读取一份文档的正文与章节(EPUB 按 spine 拆章,其余复用服务端内容抽取)。 */
internal fun LinNasProClient.docRead(vpath: String): DocReadData {
    // 大长篇 TXT / EPUB 的 chapters 可能有几十 MB,读超时放宽到 180 秒,避免慢速 Wi-Fi 下误报超时。
    // EPUB 请求 assets=1，让服务端把内嵌位图替换成 [[img:<assetID>]] 占位段，由阅读器按需加载显示。
    val query = mutableMapOf("vpath" to vpath)
    if (vpath.endsWith(".epub", ignoreCase = true)) query["assets"] = "1"
    val o = JSONObject(get("/api/media/doc", query, readTimeoutSec = 180))
    val chs = mutableListOf<DocChapterData>()
    o.optJSONArray("chapters")?.let { arr ->
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            chs += DocChapterData(
                title = c.optString("title"),
                text = c.optString("text"),
                level = c.optInt("level", 0),
                kind = c.optString("kind"),
                volume = c.optString("volume"),
                volumeIndex = c.optInt("volumeIndex", 0),
                number = c.optInt("number", 0),
                startLine = c.optInt("startLine", 0),
                endLine = c.optInt("endLine", 0),
                confidence = c.optDouble("confidence", 0.0).toFloat(),
                anomalies = c.stringList("anomalies"),
            )
        }
    }
    val warns = mutableListOf<DocParseWarning>()
    o.optJSONArray("warnings")?.let { arr ->
        for (i in 0 until arr.length()) {
            val w = arr.optJSONObject(i) ?: continue
            warns += DocParseWarning(
                code = w.optString("code"),
                message = w.optString("message"),
                chapter = w.optString("chapter"),
                line = w.optInt("line", 0),
            )
        }
    }
    return DocReadData(
        name = o.optString("name"),
        format = o.optString("format"),
        size = o.optLong("size"),
        modTime = o.optLong("modTime"),
        supported = o.optBoolean("supported"),
        reason = o.optString("reason"),
        text = o.optString("text"),
        chapters = chs,
        words = o.optInt("words"),
        warnings = warns,
    )
}

/** 全库文件名搜索。 */
/**
 * V6 搜索页用的完整命中结果:比 [search] 多带 kind / 是否目录,
 * 并支持服务端 type(all|file|dir)、lib、sort(name|mtime|size) 参数。
 */
data class SearchHit(
    val name: String,
    val vpath: String,
    val size: Long,
    val modTime: Long,
    /** video|image|audio|other|dir */
    val kind: String,
) {
    val isDir: Boolean get() = kind == "dir"
}

/** 全库文件名搜索(type: all/file/dir;sort: name/mtime/size)。 */
fun LinNasProClient.searchHits(
    q: String,
    limit: Int = 100,
    type: String = "all",
    lib: String = "",
    sort: String = "",
): List<SearchHit> {
    val params = mutableMapOf("q" to q, "limit" to limit.toString(), "type" to type)
    if (lib.isNotEmpty()) params["lib"] = lib
    if (sort.isNotEmpty()) params["sort"] = sort
    val text = get("/api/search", params)
    val arr = JSONArray(text)
    return (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        SearchHit(
            name = o.optString("name"),
            vpath = o.optString("path"),
            size = o.optLong("size"),
            modTime = o.optLong("modTime"),
            kind = o.optString("kind"),
        )
    }
}

internal fun LinNasProClient.search(q: String, limit: Int = 100): List<Entry> {
    val text = get("/api/search", mapOf("q" to q, "limit" to limit.toString()))
    val arr = JSONArray(text)
    return (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        Entry(
            name = o.optString("name"),
            isDir = false,
            size = o.optLong("size"),
            modTime = o.optLong("modTime"),
            vpath = o.optString("path"),
        )
    }
}

// ---- 合集(M27:按账号保存的媒体收藏集) ----

internal fun LinNasProClient.parseCollection(o: JSONObject): Collection {
    val entries = mutableListOf<CollectionEntry>()
    o.optJSONArray("entries")?.let { arr ->
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            entries.add(CollectionEntry(
                vpath = e.optString("vpath"),
                name = e.optString("name"),
                isDir = e.optBoolean("isDir"),
                addedAt = e.optLong("addedAt"),
            ))
        }
    }
    return Collection(
        id = o.optString("id"),
        name = o.optString("name"),
        createdAt = o.optLong("createdAt"),
        updatedAt = o.optLong("updatedAt"),
        entries = entries,
        // 旧服务端不返回 cover 时 optString 给空串,合集仍可正常显示(回退首字母占位)。
        cover = o.optString("cover"),
    )
}

/** GET /api/collections → 当前账号的合集列表。 */
fun LinNasProClient.collectionsList(): List<Collection> = try {
    val arr = JSONObject(get("/api/collections")).optJSONArray("items") ?: JSONArray()
    (0 until arr.length()).mapNotNull { i ->
        arr.optJSONObject(i)?.let { parseCollection(it) }
    }
} catch (_: Exception) {
    emptyList()
}

/** POST /api/collections {name} → 新建合集。 */
fun LinNasProClient.collectionCreate(name: String): Collection =
    parseCollection(JSONObject(post("/api/collections", JSONObject().put("name", name).toString())))

/** POST /api/collections/update {id,name} → 重命名合集。 */
fun LinNasProClient.collectionRename(id: String, name: String): Collection =
    parseCollection(JSONObject(post("/api/collections/update",
        JSONObject().put("id", id).put("name", name).toString())))

/**
 * POST /api/collections/update {id,name?,cover?} → 更新合集元数据。
 * [name] 为 null 表示不改名;[cover] 为 null 表示不改封面,传空串表示清除封面。
 * 服务端会校验 cover 必须是存储库内真实存在的图片。
 */
fun LinNasProClient.collectionUpdate(id: String, name: String? = null, cover: String? = null): Collection {
    val body = JSONObject().put("id", id)
    if (name != null) body.put("name", name)
    if (cover != null) body.put("cover", cover)
    return parseCollection(JSONObject(post("/api/collections/update", body.toString())))
}

/** POST /api/collections/delete {id} → 删除合集。 */
fun LinNasProClient.collectionDelete(id: String) {
    post("/api/collections/delete", JSONObject().put("id", id).toString())
}

/** POST /api/collections/entries {id, entries:[{vpath}]} → 追加条目(服务端按 vpath 去重)。 */
internal fun LinNasProClient.collectionAddEntries(id: String, vpaths: List<String>): Collection {
    val arr = JSONArray()
    vpaths.forEach { vp -> arr.put(JSONObject().put("vpath", vp)) }
    return parseCollection(JSONObject(post("/api/collections/entries",
        JSONObject().put("id", id).put("entries", arr).toString())))
}

/** POST /api/collections/entries/remove {id, vpaths:[]} → 从合集移除条目。 */
internal fun LinNasProClient.collectionRemoveEntries(id: String, vpaths: List<String>): Collection =
    parseCollection(JSONObject(post("/api/collections/entries/remove",
        JSONObject().put("id", id).put("vpaths", JSONArray(vpaths)).toString())))

/** POST /api/collections/entries/reorder {id, vpaths:[]} → 按 vpaths 顺序重排条目(拖拽排序)。 */
internal fun LinNasProClient.collectionReorder(id: String, vpaths: List<String>): Collection =
    parseCollection(JSONObject(post("/api/collections/entries/reorder",
        JSONObject().put("id", id).put("vpaths", JSONArray(vpaths)).toString())))

/**
 * GET /api/collections/media?id=&type= → 解析合集条目为可观看媒体列表。
 * 合集解析绕过 MediaHide(合集是显式选择,优先级高于「不在媒体库展示」)。
 * [order] = "entry" 时按合集条目顺序铺开(详情页拖拽排序后要按条目序展示)。
 */
internal fun LinNasProClient.collectionMedia(id: String, type: String = "video", offset: Int = 0, limit: Int = 500, order: String = ""): List<Entry> {
    val query = mutableMapOf(
        "id" to id, "type" to type, "offset" to offset.toString(), "limit" to limit.toString())
    if (order.isNotBlank()) query["order"] = order
    val text = get("/api/collections/media", query)
    val arr = JSONArray(text)
    return (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        Entry(
            name = o.optString("name"),
            isDir = false,
            size = o.optLong("size"),
            modTime = o.optLong("modTime"),
            vpath = o.optString("path"),
        )
    }
}

/** POST /api/libs/media-hide {vpath,hidden} → 切换「不在媒体库展示」;成功返回 true。 */
internal fun LinNasProClient.mediaHide(vpath: String, hidden: Boolean): Boolean = try {
    JSONObject(post("/api/libs/media-hide",
        JSONObject().put("vpath", vpath).put("hidden", hidden).toString())).optBoolean("ok")
} catch (_: Exception) {
    false
}

/** GET /api/subtitle?vpath= → 同目录可用字幕轨(srt/ass/ssa/vtt)。 */
internal fun LinNasProClient.subtitles(vpath: String): List<SubtitleTrack> = try {
    val arr = JSONArray(get("/api/subtitle", mapOf("vpath" to vpath)))
    (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        SubtitleTrack(
            label = o.optString("label"),
            lang = o.optString("lang"),
            name = o.optString("name"),
            url = o.optString("url"),
        )
    }
} catch (_: Exception) {
    emptyList()
}

/** /api/subtitle 返回的相对 URL → 播放器可直接使用的绝对地址(带令牌)。 */
