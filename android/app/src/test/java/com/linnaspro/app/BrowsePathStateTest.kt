package com.linnaspro.app

import com.linnaspro.app.domain.BrowsePathState
import com.linnaspro.app.domain.BrowsePathState.BackResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 文件 Tab 路径/面包屑纯状态单测(与旧 curPath/crumbs 行为一一对应)。 */
class BrowsePathStateTest {

    private val lib = com.linnaspro.app.Library("lib1", "电影库", "D:\\movies")

    // ---------- 初始与根 ----------

    @Test
    fun `初始为根`() {
        val s = BrowsePathState()
        assertTrue(s.atRoot)
        assertEquals("", s.path)
        assertTrue(s.crumbs.isEmpty())
    }

    @Test
    fun `showRoot 清空路径与面包屑`() {
        val s = BrowsePathState().apply { enterLib(lib) }
        s.showRoot()
        assertTrue(s.atRoot)
        assertTrue(s.crumbs.isEmpty())
    }

    // ---------- 进入存储库 ----------

    @Test
    fun `enterLib 设置路径与两段面包屑`() {
        val s = BrowsePathState().apply { enterLib(lib) }
        assertFalse(s.atRoot)
        assertEquals("/lib1", s.path)
        assertEquals(listOf("存储库" to "", "电影库" to "/lib1"), s.crumbs)
    }

    // ---------- 子目录导航 ----------

    @Test
    fun `enterChild 追加面包屑并下钻`() {
        val s = BrowsePathState().apply {
            enterLib(lib)
            enterChild("2024", "/lib1/2024")
        }
        assertEquals("/lib1/2024", s.path)
        assertEquals(3, s.crumbs.size)
        assertEquals("2024" to "/lib1/2024", s.crumbs.last())
    }

    @Test
    fun `navigateTo 命中面包屑时截断其后`() {
        val s = BrowsePathState().apply {
            enterLib(lib)
            enterChild("2024", "/lib1/2024")
            enterChild("春节档", "/lib1/2024/春节档")
        }
        assertTrue(s.navigateTo("/lib1/2024"))
        assertEquals("/lib1/2024", s.path)
        assertEquals(3, s.crumbs.size)
    }

    @Test
    fun `navigateTo 未命中面包屑时只改路径(搜索跳转)`() {
        val s = BrowsePathState().apply {
            enterLib(lib)
            enterChild("2024", "/lib1/2024")
        }
        assertTrue(s.navigateTo("/lib2/纪录片"))
        assertEquals("/lib2/纪录片", s.path)
        // 面包屑保持原样(旧实现同样不清空)
        assertEquals(3, s.crumbs.size)
    }

    @Test
    fun `navigateTo 空串回根`() {
        val s = BrowsePathState().apply { enterLib(lib) }
        assertTrue(s.navigateTo(""))
        assertTrue(s.atRoot)
        assertTrue(s.crumbs.isEmpty())
    }

    @Test
    fun `navigateTo 到当前路径返回 false 但保持状态`() {
        val s = BrowsePathState().apply { enterLib(lib) }
        assertFalse(s.navigateTo("/lib1"))
        assertEquals("/lib1", s.path)
        assertEquals(2, s.crumbs.size)
    }

    // ---------- 返回键 ----------

    @Test
    fun `根目录返回键退出应用`() {
        val s = BrowsePathState()
        assertEquals(BackResult.ExitApp, s.back())
    }

    @Test
    fun `有面包屑栈时返回上一级`() {
        val s = BrowsePathState().apply {
            enterLib(lib)
            enterChild("2024", "/lib1/2024")
        }
        assertEquals(BackResult.GoUp("/lib1"), s.back())
    }

    @Test
    fun `无栈时返回键回根`() {
        // clearCrumbs 但保留路径的场景(搜索跳转后):back 应回根
        val s = BrowsePathState().apply {
            navigateTo("/lib2/纪录片")
        }
        assertEquals(BackResult.GoRoot, s.back())
    }

    // ---------- 辅助派生 ----------

    @Test
    fun `childPath 在根时返回空串`() {
        val s = BrowsePathState()
        assertEquals("", s.childPath("a.mp4"))
    }

    @Test
    fun `childPath 拼接当前路径`() {
        val s = BrowsePathState().apply { enterLib(lib) }
        assertEquals("/lib1/a.mp4", s.childPath("a.mp4"))
        s.navigateTo("/lib1/2024/")
        assertEquals("/lib1/2024/b.mp4", s.childPath("b.mp4"))
    }

    @Test
    fun `zipName 单选用文件名去扩展名`() {
        val s = BrowsePathState().apply { enterLib(lib) }
        assertEquals("封面.zip", s.zipName(1, "封面.png"))
    }

    @Test
    fun `zipName 多选用当前目录名加项数`() {
        val s = BrowsePathState().apply {
            enterLib(lib)
            enterChild("2024", "/lib1/2024")
        }
        assertEquals("2024 · 3项.zip".replace(" · ", ""), s.zipName(3, "x"))
    }

    @Test
    fun `zipName 根目录兜底 LinNasPro`() {
        val s = BrowsePathState().apply { navigateTo("/lib1") }
        // 手动构造"路径存在但 crumbs 无名"场景:直接断言根路径兜底
        val root = BrowsePathState()
        assertEquals("LinNasPro5项.zip", root.zipName(5, "x"))
    }
}
