package com.linnaspro.app.ui.share

import com.linnaspro.app.Entry
import com.linnaspro.app.Library
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ShareTargetLogic 纯规则测试:虚拟路径拼装、可写判断、显示名、回落顺序。
 *
 * 覆盖分享接收页「自选保存位置」里所有不依赖网络 / Compose 的判断,
 * 选择器 UI 与 Activity 只负责把结果套到界面上。
 */
class ShareTargetLogicTest {

    private fun lib(id: String, readOnly: Boolean = false, enabled: Boolean = true) =
        Library(id = id, name = id, path = "D:/nas/$id", readOnly = readOnly, enabled = enabled)

    private fun folder(name: String) = Entry(name = name, isDir = true, size = 0, modTime = 0)

    private fun file(name: String) = Entry(name = name, isDir = false, size = 12, modTime = 0)

    @Test
    fun normalizeVpath_keepsSingleLeadingSlash() {
        assertEquals("/lib1/Movies", ShareTargetLogic.normalizeVpath("  /lib1//Movies/ "))
        assertEquals("/lib1", ShareTargetLogic.normalizeVpath("lib1"))
        assertEquals("", ShareTargetLogic.normalizeVpath(""))
        assertEquals("", ShareTargetLogic.normalizeVpath("/"))
        assertEquals("", ShareTargetLogic.normalizeVpath("   "))
    }

    @Test
    fun joinVpath_buildsChildPaths() {
        assertEquals("/lib1/Movies", ShareTargetLogic.joinVpath("/lib1", "Movies"))
        assertEquals("/lib1/Movies/2026", ShareTargetLogic.joinVpath("/lib1/Movies", "2026"))
        assertEquals("/lib1", ShareTargetLogic.joinVpath("", "lib1"))
        assertEquals("/lib1/Movies", ShareTargetLogic.joinVpath("/lib1/", "Movies"))
    }

    @Test
    fun parentVpath_stopsAtLibraryRoot() {
        assertEquals("/lib1/Movies", ShareTargetLogic.parentVpath("/lib1/Movies/2026"))
        assertEquals("", ShareTargetLogic.parentVpath("/lib1"))
        assertEquals("", ShareTargetLogic.parentVpath("lib1"))
        assertEquals("", ShareTargetLogic.parentVpath(""))
    }

    @Test
    fun dirDisplay_usesLibraryNameAndSubPath() {
        val libs = listOf(lib("lib1"), lib("lib2"))
        assertEquals("lib1", ShareTargetLogic.dirDisplay("/lib1", libs))
        assertEquals("lib1/Movies/2026", ShareTargetLogic.dirDisplay("/lib1/Movies/2026/", libs))
        // 库不在列表里(已被删除 / 降权)时退回原始路径段,不要显示成空。
        assertEquals("gone/photos", ShareTargetLogic.dirDisplay("/gone/photos", libs))
        assertEquals("", ShareTargetLogic.dirDisplay("", libs))
    }

    @Test
    fun writableLibs_skipsReadOnlyAndDisabled() {
        val libs = listOf(
            lib("lib1"),
            lib("lib2", readOnly = true),
            lib("lib3", enabled = false),
            lib("lib4"),
        )
        assertEquals(listOf("lib1", "lib4"), ShareTargetLogic.writableLibs(libs).map { it.id })
    }

    @Test
    fun isWritableTarget_requiresWritableLibraryAncestor() {
        val libs = listOf(lib("lib1"), lib("lib2", readOnly = true))
        assertTrue(ShareTargetLogic.isWritableTarget("/lib1", libs))
        assertTrue(ShareTargetLogic.isWritableTarget("/lib1/Movies/2026", libs))
        assertFalse(ShareTargetLogic.isWritableTarget("/lib2", libs))
        assertFalse(ShareTargetLogic.isWritableTarget("/gone", libs))
        assertFalse(ShareTargetLogic.isWritableTarget("", libs))
    }

    @Test
    fun sortedFolders_keepsOnlyDirectoriesIgnoringCase() {
        val entries = listOf(folder("b"), folder("A"), file("c.txt"), folder("a2"))
        assertEquals(
            listOf("A", "a2", "b"),
            ShareTargetLogic.sortedFolders(entries).map { it.name },
        )
    }

    @Test
    fun isSelectableFolder_onlyDirectories() {
        assertTrue(ShareTargetLogic.isSelectableFolder(folder("Movies")))
        assertFalse(ShareTargetLogic.isSelectableFolder(file("cover.jpg")))
    }

    @Test
    fun fallbackDir_prefersRecentDirInsideWritableLibrary() {
        val libs = listOf(lib("lib1"), lib("lib2", readOnly = true))
        val recents = listOf("/lib2/locked", "/lib1/Movies/2026", "/lib1/Photos")

        assertEquals("/lib1/Movies/2026", ShareTargetLogic.fallbackDir(recents, libs))
    }

    @Test
    fun fallbackDir_withoutRecents_usesFirstWritableLibraryRoot() {
        val libs = listOf(lib("lib0", readOnly = true), lib("lib1"), lib("lib2"))

        assertEquals("/lib1", ShareTargetLogic.fallbackDir(emptyList(), libs))
        assertEquals("", ShareTargetLogic.fallbackDir(emptyList(), emptyList()))
        assertEquals("", ShareTargetLogic.fallbackDir(emptyList(), listOf(lib("lib0", enabled = false))))
    }

    @Test
    fun chooseInitialDir_keepsRememberedWhenUsable() {
        assertEquals(
            "/lib1/Movies",
            ShareTargetLogic.chooseInitialDir("  /lib1//Movies ", rememberedUsable = true, fallback = "/lib1"),
        )
        assertEquals(
            "/lib1",
            ShareTargetLogic.chooseInitialDir("/lib2/gone", rememberedUsable = false, fallback = "/lib1"),
        )
        assertEquals("", ShareTargetLogic.chooseInitialDir("", rememberedUsable = false, fallback = ""))
    }

    @Test
    fun canUseDir_rejectsBlankSelection() {
        assertFalse(ShareTargetLogic.canUseDir(""))
        assertFalse(ShareTargetLogic.canUseDir("   "))
        assertFalse(ShareTargetLogic.canUseDir("/"))
        assertTrue(ShareTargetLogic.canUseDir("/lib1"))
        assertTrue(ShareTargetLogic.canUseDir("/lib1/Movies"))
    }

    @Test
    fun libraryPath_normalizesLibraryRoot() {
        assertEquals("/lib1", ShareTargetLogic.libraryPath(lib("lib1")))
        assertEquals("/lib1", ShareTargetLogic.libraryPath(Library(id = "/lib1/", name = "lib1", path = "D:/nas")))
    }
}
