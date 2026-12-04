package com.linnaspro.app

import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

// ---------- 媒体 / 检索 / 合集 API:C② 从 LinNasClient.kt 拆出 ----------

/** 跨设备播放进度：没有记录或调用失败时返回 null。 */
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

// ---- 相册备份偏好(服务端按账号保存,重装 App 后可恢复) ----

data class BackupPrefs(val dir: String, val keys: List<String>, val lastTs: Long)

/** 最近播放/继续观看(/api/playback/recent)。 */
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
/** 媒体库列表(media3 索引):type = video/image/audio。 */
internal fun LinNasProClient.media(
    type: String,
    offset: Int = 0,
    limit: Int = 200,
    lib: String? = null,
): List<Entry> {
    val params = mutableMapOf(
        "type" to type, "offset" to offset.toString(), "limit" to limit.toString())
    // v6 #3:按库筛选(/api/media 的 lib 参数);空串/ null 表示全部库。
    if (!lib.isNullOrEmpty()) params["lib"] = lib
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
    )
}

/** GET /api/collections → 当前账号的合集列表。 */
/** GET /api/collections → 当前账号的合集列表。 */

/** GET /api/collections → 当前账号的合集列表。 */
/** GET /api/collections → 当前账号的合集列表。 */
internal fun LinNasProClient.collectionsList(): List<Collection> = try {
    val arr = JSONObject(get("/api/collections")).optJSONArray("items") ?: JSONArray()
    (0 until arr.length()).mapNotNull { i ->
        arr.optJSONObject(i)?.let { parseCollection(it) }
    }
} catch (_: Exception) {
    emptyList()
}

/** POST /api/collections {name} → 新建合集。 */
/** POST /api/collections {name} → 新建合集。 */

/** POST /api/collections {name} → 新建合集。 */
/** POST /api/collections {name} → 新建合集。 */
internal fun LinNasProClient.collectionCreate(name: String): Collection =
    parseCollection(JSONObject(post("/api/collections", JSONObject().put("name", name).toString())))

/** POST /api/collections/update {id,name} → 重命名合集。 */
/** POST /api/collections/update {id,name} → 重命名合集。 */

/** POST /api/collections/update {id,name} → 重命名合集。 */
/** POST /api/collections/update {id,name} → 重命名合集。 */
internal fun LinNasProClient.collectionRename(id: String, name: String): Collection =
    parseCollection(JSONObject(post("/api/collections/update",
        JSONObject().put("id", id).put("name", name).toString())))

/** POST /api/collections/delete {id} → 删除合集。 */
/** POST /api/collections/delete {id} → 删除合集。 */

/** POST /api/collections/delete {id} → 删除合集。 */
/** POST /api/collections/delete {id} → 删除合集。 */
internal fun LinNasProClient.collectionDelete(id: String) {
    post("/api/collections/delete", JSONObject().put("id", id).toString())
}

/** POST /api/collections/entries {id, entries:[{vpath}]} → 追加条目(服务端按 vpath 去重)。 */
/** POST /api/collections/entries {id, entries:[{vpath}]} → 追加条目(服务端按 vpath 去重)。 */

/** POST /api/collections/entries {id, entries:[{vpath}]} → 追加条目(服务端按 vpath 去重)。 */
/** POST /api/collections/entries {id, entries:[{vpath}]} → 追加条目(服务端按 vpath 去重)。 */
internal fun LinNasProClient.collectionAddEntries(id: String, vpaths: List<String>): Collection {
    val arr = JSONArray()
    vpaths.forEach { vp -> arr.put(JSONObject().put("vpath", vp)) }
    return parseCollection(JSONObject(post("/api/collections/entries",
        JSONObject().put("id", id).put("entries", arr).toString())))
}

/** POST /api/collections/entries/remove {id, vpaths:[]} → 从合集移除条目。 */
/** POST /api/collections/entries/remove {id, vpaths:[]} → 从合集移除条目。 */

/** POST /api/collections/entries/remove {id, vpaths:[]} → 从合集移除条目。 */
/** POST /api/collections/entries/remove {id, vpaths:[]} → 从合集移除条目。 */
internal fun LinNasProClient.collectionRemoveEntries(id: String, vpaths: List<String>): Collection =
    parseCollection(JSONObject(post("/api/collections/entries/remove",
        JSONObject().put("id", id).put("vpaths", JSONArray(vpaths)).toString())))

/**
 * GET /api/collections/media?id=&type= → 解析合集条目为可观看媒体列表。
 * 合集解析绕过 MediaHide(合集是显式选择,优先级高于「不在媒体库展示」)。
 */
/**
 * GET /api/collections/media?id=&type= → 解析合集条目为可观看媒体列表。
 * 合集解析绕过 MediaHide(合集是显式选择,优先级高于「不在媒体库展示」)。
 */

/**
 * GET /api/collections/media?id=&type= → 解析合集条目为可观看媒体列表。
 * 合集解析绕过 MediaHide(合集是显式选择,优先级高于「不在媒体库展示」)。
 */
/**
 * GET /api/collections/media?id=&type= → 解析合集条目为可观看媒体列表。
 * 合集解析绕过 MediaHide(合集是显式选择,优先级高于「不在媒体库展示」)。
 */
internal fun LinNasProClient.collectionMedia(id: String, type: String = "video", offset: Int = 0, limit: Int = 500): List<Entry> {
    val text = get("/api/collections/media", mapOf(
        "id" to id, "type" to type, "offset" to offset.toString(), "limit" to limit.toString()))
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
/** POST /api/libs/media-hide {vpath,hidden} → 切换「不在媒体库展示」;成功返回 true。 */

/** POST /api/libs/media-hide {vpath,hidden} → 切换「不在媒体库展示」;成功返回 true。 */
/** POST /api/libs/media-hide {vpath,hidden} → 切换「不在媒体库展示」;成功返回 true。 */
internal fun LinNasProClient.mediaHide(vpath: String, hidden: Boolean): Boolean = try {
    JSONObject(post("/api/libs/media-hide",
        JSONObject().put("vpath", vpath).put("hidden", hidden).toString())).optBoolean("ok")
} catch (_: Exception) {
    false
}

/** GET /api/subtitle?vpath= → 同目录可用字幕轨(srt/ass/ssa/vtt)。 */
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
/** /api/subtitle 返回的相对 URL → 播放器可直接使用的绝对地址(带令牌)。 */
