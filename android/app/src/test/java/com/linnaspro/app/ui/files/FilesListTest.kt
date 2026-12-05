package com.linnaspro.app.ui.files

import com.linnaspro.app.DiskInfo
import com.linnaspro.app.Entry
import com.linnaspro.app.Library
import com.linnaspro.app.ListRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** B③-5b:文件列表 / 网格的纯逻辑(行键、副标题、缩略图判定)。 */
class FilesListTest {

    private val lib = Library(id = "l1", name = "影音", path = "/media", readOnly = true)
    private val video = Entry(name = "a.mp4", isDir = false, size = 1024L, modTime = 0L)
    private val dir = Entry(name = "sub", isDir = true, size = 0L, modTime = 0L)
    private val txt = Entry(name = "note.txt", isDir = false, size = 10L, modTime = 0L)

    @Test
    fun `row key of lib is stable and prefixed`() {
        assertEquals("lib:l1", rowKey(ListRow.Lib(lib), ""))
        assertEquals("lib:l1", rowKey(ListRow.Lib(lib), "/media"))
    }

    @Test
    fun `row key falls back to base path when vpath missing`() {
        assertEquals("/media/a.mp4", rowKey(ListRow.FileRow(video), "/media"))
        assertEquals("a.mp4", rowKey(ListRow.FileRow(video), ""))
        val withVp = video.copy(vpath = "/media/sub/a.mp4")
        assertEquals("/media/sub/a.mp4", rowKey(ListRow.FileRow(withVp), "/media"))
    }

    @Test
    fun `lib meta keeps path and read-only flag`() {
        assertEquals(RowMeta.Lib("/media", true), rowMetaKind(ListRow.Lib(lib), emptyMap(), "/media"))
        assertEquals(RowMeta.Lib("/media", false), rowMetaKind(ListRow.Lib(lib.copy(readOnly = false)), emptyMap(), "/media"))
    }

    @Test
    fun `dir meta is folder kind`() {
        assertEquals(RowMeta.Folder, rowMetaKind(ListRow.FileRow(dir), emptyMap(), "/media"))
    }

    @Test
    fun `plain file meta is size and date`() {
        assertEquals(RowMeta.Plain("1.0 KB"), rowMetaKind(ListRow.FileRow(video), emptyMap(), "/media"))
    }

    @Test
    fun `resume label wins over size and date`() {
        val row = ListRow.FileRow(video, hidden = false)
        assertEquals(RowMeta.Resume(12), rowMetaKind(row, mapOf("/media/a.mp4" to 12), "/media"))
        assertEquals(RowMeta.Folder, rowMetaKind(ListRow.FileRow(dir), mapOf("/media/sub" to 3), "/media"))
    }

    @Test
    fun `thumb only for video or image with vpath`() {
        assertEquals("/media/a.mp4", rowThumb(ListRow.FileRow(video), "/media"))
        assertNull(rowThumb(ListRow.FileRow(txt), "/media"))
        assertNull(rowThumb(ListRow.FileRow(dir), "/media"))
        assertNull(rowThumb(ListRow.Lib(lib), "/media"))
        val img = Entry(name = "b.JPG", isDir = false, size = 1L, modTime = 0L)
        assertEquals("/media/b.JPG", rowThumb(ListRow.FileRow(img), "/media"))
    }

    @Test
    fun `row keys list preserves order`() {
        val rows = listOf(ListRow.Lib(lib), ListRow.FileRow(video), ListRow.FileRow(dir))
        assertEquals(listOf("lib:l1", "/media/a.mp4", "/media/sub"), rowKeys(rows, "/media"))
    }

    @Test
    fun `icons distinguish folder and file types`() {
        assertEquals(com.linnaspro.app.R.drawable.ic_folder, rowIcon(ListRow.FileRow(dir)).first)
        assertEquals(com.linnaspro.app.R.drawable.ic_video, rowIcon(ListRow.FileRow(video)).first)
        // 1.9.71 起文本走「文档」图标,未知扩展名才回落通用文件图标
        assertEquals(com.linnaspro.app.R.drawable.ic_doc, rowIcon(ListRow.FileRow(txt)).first)
        val unknown = com.linnaspro.app.Entry(name = "blob.bin", isDir = false, size = 4L, modTime = 0L)
        assertEquals(com.linnaspro.app.R.drawable.ic_file, rowIcon(ListRow.FileRow(unknown)).first)
        assertEquals(false, rowIcon(ListRow.FileRow(txt)).second)
    }

    @Test
    fun `lib disk lookup returns disk only for known id`() {
        val disk = DiskInfo(id = "l1", name = "H盘", path = "H:/", freeMB = 2_000L, totalMB = 8_000L)
        val map = mapOf("l1" to disk)
        assertSame(disk, libDiskOf("l1", map))
        assertNull(libDiskOf("l2", map))
        assertNull(libDiskOf("l1", emptyMap()))
    }

    @Test
    fun `lib used fraction guards missing or zero total`() {
        assertNull(libUsedFraction(null))
        assertNull(libUsedFraction(DiskInfo(id = "l1", name = "x", path = "x", freeMB = 0L, totalMB = 0L)))
        assertEquals(0.25f, libUsedFraction(DiskInfo(id = "l1", name = "x", path = "x", freeMB = 6_000L, totalMB = 8_000L))!!, 0.0001f)
        // free 大于 total(异常数据)时钳到 0
        assertEquals(0f, libUsedFraction(DiskInfo(id = "l1", name = "x", path = "x", freeMB = 9_000L, totalMB = 8_000L))!!, 0.0001f)
        // 满盘钳到 1
        assertEquals(1f, libUsedFraction(DiskInfo(id = "l1", name = "x", path = "x", freeMB = 0L, totalMB = 8_000L))!!, 0.0001f)
    }
}
