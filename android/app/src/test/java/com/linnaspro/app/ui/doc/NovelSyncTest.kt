package com.linnaspro.app.ui.doc

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.linnaspro.app.DocRemoteProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 跨设备阅读进度合并(last-write-wins / Web 百分比占位 / 重置语义)。 */
@RunWith(RobolectricTestRunner::class)
class NovelSyncTest {
    private lateinit var ctx: Context
    private lateinit var store: NovelStore
    private val vp = "/lib1/books/demo.txt"

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        ctx.getSharedPreferences("linnas_doc_reader", Context.MODE_PRIVATE).edit().clear().commit()
        store = NovelStore(ctx)
    }

    private fun remote(
        at: Long,
        pct: Int = 42,
        chapter: Int = 3,
        para: Int = 5,
        mode: String = "Scroll",
        platform: String = "android",
        page: Int = 0,
    ) = DocRemoteProgress(
        vpath = vp, chapter = chapter, para = para, page = page, pct = pct,
        chapterTitle = "第四章", mode = mode, platform = platform,
        words = 2000, chapterCount = 20, at = at,
    )

    @Test
    fun newerRemoteAndroidProgressReplacesLocalAndRestoresExactPosition() {
        store.saveMeta(vp, NovelBookMeta(chapter = 0, para = 0, pct = 10, at = 100, mode = "Scroll", words = 500, chapterCount = 10))
        assertFalse(store.mergeRemoteProgress(vp, remote(at = 200)))
        val m = store.loadMeta(vp)!!
        assertEquals(3, m.chapter)
        assertEquals(5, m.para)
        assertEquals(42, m.pct)
        assertEquals("Scroll", m.mode)
        assertEquals(200L, m.at)
        assertEquals(2000, m.words)
        assertEquals(20, m.chapterCount)
    }

    @Test
    fun newerWebProgressBecomesPctPlaceholder() {
        store.saveMeta(vp, NovelBookMeta(chapter = 0, para = 0, pct = 5, at = 100, mode = "Scroll"))
        assertFalse(store.mergeRemoteProgress(vp, remote(at = 300, pct = 63, mode = "Novel", platform = "web", page = 999)))
        val m = store.loadMeta(vp)!!
        assertEquals("Pct", m.mode)
        assertEquals(63, m.pct)
        assertEquals(0, m.chapter)
        assertEquals(300L, m.at)
    }

    @Test
    fun newerLocalProgressIsKeptAndReportedForUpload() {
        val local = NovelBookMeta(chapter = 2, para = 7, pct = 55, at = 500, mode = "Horizontal")
        store.saveMeta(vp, local)
        assertTrue(store.mergeRemoteProgress(vp, remote(at = 400)))
        val m = store.loadMeta(vp)!!
        assertEquals(2, m.chapter)
        assertEquals(7, m.para)
        assertEquals(55, m.pct)
        assertEquals("Horizontal", m.mode)
        assertEquals(500L, m.at)
    }

    @Test
    fun newerResetClearsLocalProgressInsteadOfBeingRevived() {
        store.saveMeta(vp, NovelBookMeta(chapter = 3, para = 5, pct = 42, at = 100, mode = "Scroll", words = 1000, chapterCount = 10))
        assertFalse(store.mergeRemoteProgress(vp, remote(at = 900, pct = 0, chapter = 0, para = 0, mode = "", platform = "android")))
        val m = store.loadMeta(vp)!!
        assertEquals(0, m.pct)
        assertEquals(0, m.chapter)
        assertEquals(0L, m.at)
        assertEquals("", m.mode)
        assertEquals(2000, m.words)
    }

    @Test
    fun mergeAllReturnsOnlyLocalNewerNonPlaceholderItems() {
        val local = "/lib1/books/local.txt"
        val web = "/lib1/books/web.txt"
        store.saveMeta(local, NovelBookMeta(chapter = 1, para = 2, pct = 30, at = 800, mode = "Vertical"))
        store.saveMeta(web, NovelBookMeta(chapter = 0, para = 0, pct = 20, at = 100, mode = "Pct"))
        val items = listOf(
            remote(at = 500).copy(vpath = local),
            remote(at = 600, pct = 70, mode = "Novel", platform = "web").copy(vpath = web),
        )
        val pending = store.mergeRemoteProgressAll(items)
        assertEquals(1, pending.size)
        assertEquals(local, pending[0].first)
        assertEquals(30, pending[0].second.pct)
        assertEquals(70, store.loadMeta(web)!!.pct)
        assertEquals("Pct", store.loadMeta(web)!!.mode)
    }
}