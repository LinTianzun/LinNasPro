package com.linnaspro.app

import com.linnaspro.app.domain.Tab
import com.linnaspro.app.domain.TabState
import com.linnaspro.app.domain.TabViewState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v4（1.9.0）：底部 5 Tab 纯状态单测，口径与 MainActivity.setupBottomNav / poller 一致。 */
class TabStateTest {

    @Test
    fun `tab 顺序与底部导航菜单一致`() {
        assertEquals(
            listOf(Tab.Home, Tab.Files, Tab.Media, Tab.Transfers, Tab.Me),
            Tab.inOrder,
        )
    }

    @Test
    fun `fromId 按资源 id 反查`() {
        assertEquals(Tab.Home, Tab.fromId(1, 1, 2, 3, 4, 5))
        assertEquals(Tab.Files, Tab.fromId(2, 1, 2, 3, 4, 5))
        assertEquals(Tab.Media, Tab.fromId(3, 1, 2, 3, 4, 5))
        assertEquals(Tab.Transfers, Tab.fromId(4, 1, 2, 3, 4, 5))
        assertEquals(Tab.Me, Tab.fromId(5, 1, 2, 3, 4, 5))
        // 未知 id（例如旧版本存的 tab_settings）回退首页，而不是崩。
        assertEquals(Tab.Home, Tab.fromId(99, 1, 2, 3, 4, 5))
    }

    @Test
    fun `持久化键往返`() {
        Tab.inOrder.forEach { tab ->
            assertEquals(tab, Tab.fromKey(Tab.keyOf(tab)))
        }
        assertEquals(Tab.Me, Tab.fromKey("ME"))
        assertNull(Tab.fromKey(null))
        assertNull(Tab.fromKey("Settings"))
    }

    @Test
    fun `首页与我的页没有 FAB`() {
        listOf(Tab.Home, Tab.Files).forEach { tab ->
            val v = TabViewState.of(tab, canWrite = true)
            assertEquals("tab=$tab", tab == Tab.Files, v.showFab)
        }
    }

    @Test
    fun `文件页只读时隐藏 FAB`() {
        assertFalse(TabViewState.of(Tab.Files, canWrite = false).showFab)
    }

    @Test
    fun `非文件页一律不显示 FAB`() {
        listOf(Tab.Home, Tab.Media, Tab.Transfers, Tab.Me).forEach { tab ->
            assertFalse("tab=$tab", TabViewState.of(tab, canWrite = true).showFab)
        }
    }

    @Test
    fun `只有传输页轮询`() {
        assertTrue(TabViewState.of(Tab.Transfers, canWrite = true).pollTransfers)
        listOf(Tab.Home, Tab.Files, Tab.Media, Tab.Me).forEach { tab ->
            assertFalse("tab=$tab", TabViewState.of(tab, canWrite = true).pollTransfers)
        }
    }

    @Test
    fun `每个 tab 只有对应 page 可见`() {
        Tab.inOrder.forEach { tab ->
            val v = TabViewState.of(tab, canWrite = true)
            assertEquals(
                "tab=$tab",
                1,
                listOf(v.showHome, v.showFiles, v.showMedia, v.showTransfers, v.showMe).count { it },
            )
        }
    }

    @Test
    fun `select 切换 current 并返回对应视图状态`() {
        val s = TabState()
        assertEquals(Tab.Home, s.current)
        val v = s.select(Tab.Me, canWrite = true)
        assertEquals(Tab.Me, s.current)
        assertEquals(Tab.Me, v.tab)
        assertTrue(v.showMe)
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
        assertEquals(Tab.Files, TabState(Tab.Files).current)
    }
}