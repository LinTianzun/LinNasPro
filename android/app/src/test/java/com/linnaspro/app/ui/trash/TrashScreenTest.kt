package com.linnaspro.app.ui.trash

import android.content.Context
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** B③-6:回收站行的副标题与提示文案(i18n-3 起文案走资源)。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "zh-rCN")
class TrashScreenTest {

    private val resources: Resources get() = ApplicationProvider.getApplicationContext<Context>().resources

    @Test
    fun metaContainsSizeTimeAndLibrary() {
        val meta = trashMetaLabel(size = 2048, trashedAt = 1_700_000_000, libName = "影音库")
        assertTrue(meta.startsWith("2.0 KB"))
        assertTrue(meta.contains("影音库"))
        assertTrue(meta.count { it == '·' } == 2)
    }

    @Test
    fun metaOmitsMissingParts() {
        val meta = trashMetaLabel(size = 1024, trashedAt = 0, libName = null)
        assertEquals("1.0 KB", meta)
        assertEquals("1.0 KB", trashMetaLabel(1024, 0, "  "))
        assertTrue(trashMetaLabel(1024, 0, "库").count { it == '·' } == 1)
    }

    @Test
    fun hintReflectsCount() {
        assertEquals("回收站是空的", trashHintText(resources, 0))
        assertEquals("共 3 个已删除条目", trashHintText(resources, 3))
    }

    @Test
    fun stateStartsUnsetSoScreenFallsBackToDefaultHint() {
        val state = TrashUiState()
        assertEquals("", state.hint)
        assertEquals(emptyList<TrashRow>(), state.rows)
        assertEquals(false, state.empty)
    }
}
