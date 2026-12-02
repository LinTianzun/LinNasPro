package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B③-6:文件行的身份 / 内容语义,以及扩展名分类与格式化。
 *
 * 列表已由 Compose 渲染,这里的纯函数仍被文件页、保险箱、回收站、下载 MIME 判定共用。
 */
class AdapterDiffTest {

    private fun entry(name: String, vpath: String? = null, isDir: Boolean = false) =
        Entry(name = name, isDir = isDir, size = 1024, modTime = 1_700_000_000, vpath = vpath)

    private fun library() = Library(id = "lib1", name = "影音库", path = "D:/media")

    @Test
    fun libraryRowKeyUsesLibraryId() {
        assertEquals("lib:lib1", listRowKey(ListRow.Lib(library())))
        val renamed = ListRow.Lib(library().copy(name = "改了名字"))
        // 名字变了身份不变(库 id 才是身份),只是内容变了
        assertEquals(listRowKey(ListRow.Lib(library())), listRowKey(renamed))
        assertNotEquals(ListRow.Lib(library()), renamed)
    }

    @Test
    fun fileRowKeyPrefersVpath() {
        val row = ListRow.FileRow(entry("a.mp4", vpath = "/lib1/movies/a.mp4"))
        assertEquals("file:/lib1/movies/a.mp4", listRowKey(row))
    }

    @Test
    fun fileRowKeyFallsBackToNameWhenVpathMissing() {
        // 目录列表里 vpath 为空,同一目录内名字唯一,用名字当身份
        assertEquals("file:a.mp4", listRowKey(ListRow.FileRow(entry("a.mp4"))))
    }

    @Test
    fun hiddenBadgeDoesNotChangeIdentity() {
        val shown = ListRow.FileRow(entry("a.mp4", vpath = "/lib1/a.mp4"), hidden = false)
        val hidden = ListRow.FileRow(entry("a.mp4", vpath = "/lib1/a.mp4"), hidden = true)
        // 身份相同:切换隐藏时应当是「同一行内容变化」,而不是删除 + 插入
        assertEquals(listRowKey(shown), listRowKey(hidden))
        assertTrue(listRowSameItem(shown, hidden))
        // 内容不同:必须触发重绑,否则徽标不刷新
        assertFalse(listRowSameContent(shown, hidden))
    }

    @Test
    fun contentComparesEntryFields() {
        val a = ListRow.FileRow(entry("a.mp4", vpath = "/lib1/a.mp4"))
        val same = ListRow.FileRow(entry("a.mp4", vpath = "/lib1/a.mp4"))
        val bigger = ListRow.FileRow(entry("a.mp4", vpath = "/lib1/a.mp4").copy(size = 2048))
        assertTrue(listRowSameContent(a, same))
        assertFalse(listRowSameContent(a, bigger))
    }

    @Test
    fun fileKindsClassifyByExtension() {
        assertTrue(FileKinds.isPlayable("clip.MKV"))
        assertTrue(FileKinds.isPlayable("song.flac"))
        assertFalse(FileKinds.isPlayable("photo.jpg"))
        assertTrue(FileKinds.hasThumb("photo.JPEG"))
        assertTrue(FileKinds.hasThumb("clip.mp4"))
        assertFalse(FileKinds.hasThumb("note.txt"))
        assertFalse(FileKinds.isPlayable("Makefile"))
        assertEquals("", FileKinds.extOf("Makefile"))
        assertEquals("mp4", FileKinds.extOf("a.b.MP4"))
    }

    @Test
    fun fileFormatSizes() {
        assertEquals("0 B", FileFormat.size(0))
        assertEquals("512 B", FileFormat.size(512))
        assertEquals("1.0 KB", FileFormat.size(1024))
        assertEquals("1.5 MB", FileFormat.size(1024L * 1024 * 3 / 2))
        assertEquals("2.0 GB", FileFormat.size(2L * 1024 * 1024 * 1024))
    }

    @Test
    fun fileFormatDateIsNeverEmpty() {
        val now = System.currentTimeMillis() / 1000
        assertTrue(FileFormat.date(now).isNotBlank())
        assertTrue(FileFormat.date(now - 30L * 86400).isNotBlank())
    }
}
