package com.linnaspro.app

import com.linnaspro.app.domain.MediaFolderState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 媒体库文件夹模式纯状态单测(目录推导/导航栈,转移规则与旧 renderMediaFolder 一致)。 */
class MediaFolderStateTest {

    private fun file(name: String, vpath: String) = Entry(name, false, 1L, 2L, vpath)

    private val sample = listOf(
        file("a.mp4", "/lib1/a.mp4"),
        file("b.mp4", "/lib1/电影/b.mp4"),
        file("c.mp4", "/lib1/电影/续集/c.mp4"),
        file("d.mp4", "/lib2/d.mp4"),
    )

    @Test
    fun `根目录列出一级目录且无直属文件`() {
        val s = MediaFolderState().apply { setEntries(sample) }
        val page = s.listCurrent()
        // 根目录只推导第一级(/lib1、/lib2),更深一层要到对应目录里才出现(与旧实现一致)
        assertEquals(setOf("/lib1", "/lib2"), page.dirs.map { it.vpath }.toSet())
        assertTrue(page.files.isEmpty())
        assertFalse(page.isEmpty)
    }

    @Test
    fun `目录条目是虚拟目录且指向推导路径`() {
        val s = MediaFolderState().apply {
            setEntries(sample)
            enter("/lib1")
        }
        val d = s.listCurrent().dirs.first { it.vpath == "/lib1/电影" }
        assertTrue(d.isDir)
        assertEquals("电影", d.name)
        assertEquals(0L, d.size)
    }

    @Test
    fun `进入目录后只显示该前缀下的内容`() {
        val s = MediaFolderState().apply { setEntries(sample) }
        s.enter("/lib1/电影")
        assertEquals("/lib1/电影", s.path)
        val page = s.listCurrent()
        assertEquals(setOf("/lib1/电影/续集"), page.dirs.map { it.vpath }.toSet())
        assertEquals(listOf("b.mp4"), page.files.map { it.name })
    }

    @Test
    fun `vpath 为 null 的条目被忽略且不崩溃`() {
        val s = MediaFolderState().apply {
            setEntries(listOf(file("x.mp4", "/x.mp4"), Entry("无路径", true, 0L, 0L, null)))
        }
        val page = s.listCurrent()
        assertEquals(listOf("x.mp4"), page.files.map { it.name })
        assertTrue(page.dirs.isEmpty())
    }

    @Test
    fun `back 逐级返回直至根`() {
        val s = MediaFolderState().apply {
            setEntries(sample)
            enter("/lib1")
            enter("/lib1/电影")
            enter("/lib1/电影/续集")
        }
        assertEquals("/lib1/电影/续集", s.path)
        assertTrue(s.back())
        assertEquals("/lib1/电影", s.path)
        assertTrue(s.back())
        assertEquals("/lib1", s.path)
        assertTrue(s.back())
        assertEquals("", s.path)
        assertFalse(s.back()) // 根:栈空,不再跳转
        assertEquals("", s.path)
    }

    @Test
    fun `根目录 back 返回 false 且不改变路径`() {
        val s = MediaFolderState()
        assertFalse(s.back())
        assertEquals("", s.path)
    }

    @Test
    fun `resetPath 清空栈并回根`() {
        val s = MediaFolderState().apply {
            setEntries(sample)
            enter("/lib1/电影")
        }
        s.resetPath()
        assertEquals("", s.path)
        assertFalse(s.back())
    }

    @Test
    fun `currentFiles 与 listCurrent 的 files 一致`() {
        val s = MediaFolderState().apply { setEntries(sample) }
        s.enter("/lib1/电影")
        assertEquals(s.listCurrent().files.map { it.vpath }, s.currentFiles().map { it.vpath })
    }

    @Test
    fun `重复进入同一目录不产生变化`() {
        val s = MediaFolderState()
        assertFalse(s.enter(""))
        s.enter("/lib1")
        assertTrue(s.enter("/lib1/电影"))
        assertFalse(s.enter("/lib1/电影"))
    }

    @Test
    fun `切换类型装入新数据后旧路径推导为空态`() {
        val s = MediaFolderState().apply { setEntries(sample) }
        s.enter("/lib1/电影")
        s.setEntries(listOf(file("img.jpg", "/lib1/图片/img.jpg")))
        assertTrue(s.listCurrent().isEmpty)
    }

    @Test
    fun `空数据根目录为空态`() {
        val s = MediaFolderState()
        assertTrue(s.listCurrent().isEmpty)
    }
}
