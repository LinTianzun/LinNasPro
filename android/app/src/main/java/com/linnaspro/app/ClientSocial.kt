package com.linnaspro.app

import org.json.JSONArray
import org.json.JSONObject

// ---------- 社交数据:我的收藏 / 收藏夹(与服务端、Web 端同一份数据) ----------
// 服务端按账号落盘 DataDir/favorites.json、favfolders.json,Web 端读写的就是它;
// Android 以前只用本机 Room(FavoritesStore),导致「Web 上收藏的东西手机上收藏页是空的」。
// 这里补上服务端接口绑定,界面优先读服务端,离线时回退本机缓存。

/** 一条收藏:文件或文件夹的快捷入口。 */
data class FavoriteItem(
    val vpath: String,
    val name: String,
    val isDir: Boolean,
    val addedAt: Long = 0L,
)

/** 一个收藏夹(把收藏归类);entries 是其中的具体条目,count 仅作展示。 */
data class FavFolder(
    val id: String,
    val name: String,
    val count: Int,
    val entries: List<FavoriteItem> = emptyList(),
)

/** GET /api/favorites → 当前账号的收藏列表(Web 端同款数据)。 */
internal fun LinNasProClient.favoritesList(): List<FavoriteItem> {
    val arr = JSONObject(get("/api/favorites")).optJSONArray("items") ?: JSONArray()
    return (0 until arr.length()).mapNotNull { i ->
        arr.optJSONObject(i)?.let {
            FavoriteItem(
                vpath = it.optString("vpath"),
                name = it.optString("name"),
                isDir = it.optBoolean("isDir"),
                addedAt = it.optLong("addedAt"),
            )
        }
    }.filter { it.vpath.isNotBlank() }
}

/** POST /api/favorites {vpath} → 收藏(已存在时服务端幂等)。 */
internal fun LinNasProClient.favoriteAdd(vpath: String) {
    post("/api/favorites", JSONObject().put("vpath", vpath).toString())
}

/** DELETE /api/favorites?vpath= → 取消收藏。 */
internal fun LinNasProClient.favoriteRemove(vpath: String) {
    del("/api/favorites", mapOf("vpath" to vpath))
}

/** GET /api/favfolders → 收藏夹列表。 */
internal fun LinNasProClient.favFolders(): List<FavFolder> {
    val arr = JSONObject(get("/api/favfolders")).optJSONArray("items") ?: JSONArray()
    return (0 until arr.length()).mapNotNull { i ->
        arr.optJSONObject(i)?.let {
            val entriesArr = it.optJSONArray("entries") ?: JSONArray()
            val entries = (0 until entriesArr.length()).mapNotNull { i ->
                entriesArr.optJSONObject(i)?.let { e ->
                    FavoriteItem(
                        vpath = e.optString("vpath"),
                        name = e.optString("name"),
                        isDir = e.optBoolean("isDir"),
                        addedAt = e.optLong("addedAt"),
                    )
                }
            }.filter { e -> e.vpath.isNotBlank() }
            FavFolder(
                id = it.optString("id"),
                name = it.optString("name"),
                count = entries.size,
                entries = entries,
            )
        }
    }.filter { it.id.isNotBlank() }
}

/** POST /api/favfolders {name} → 新建收藏夹。 */
internal fun LinNasProClient.favFolderCreate(name: String): FavFolder {
    val o = JSONObject(post("/api/favfolders", JSONObject().put("name", name).toString()))
    return FavFolder(o.optString("id"), o.optString("name"), o.optJSONArray("entries")?.length() ?: 0)
}

/** POST /api/favfolders/update {id,name} → 收藏夹重命名。 */
internal fun LinNasProClient.favFolderRename(id: String, name: String): FavFolder {
    val o = JSONObject(
        post("/api/favfolders/update", JSONObject().put("id", id).put("name", name).toString()),
    )
    return FavFolder(o.optString("id"), o.optString("name"), o.optJSONArray("entries")?.length() ?: 0)
}

/** POST /api/favfolders/delete {id} */
internal fun LinNasProClient.favFolderDelete(id: String) {
    post("/api/favfolders/delete", JSONObject().put("id", id).toString())
}

/** POST /api/favfolders/entries {id, vpaths:[]} → 把收藏加入收藏夹。 */
internal fun LinNasProClient.favFolderAdd(id: String, vpaths: List<String>) {
    val arr = JSONArray()
    vpaths.forEach { arr.put(it) }
    post("/api/favfolders/entries", JSONObject().put("id", id).put("vpaths", arr).toString())
}

/** POST /api/favfolders/entries/remove {id, vpaths:[]} */
internal fun LinNasProClient.favFolderRemove(id: String, vpaths: List<String>) {
    val arr = JSONArray()
    vpaths.forEach { arr.put(it) }
    post("/api/favfolders/entries/remove", JSONObject().put("id", id).put("vpaths", arr).toString())
}

/** GET /api/favfolders/entries?id= → 收藏夹里的条目(与收藏列表同结构)。 */
internal fun LinNasProClient.favFolderEntries(id: String): List<FavoriteItem> {
    val o = JSONObject(get("/api/favfolders/entries", mapOf("id" to id)))
    val arr = o.optJSONArray("entries") ?: JSONArray()
    return (0 until arr.length()).mapNotNull { i ->
        arr.optJSONObject(i)?.let {
            FavoriteItem(
                vpath = it.optString("vpath"),
                name = it.optString("name"),
                isDir = it.optBoolean("isDir"),
                addedAt = it.optLong("modTime"),
            )
        }
    }.filter { it.vpath.isNotBlank() && !it.name.isNullOrBlank() }
}
