package com.linnaspro.app

import com.linnaspro.app.domain.Tab
import com.linnaspro.app.domain.TabState
import com.linnaspro.app.domain.TabViewState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Phase A3a:底部 4 Tab 纯状态单测,口径与旧 setupBottomNav / poller 一致。 */
class TabStateTest {

    @Test
    fun `tab 顺序与 selectTab 的 index 数组一致`() {
        assertEquals(listOf(Tab.Files, Tab.Media, Tab.Transfers, Tab.Settings), Tab.inOrder)
    }

    @Test
    fun `fromId 按资源 id 反查`() {
        assertEquals(Tab.Files, Tab.fromId(1, 1, 2, 3, 4))
        assertEquals(Tab.Media, Tab.fromId(2, 1, 2, 3, 4))
        assertEquals(Tab.Transfers, Tab.fromId(3, 1, 2, 3, 4))
        assertEquals(Tab.Settings, Tab.fromId(4, 1, 2, 3, 4))
        assertEquals(Tab.Files, Tab.fromId(99, 1, 2, 3, 4))
    }

    @Test
    fun `文件页只有文件可见且可写时显示 FAB`() {
        val v = TabViewState.of(Tab.Files, canWrite = true)
        assertTrue(v.showFiles)
        assertFalse(v.showMedia)
        assertFalse(v.showTransfers)
        assertFalse(v.showSettings)
        assertTrue(v.showFab)
        assertFalse(v.pollTransfers)
    }

    @Test
    fun `文件页只读时隐藏 FAB`() {
        assertFalse(TabViewState.of(Tab.Files, canWrite = false).showFab)
    }

    @Test
    fun `非文件页一律不显示 FAB`() {
        listOf(Tab.Media, Tab.Transfers, Tab.Settings).forEach { tab ->
            assertFalse("tab=$tab", TabViewState.of(tab, canWrite = true).showFab)
        }
    }

    @Test
    fun `只有传输页轮询`() {
        assertTrue(TabViewState.of(Tab.Transfers, canWrite = true).pollTransfers)
        listOf(Tab.Files, Tab.Media, Tab.Settings).forEach { tab ->
            assertFalse("tab=$tab", TabViewState.of(tab, canWrite = true).pollTransfers)
        }
    }

    @Test
    fun `每个 tab 只有对应 page 可见`() {
        Tab.inOrder.forEach { tab ->
            val v = TabViewState.of(tab, canWrite = true)
            assertEquals("tab=$tab", 1, listOf(v.showFiles, v.showMedia, v.showTransfers, v.showSettings).count { it })
        }
    }

    @Test
    fun `select 切换 current 并返回对应视图状态`() {
        val s = TabState()
        assertEquals(Tab.Files, s.current)
        val v = s.select(Tab.Settings, canWrite = true)
        assertEquals(Tab.Settings, s.current)
        assertEquals(Tab.Settings, v.tab)
        assertTrue(v.showSettings)
    }

    @Test
    fun `restore 等同 select 并覆盖当前 tab`() {
        val s = TabState().apply { select(Tab.Media, true) }
        val v = s.restore(Tab.Transfers, false)
        assertEquals(Tab.Transfers, s.current)
        assertTrue(v.showTransfers)
        assertFalse(v.showFab)
    }

    @Test
    fun `初始 tab 可指定`() {
        assertEquals(Tab.Media, TabState(Tab.Media).current)
    }
}
