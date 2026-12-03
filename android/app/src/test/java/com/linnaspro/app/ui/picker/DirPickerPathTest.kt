package com.linnaspro.app.ui.picker

import com.linnaspro.app.Library
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 通用目录选择器(DirPicker)的纯逻辑单测:虚拟路径拼装 / 上级回溯 / 物理路径展示换算。
 *
 * C6 起这些函数从 ui/backup 抽到 ui/picker,备份页的目标目录与文件页的「移动 / 复制 / 解压到」
 * 共用同一套实现;服务端 `/api/backup/prefs` 与 `/api/move|copy` 接受虚拟路径,
 * 物理路径只用于 UI 提示,不能影响保存(提交)的值。
 */
class DirPickerPathTest {

    private val posixLib = Library(id = "lib1", name = "媒体库", path = "/srv/media")
    private val winLib = Library(id = "lib2", name = "硬盘", path = "D:\\Media")

    @Test
    fun libraryVirtualPathPrefersId() {
        assertEquals("/lib1", libraryVirtualPath(posixLib))
    }

    @Test
    fun childVirtualPathAvoidsDoubleSlash() {
        assertEquals("/lib1/photos", childVirtualPath("/lib1", "photos"))
        assertEquals("/lib1/photos/2024", childVirtualPath("/lib1/photos", "2024"))
    }

    @Test
    fun parentWalksBackToLibraryList() {
        assertEquals("/lib1/a", parentVirtualPath("/lib1/a/b"))
        // 库根再往上是空串,选择器据此回到存储库列表。
        assertEquals("", parentVirtualPath("/lib1"))
    }

    /** 下钻再返回必须回到原位置——批量移动/复制的目标目录靠这条往返。 */
    @Test
    fun childAndParentRoundTrip() {
        assertEquals("/lib1", parentVirtualPath(childVirtualPath("/lib1", "a")))
        assertEquals("/lib1/a", parentVirtualPath(childVirtualPath("/lib1/a", "b")))
    }

    @Test
    fun physicalPathForPosixLibraryKeepsForwardSlash() {
        assertEquals("/srv/media", physicalDirForVirtual(listOf(posixLib), "/lib1"))
        assertEquals("/srv/media/photos/2024", physicalDirForVirtual(listOf(posixLib), "/lib1/photos/2024"))
    }

    @Test
    fun physicalPathForWindowsLibraryUsesBackslash() {
        assertEquals("D:\\Media", physicalDirForVirtual(listOf(winLib), "/lib2"))
        assertEquals("D:\\Media\\手机备份", physicalDirForVirtual(listOf(winLib), "/lib2/手机备份"))
    }

    @Test
    fun physicalPathIsEmptyWhenLibraryIsUnknown() {
        assertEquals("", physicalDirForVirtual(listOf(posixLib), "/lib9/photos"))
        assertEquals("", physicalDirForVirtual(listOf(posixLib), ""))
        assertEquals("", physicalDirForVirtual(emptyList(), "/lib1/photos"))
    }
}
