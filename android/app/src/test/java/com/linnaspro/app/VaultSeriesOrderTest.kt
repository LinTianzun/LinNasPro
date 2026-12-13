package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 保险箱「我的系列」拖拽排序 / 顺序展开的纯函数单测。
 * 覆盖:文件夹展开顺序(先 A 的文件、再 B 的文件)、拖拽移动、order 列表翻译、失败回滚。
 */
class VaultSeriesOrderTest {

    @Test
    fun planSeriesEntries_expandsFoldersInEntryOrder() {
        // 系列条目:文件夹 A、文件夹 B;A 有两个文件,B 有一个。
        val entries = listOf("A" to true, "B" to true)
        val plans = planSeriesEntries(entries) { rel ->
            when (rel) {
                "A" -> listOf("A/1.mp4", "A/2.mp4")
                "B" -> listOf("B/1.mp4")
                else -> emptyList()
            }
        }
        // 展开顺序:先 A 的文件,再 B 的文件,依次。
        val flat = plans.flatMap { p -> listOf(p.rel) + p.childRels }
        assertEquals(listOf("A", "A/1.mp4", "A/2.mp4", "B", "B/1.mp4"), flat)
        assertEquals(listOf("A/1.mp4", "A/2.mp4"), plans[0].childRels)
        assertEquals(listOf("B/1.mp4"), plans[1].childRels)
    }

    @Test
    fun planSeriesEntries_filesHaveNoChildrenAndKeepOrder() {
        val entries = listOf("a.mp4" to false, "b.mp4" to false, "c.mp4" to false)
        val plans = planSeriesEntries(entries)
        assertEquals(listOf("a.mp4", "b.mp4", "c.mp4"), plans.map { it.rel })
        assertEquals(listOf(false, false, false), plans.map { it.isDir })
        assertEquals(listOf(emptyList<String>(), emptyList(), emptyList()), plans.map { it.childRels })
    }

    @Test
    fun moveEntry_movesAndBoundsCheck() {
        assertEquals(listOf("C", "A", "B"), moveEntry(listOf("A", "B", "C"), 2, 0))
        assertEquals(listOf("A", "C", "B"), moveEntry(listOf("A", "B", "C"), 1, 2))
        // 越界 / 原地不动:原样返回。
        assertEquals(listOf("A", "B", "C"), moveEntry(listOf("A", "B", "C"), 5, 0))
        assertEquals(listOf("A", "B", "C"), moveEntry(listOf("A", "B", "C"), 1, 1))
    }

    @Test
    fun seriesReorderPaths_keepsFolderSlashAndPrependsRoot() {
        val paths = seriesReorderPaths(
            listOf(
                "C" to true,        // 文件夹:结尾保留 '/'
                "A" to false,       // 文件:不结尾 '/'
                "/B/" to true,      // 已带斜杠也要归一
                "sub/d.mp4" to false,
            ),
        )
        assertEquals(listOf("/C/", "/A", "/B/", "/sub/d.mp4"), paths)
    }

    @Test
    fun reorderOutcomeOrRollback_successKeepsOptimistic_failureRestoresPrevious() {
        val previous = listOf("A", "B", "C")
        val optimistic = listOf("C", "A", "B")
        assertEquals(optimistic, reorderOutcomeOrRollback(previous, optimistic, success = true))
        assertEquals(previous, reorderOutcomeOrRollback(previous, optimistic, success = false))
    }
}
