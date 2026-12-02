package com.linnaspro.app.ui.trash

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** B③-6:回收站行的副标题与提示文案(纯逻辑)。 */
class TrashScreenTest {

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
        assertEquals("回收站是空的", trashHint(0))
        assertEquals("共 3 个已删除条目", trashHint(3))
    }

    @Test
    fun stateStartsFromDocumentedDefaults() {
        val state = TrashUiState()
        assertEquals(DEFAULT_HINT, state.hint)
        assertEquals(emptyList<TrashRow>(), state.rows)
        assertEquals(false, state.empty)
    }
}
