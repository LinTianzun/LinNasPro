package com.linnaspro.app.ui.doc

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.linnaspro.app.DocRemoteBookList
import com.linnaspro.app.DocRemoteBookmark
import com.linnaspro.app.DocRemoteListItem
import com.linnaspro.app.DocRemoteSaved
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 书签 / 书单跨设备合并:条目 LWW、整单 LWW、删除墓碑传播与本地墓碑维护。 */
@RunWith(RobolectricTestRunner::class)
class NovelSavedSyncTest {
    private lateinit var ctx: Context
    private val vp = "/lib1/books/demo.txt"

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.getSharedPreferences("linnas_doc_reader", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun bm(
        id: String = "bm1",
        at: Long = 100,
        deleted: Boolean = false,
        platform: String = "web",
        pct: Int = 42,
        chapter: Int = 0,
        chapterTitle: String = "",
    ) = DocRemoteBookmark(
        id = id, vpath = vp, name = "demo.txt", page = 0, pct = pct,
        chapter = chapter, para = 0, chapterTitle = chapterTitle, snippet = "",
        platform = platform, at = at, deleted = deleted,
    )

    private fun list(
        id: String = "l1",
        at: Long = 100,
        deleted: Boolean = false,
        name: String = "书单",
        items: List<DocRemoteListItem> = emptyList(),
    ) = DocRemoteBookList(id = id, name = name, createdAt = at, updatedAt = at, deleted = deleted, items = items)

    @Test
    fun remoteWebBookmarkBecomesPctPlaceholder() {
        val res = NovelSavedSync.merge(emptyList(), emptyList(), emptyMap(), emptyMap(), DocRemoteSaved(bookmarks = listOf(bm(at = 200, platform = "web", pct = 63)), bookLists = emptyList()))
        assertEquals(1, res.bookmarks.size)
        val b = res.bookmarks[0]
        assertEquals(63, b.pct)
        assertEquals(-1, b.chapterIndex)
        assertEquals("", b.chapter)
        assertTrue(res.pushBookmarks.isEmpty())
    }

    @Test
    fun newerLocalBookmarkIsPushedEqualRemoteWins() {
        val local = NovelBookmark(id = "bm1", vpath = vp, bookName = "demo.txt", chapter = "第二章", snippet = "", para = 2, pct = 30, at = 300, chapterIndex = 1)
        val remote = bm(at = 200, platform = "android", chapter = 5, chapterTitle = "第六章")
        val res = NovelSavedSync.merge(listOf(local), emptyList(), emptyMap(), emptyMap(), DocRemoteSaved(bookmarks = listOf(remote), bookLists = emptyList()))
        assertEquals(1, res.pushBookmarks.size)
        assertEquals(300L, res.pushBookmarks[0].at)
        assertEquals("android", res.pushBookmarks[0].platform)
        assertEquals(300L, res.bookmarks[0].at)

        val tie = NovelSavedSync.merge(listOf(local.copy(at = 300)), emptyList(), emptyMap(), emptyMap(), DocRemoteSaved(bookmarks = listOf(bm(at = 300, platform = "android", chapter = 7, chapterTitle = "第七章")), bookLists = emptyList()))
        assertEquals(7, tie.bookmarks[0].chapterIndex)
        assertTrue(tie.pushBookmarks.isEmpty())
    }

    @Test
    fun remoteTombstoneRemovesLocalBookmarkAndNewerLocalSurvives() {
        val local = NovelBookmark(id = "bm1", vpath = vp, bookName = "demo.txt", chapter = "第二章", snippet = "", para = 2, pct = 30, at = 100, chapterIndex = 1)
        val remoteDel = bm(at = 200, deleted = true)
        val res = NovelSavedSync.merge(listOf(local), emptyList(), emptyMap(), emptyMap(), DocRemoteSaved(bookmarks = listOf(remoteDel), bookLists = emptyList()))
        assertTrue(res.bookmarks.isEmpty())
        assertTrue(res.bookmarkTombs.containsKey("bm1"))

        val res2 = NovelSavedSync.merge(listOf(local.copy(at = 500)), emptyList(), emptyMap(), emptyMap(), DocRemoteSaved(bookmarks = listOf(remoteDel), bookLists = emptyList()))
        assertEquals(1, res2.bookmarks.size)
        assertEquals(500L, res2.bookmarks[0].at)
        assertEquals(1, res2.pushBookmarks.size)
    }

    @Test
    fun listWholeSnapshotLwwAndTombstone() {
        val local = DocBookList(id = "l1", name = "我的书单", createdAt = 100, updatedAt = 300, items = listOf(DocSaved(vpath = vp, name = "demo.txt", at = 300)))
        val remoteNewer = list(at = 200, name = "远端旧名")
        val res = NovelSavedSync.merge(emptyList(), listOf(local), emptyMap(), emptyMap(), DocRemoteSaved(bookmarks = emptyList(), bookLists = listOf(remoteNewer)))
        assertEquals(1, res.pushLists.size)
        assertEquals("我的书单", res.lists[0].name)

        val remoteWin = list(at = 400, name = "远端新名", items = listOf(DocRemoteListItem(path = vp, name = "demo.txt", size = 10, modTime = 1, page = 0, pct = 20, at = 400)))
        val res2 = NovelSavedSync.merge(emptyList(), listOf(local), emptyMap(), emptyMap(), DocRemoteSaved(bookmarks = emptyList(), bookLists = listOf(remoteWin)))
        assertEquals("远端新名", res2.lists[0].name)
        assertEquals(400L, res2.lists[0].updatedAt)
        assertTrue(res2.pushLists.isEmpty())

        val del = list(at = 600, deleted = true)
        val res3 = NovelSavedSync.merge(emptyList(), listOf(local), emptyMap(), emptyMap(), DocRemoteSaved(bookmarks = emptyList(), bookLists = listOf(del)))
        assertTrue(res3.lists.isEmpty())
        assertTrue(res3.listTombs.containsKey("l1"))
    }

    @Test
    fun storeMaintainsTombstonesAndNotifiesOnChange() {
        var ticks = 0
        val store = NovelStore(ctx) { ticks++ }
        val added = store.addBookmark(vpath = vp, bookName = "demo.txt", chapter = "第一章", snippet = "片段", para = 1, pct = 10, chapterIndex = 0)
        assertTrue(added != null)
        assertEquals(1, ticks)
        store.removeBookmark(added!!.id)
        // 墓碑已写入;远端同 id 的更旧记录不会复活,更新的恢复记录可以回来。
        val remoteOld = bm(id = added.id, at = added.at, deleted = false)
        val push = store.mergeRemoteSaved(DocRemoteSaved(bookmarks = listOf(remoteOld), bookLists = emptyList()))
        assertTrue(store.loadBookmarks().isEmpty())
        assertTrue(push.bookmarks.none { it.id == added.id && !it.deleted })
        assertTrue(store.mergeRemoteSaved(DocRemoteSaved(bookmarks = listOf(remoteOld), bookLists = emptyList())).bookmarks.none { !it.deleted })

        val listAdded = DocBookList(id = "l1", name = "书单", createdAt = 100, updatedAt = 100, items = emptyList())
        store.saveBookLists(listOf(listAdded))
        assertTrue(store.loadBookLists().isNotEmpty())
        val before = ticks
        store.saveBookLists(emptyList())
        assertTrue(store.loadBookLists().isEmpty())
        assertTrue(ticks > before)
        val listPush = store.mergeRemoteSaved(DocRemoteSaved(bookmarks = emptyList(), bookLists = emptyList()))
        assertTrue(listPush.bookLists.any { it.id == "l1" && it.deleted })
    }

    @Test
    fun deletingAllListsDoesNotResurrectLegacyShelf() {
        val prefs = ctx.getSharedPreferences("linnas_doc_reader", Context.MODE_PRIVATE)
        prefs.edit()
            .putString("shelf", """[{"vpath":"$vp","name":"demo.txt","page":1,"pct":10,"at":10}]""")
            .commit()
        val store = NovelStore(ctx)
        // 首次读取迁移旧书单;保存为空(用户删空)后不再回退旧数据。
        assertEquals(1, store.loadBookLists().size)
        store.saveBookLists(emptyList())
        assertTrue(store.loadBookLists().isEmpty())
    }
}