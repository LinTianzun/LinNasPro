package com.linnaspro.app.ui.trash

import android.content.Context
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import com.linnaspro.app.Library
import com.linnaspro.app.TrashItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** B③-6 / 回收站重绘:行副标题、原位置、剩余天数与提示文案(i18n-3 起文案走资源)。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN")
class TrashScreenTest {

    private val resources: Resources get() = ApplicationProvider.getApplicationContext<Context>().resources

    private fun item(origPath: String = "/data/media/movies/a.mkv"): TrashItem = TrashItem(
        id = "t1",
        name = "a.mkv",
        origPath = origPath,
        libId = "lib1",
        size = 2048,
        modTime = 0,
        isDir = false,
        trashedAt = 1_700_000_000_000L,
    )

    @Test
    fun metaHasOriginDateAndRemainingDays() {
        val meta = trashMetaLabel(resources, origin = "影音库/movies", trashedAt = 1_700_000_000_000L, remainingDays = 12)
        assertTrue(meta.startsWith("影音库/movies"))
        assertTrue(meta.contains("删除于"))
        assertTrue(meta.contains("剩 12 天"))
        assertEquals(2, meta.count { it == '·' })
    }

    @Test
    fun metaFallsBackWhenTrashedAtMissing() {
        val meta = trashMetaLabel(resources, origin = "影音库", trashedAt = 0L, remainingDays = 30)
        assertTrue(meta.contains("未知"))
        assertTrue(meta.contains("剩 30 天"))
    }

    @Test
    fun remainingDaysCountsDownAndNeverNegative() {
        val now = 1_700_000_000_000L
        assertEquals(30, trashRemainingDays(now, 30, now))
        assertEquals(27, trashRemainingDays(now - 3 * 86_400_000L, 30, now))
        assertEquals(0, trashRemainingDays(now - 40 * 86_400_000L, 30, now))
        // 删除时间未知时按整段保留期算
        assertEquals(30, trashRemainingDays(0L, 30, now))
    }

    @Test
    fun originUsesLibraryNameAndRelativeDir() {
        val lib = Library(id = "lib1", name = "影音库", path = "/data/media")
        assertEquals("影音库/movies", trashOriginLabel(item(), lib, "未知位置"))
        assertEquals("影音库", trashOriginLabel(item("/data/media/a.mkv"), lib, "未知位置"))
        // 拿不到库时退回物理路径的父目录名
        assertEquals("movies", trashOriginLabel(item(), null, "未知位置"))
        assertEquals("未知位置", trashOriginLabel(item("/"), null, "未知位置"))
    }

    @Test
    fun hintReflectsCount() {
        assertEquals("回收站是空的", trashHintText(resources, 0))
        assertEquals("共 3 个已删除条目", trashHintText(resources, 3))
    }

    @Test
    fun stateStartsAtServerDefaults() {
        val state = TrashUiState()
        assertEquals(30, state.retentionDays)
        assertEquals(emptyList<TrashRow>(), state.rows)
        assertEquals(false, state.empty)
        assertFalse(state.readOnly)
    }
}
