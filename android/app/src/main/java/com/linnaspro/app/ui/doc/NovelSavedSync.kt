package com.linnaspro.app.ui.doc

import com.linnaspro.app.DocRemoteBookList
import com.linnaspro.app.DocRemoteBookmark
import com.linnaspro.app.DocRemoteListItem
import com.linnaspro.app.DocRemoteSaved
import com.linnaspro.app.LinNasProClient
import com.linnaspro.app.docSavedGet
import com.linnaspro.app.docSavedSync

/** 书签 / 书单跨设备合并结果:合并后的本机数据、墓碑,以及需要回推服务端的本地较新记录。 */
data class NovelSavedMergeResult(
    val bookmarks: List<NovelBookmark>,
    val lists: List<DocBookList>,
    val bookmarkTombs: Map<String, DocRemoteBookmark>,
    val listTombs: Map<String, DocRemoteBookList>,
    val pushBookmarks: List<DocRemoteBookmark>,
    val pushLists: List<DocRemoteBookList>,
)

/**
 * 文档书签 / 书单跨设备合并纯逻辑(与 Web 的 docSavedSync.ts 同口径):
 * - 书签按 id 条目级 LWW(at,含删除墓碑);
 * - 书单按 id 整单 LWW(updatedAt,含删除墓碑);
 * - 时间戳相等时远端优先,保证多端最终收敛。
 */
object NovelSavedSync {
    const val MAX_BOOKMARKS = 400
    const val MAX_TOMBS = 800
    const val MAX_LIST_TOMBS = 100
    const val MAX_ITEMS = 200

    private fun validPath(vp: String): Boolean =
        vp.isNotEmpty() && vp.startsWith("/") && !vp.contains("..") && vp.length <= 4096

    private fun baseName(vp: String): String = vp.substringAfterLast('/').ifBlank { vp }

    fun bookmarkToRemote(b: NovelBookmark): DocRemoteBookmark = DocRemoteBookmark(
        id = b.id,
        vpath = b.vpath,
        name = b.bookName,
        page = 0,
        pct = b.pct.coerceIn(0, 100),
        chapter = if (b.chapterIndex >= 0) b.chapterIndex else 0,
        para = b.para.coerceAtLeast(0),
        chapterTitle = b.chapter.take(160),
        snippet = b.snippet.take(240),
        platform = "android",
        at = b.at.coerceAtLeast(0L),
        deleted = false,
    )

    fun bookmarkFromRemote(r: DocRemoteBookmark): NovelBookmark? {
        if (r.deleted || r.id.isBlank() || !validPath(r.vpath)) return null
        val fromAndroid = r.platform == "android"
        val chapterTitle = if (fromAndroid) r.chapterTitle else ""
        val chapterIdx = if (fromAndroid && r.chapterTitle.isNotBlank()) r.chapter else -1
        return NovelBookmark(
            id = r.id.take(128),
            vpath = r.vpath,
            bookName = r.name.ifBlank { baseName(r.vpath) },
            chapter = chapterTitle,
            snippet = r.snippet.take(120),
            para = r.para.coerceAtLeast(0),
            pct = r.pct.coerceIn(0, 100),
            at = r.at.coerceAtLeast(0L),
            chapterIndex = chapterIdx,
        )
    }

    fun listToRemote(l: DocBookList): DocRemoteBookList {
        val items = l.items.take(MAX_ITEMS).map { d ->
            DocRemoteListItem(
                path = d.vpath,
                name = d.name,
                size = d.size.coerceAtLeast(0L),
                modTime = d.modTime.coerceAtLeast(0L),
                page = d.page.coerceAtLeast(0),
                pct = d.pct.coerceIn(0, 100),
                at = d.at.coerceAtLeast(0L),
            )
        }
        val updatedAt = maxOf(
            l.updatedAt.coerceAtLeast(0L),
            l.createdAt.coerceAtLeast(0L),
            items.maxOfOrNull { it.at } ?: 0L,
        )
        return DocRemoteBookList(
            id = l.id,
            name = l.name.take(DocBookLists.NAME_MAX),
            createdAt = l.createdAt.coerceAtLeast(0L).takeIf { it > 0 } ?: updatedAt,
            updatedAt = updatedAt,
            deleted = false,
            items = items,
        )
    }

    fun listFromRemote(r: DocRemoteBookList): DocBookList? {
        if (r.deleted || r.id.isBlank() || r.name.isBlank()) return null
        val seen = HashSet<String>()
        val items = ArrayList<DocSaved>()
        for (it in r.items) {
            if (!validPath(it.path) || !seen.add(it.path)) continue
            items += DocSaved(
                vpath = it.path,
                name = it.name.ifBlank { baseName(it.path) },
                page = it.page.coerceAtLeast(0),
                pct = it.pct.coerceIn(0, 100),
                size = it.size.coerceAtLeast(0L),
                modTime = it.modTime.coerceAtLeast(0L),
                at = it.at.coerceAtLeast(0L),
            )
            if (items.size >= MAX_ITEMS) break
        }
        return DocBookList(
            id = r.id.take(128),
            name = r.name.trim().take(DocBookLists.NAME_MAX),
            createdAt = r.createdAt.coerceAtLeast(0L).takeIf { it > 0 } ?: r.updatedAt,
            updatedAt = r.updatedAt.coerceAtLeast(0L),
            items = items,
        )
    }

    private fun normalizeRemoteBookmark(r: DocRemoteBookmark): DocRemoteBookmark? {
        val id = r.id.trim().take(128)
        if (id.isEmpty()) return null
        if (!r.deleted && !validPath(r.vpath)) return null
        if (r.deleted && r.vpath.isNotEmpty() && !validPath(r.vpath)) return null
        return r.copy(
            id = id,
            name = r.name.take(160),
            chapterTitle = r.chapterTitle.take(160),
            snippet = r.snippet.take(240),
            pct = r.pct.coerceIn(0, 100),
            page = r.page.coerceAtLeast(0),
            chapter = r.chapter.coerceAtLeast(0),
            para = r.para.coerceAtLeast(0),
            platform = if (r.platform == "web" || r.platform == "android") r.platform else "",
            at = r.at.coerceAtLeast(0L),
        )
    }

    private fun normalizeRemoteList(r: DocRemoteBookList): DocRemoteBookList? {
        val id = r.id.trim().take(128)
        if (id.isEmpty()) return null
        val name = r.name.trim().take(DocBookLists.NAME_MAX)
        if (!r.deleted && name.isEmpty()) return null
        val items = if (r.deleted) emptyList() else r.items.take(MAX_ITEMS).filter { validPath(it.path) }
        return r.copy(
            id = id,
            name = name,
            createdAt = r.createdAt.coerceAtLeast(0L),
            updatedAt = r.updatedAt.coerceAtLeast(0L),
            deleted = r.deleted,
            items = items,
        )
    }

    fun merge(
        localBookmarks: List<NovelBookmark>,
        localLists: List<DocBookList>,
        localBookmarkTombs: Map<String, DocRemoteBookmark>,
        localListTombs: Map<String, DocRemoteBookList>,
        remote: DocRemoteSaved,
    ): NovelSavedMergeResult {
        val outBmTombs = LinkedHashMap<String, DocRemoteBookmark>()
        localBookmarkTombs.forEach { (k, v) -> if (v.deleted) outBmTombs[k] = v.copy(deleted = true) }
        val outListTombs = LinkedHashMap<String, DocRemoteBookList>()
        localListTombs.forEach { (k, v) -> if (v.deleted) outListTombs[k] = v.copy(deleted = true, items = emptyList()) }

        val remoteBm = LinkedHashMap<String, DocRemoteBookmark>()
        for (raw in remote.bookmarks) {
            val b = normalizeRemoteBookmark(raw) ?: continue
            val prev = remoteBm[b.id]
            if (prev == null || b.at > prev.at) remoteBm[b.id] = b
        }
        val localActiveBm = LinkedHashMap<String, DocRemoteBookmark>()
        for (b in localBookmarks) {
            if (b.id.isBlank() || !validPath(b.vpath)) continue
            localActiveBm[b.id] = bookmarkToRemote(b)
        }
        val outBm = LinkedHashMap<String, NovelBookmark>()
        val pushBm = ArrayList<DocRemoteBookmark>()
        val bmIds = LinkedHashSet<String>()
        bmIds.addAll(localActiveBm.keys)
        bmIds.addAll(outBmTombs.keys)
        bmIds.addAll(remoteBm.keys)
        for (id in bmIds) {
            val active = localActiveBm[id]
            val tomb = outBmTombs[id]
            val localRec: DocRemoteBookmark? = active ?: tomb?.copy(deleted = true)
            val remoteRec = remoteBm[id]
            if (localRec == null && remoteRec == null) continue
            val remoteWins = remoteRec != null && (localRec == null || remoteRec.at >= localRec.at)
            val winner = if (remoteWins) remoteRec!! else localRec!!
            if (!remoteWins && localRec != null) pushBm += localRec
            if (winner.deleted) {
                outBm.remove(id)
                outBmTombs[id] = winner.copy(deleted = true)
            } else {
                outBmTombs.remove(id)
                bookmarkFromRemote(winner)?.let { outBm[id] = it }
            }
        }
        // 活动条目若已恢复,清掉旧墓碑。
        for (id in outBm.keys) outBmTombs.remove(id)

        val remoteLists = LinkedHashMap<String, DocRemoteBookList>()
        for (raw in remote.bookLists) {
            val l = normalizeRemoteList(raw) ?: continue
            val prev = remoteLists[l.id]
            if (prev == null || l.updatedAt > prev.updatedAt) remoteLists[l.id] = l
        }
        val localActiveLists = LinkedHashMap<String, DocRemoteBookList>()
        for (l in localLists) {
            if (l.id.isBlank() || l.name.isBlank()) continue
            localActiveLists[l.id] = listToRemote(l)
        }
        val outLists = LinkedHashMap<String, DocBookList>()
        val pushLists = ArrayList<DocRemoteBookList>()
        val listIds = LinkedHashSet<String>()
        listIds.addAll(localActiveLists.keys)
        listIds.addAll(outListTombs.keys)
        listIds.addAll(remoteLists.keys)
        for (id in listIds) {
            val active = localActiveLists[id]
            val tomb = outListTombs[id]
            val localRec: DocRemoteBookList? = active ?: tomb?.copy(deleted = true, items = emptyList())
            val remoteRec = remoteLists[id]
            if (localRec == null && remoteRec == null) continue
            val remoteWins = remoteRec != null && (localRec == null || remoteRec.updatedAt >= localRec.updatedAt)
            val winner = if (remoteWins) remoteRec!! else localRec!!
            if (!remoteWins && localRec != null) pushLists += localRec
            if (winner.deleted) {
                outLists.remove(id)
                outListTombs[id] = winner.copy(deleted = true, items = emptyList())
            } else {
                outListTombs.remove(id)
                listFromRemote(winner)?.let { outLists[id] = it }
            }
        }
        for (id in outLists.keys) outListTombs.remove(id)

        return NovelSavedMergeResult(
            bookmarks = outBm.values.sortedByDescending { it.at }.take(MAX_BOOKMARKS),
            lists = outLists.values.take(DocBookLists.MAX_LISTS),
            bookmarkTombs = outBmTombs.entries.sortedByDescending { it.value.at }.take(MAX_TOMBS).associate { it.key to it.value },
            listTombs = outListTombs.entries.sortedByDescending { it.value.updatedAt }.take(MAX_LIST_TOMBS).associate { it.key to it.value },
            pushBookmarks = pushBm.take(MAX_BOOKMARKS),
            pushLists = pushLists.take(DocBookLists.MAX_LISTS),
        )
    }
}

/**
 * 拉取远端书签 / 书单并与本机合并;若有本机较新记录则回推一次并再次合并确认。
 * 离线 / 旧服务端失败时静默保持本机数据。
 */
internal fun LinNasProClient.syncDocSaved(store: NovelStore) {
    val remote = docSavedGet() ?: return
    val push = store.mergeRemoteSaved(remote)
    if (push.bookmarks.isEmpty() && push.bookLists.isEmpty()) return
    val confirmed = docSavedSync(push.bookmarks, push.bookLists) ?: return
    store.mergeRemoteSaved(confirmed)
}