package com.linnaspro.app.ui.vault

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase B②:保险箱从 XML 行视图改成 Compose 状态驱动后,这里固定住状态语义 ——
 * 锁定态必须清掉提示、进度与选中,列表状态与多选状态互不影响。
 */
class VaultScreenTest {

    @Test
    fun `初始为锁定态且没有提示和数据`() {
        val ui = VaultUiState()
        assertFalse(ui.unlocked)
        assertEquals("", ui.hint)
        assertTrue(ui.items.isEmpty())
        assertFalse(ui.empty)
        assertTrue(ui.selection.isEmpty())
        assertNull(ui.progressLabel)
        assertNull(ui.progressPct)
    }

    @Test
    fun `列表与多选互不影响`() {
        val ui = VaultUiState()
        val items = listOf(
            VaultItem("..", ".. 返回上级", "", isDir = true, up = true),
            VaultItem("a.mp4", "a.mp4", "12.0 MB", isDir = false, thumbUrl = "http://x/t.jpg"),
        )
        ui.items = items
        ui.selection = setOf("a.mp4")
        assertEquals(2, ui.items.size)
        assertEquals(setOf("a.mp4"), ui.selection)
        // 清空选中不应动列表
        ui.selection = emptySet()
        assertEquals(2, ui.items.size)
    }

    @Test
    fun `进度用 label 控制显隐,pct 为 null 表示不确定进度`() {
        val ui = VaultUiState()
        ui.progressLabel = "上传 1/2 · a.mp4"
        assertNull(ui.progressPct)
        ui.progressPct = 0.42f
        assertEquals(0.42f, ui.progressPct!!, 0.0001f)
        ui.progressLabel = null
        ui.progressPct = null
        assertNull(ui.progressLabel)
    }

    @Test
    fun `返回上级条目只有 rel 与 up 有意义`() {
        val up = VaultItem(rel = "..", name = ".. 返回上级", meta = "", isDir = true, up = true)
        assertTrue(up.up)
        assertNull(up.thumbUrl)
        assertEquals("", up.meta)
    }
}
