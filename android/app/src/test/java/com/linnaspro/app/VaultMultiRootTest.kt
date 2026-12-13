package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 多根(多存储库)协议下保险箱路径口径的单测。
 *
 * 关键点:`lib:<id>` 是某个存储库的根锚点,不是可进入的普通文件夹;
 * 任何「返回上一级」都必须能从 `lib:<id>/a/b` 回到 `lib:<id>/a` → `lib:<id>` → 根(空串),
 * 且根层条目要用服务端下发的 `lib:<id>/...` 原样路径,而不是把库名拼成文件夹。
 */
class VaultMultiRootTest {

    @Test
    fun parentPath_plain() {
        assertEquals("a", vaultParentPath("a/b"))
        assertEquals("", vaultParentPath("a"))
        assertEquals("", vaultParentPath(""))
        assertEquals("a/b", vaultParentPath("a/b/c"))
    }

    @Test
    fun parentPath_libraryAnchor() {
        // 逐级回到合并根:lib:3/a/b → lib:3/a → lib:3 → ""
        assertEquals("lib:3/a", vaultParentPath("lib:3/a/b"))
        assertEquals("lib:3", vaultParentPath("lib:3/a"))
        // lib:<id> 是库根锚点,再上一级是合并根,不能停留在 lib:3。
        assertEquals("", vaultParentPath("lib:3"))
        assertEquals("", vaultParentPath("lib:3/"))
    }

    @Test
    fun parentPath_lib1AnchorExplicit() {
        // 与上面的 lib:3 等价,单独锁死用户报告里出现的 lib:lib1 形态。
        assertEquals("", vaultParentPath("lib:lib1"))
        assertEquals("lib:lib1", vaultParentPath("lib:lib1/sub"))
        assertEquals("lib:lib1/sub", vaultParentPath("lib:lib1/sub/x"))
        assertEquals("", vaultParentPath(""))
    }

    @Test
    fun entryRel_rootMainEntryIsBareName() {
        // 汇总根层里主根条目没有 lib,路径就是裸名字(服务端 joinRel("", name) 的结果)。
        assertEquals("movie.mp4", vaultEntryRel("", VaultEntry("movie.mp4", 1L, 0L, false, path = "movie.mp4")))
        assertEquals("movie.mp4", vaultEntryRel("", VaultEntry("movie.mp4", 1L, 0L, false)))
        // 进主根子目录后条目相对路径按 dir 拼接。
        assertEquals("a/g.mp4", vaultEntryRel("a", VaultEntry("g.mp4", 1L, 0L, false)))
    }

    @Test
    fun entryRel_prefersServerPath() {
        val e = VaultEntry("f.mp4", 10L, 0L, false, path = "lib:3/sub/f.mp4", lib = "3", libName = "libA")
        assertEquals("lib:3/sub/f.mp4", vaultEntryRel("", e))
        assertEquals("lib:3/sub/f.mp4", vaultEntryRel("whatever", e))
    }

    @Test
    fun entryRel_rootFallbackUsesLibAnchor() {
        // 根层多根条目若服务端没带 path,用 lib 补前缀,避免与主根同名文件冲突。
        val e = VaultEntry("f.mp4", 10L, 0L, false, path = "", lib = "3", libName = "libA")
        assertEquals("lib:3/f.mp4", vaultEntryRel("", e))
    }

    @Test
    fun entryRel_subDirFallbackJoins() {
        val e = VaultEntry("f.mp4", 10L, 0L, false, path = "", lib = "3", libName = "libA")
        assertEquals("lib:3/a/f.mp4", vaultEntryRel("lib:3/a", e))
        val main = VaultEntry("g.mp4", 10L, 0L, false, path = "")
        assertEquals("a/g.mp4", vaultEntryRel("a", main))
    }

    @Test
    fun dataClassKeepsDefaultFields() {
        // 旧构造(只传基础字段)仍编译且 lib/libName 默认空,兼容老服务端响应。
        val e = VaultEntry("x", 1L, 2L, true)
        assertEquals("", e.lib)
        assertEquals("", e.libName)
        assertEquals("", e.path)
    }
}
