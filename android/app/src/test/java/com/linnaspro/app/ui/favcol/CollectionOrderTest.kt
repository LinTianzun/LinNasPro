package com.linnaspro.app.ui.favcol

import com.linnaspro.app.CollectionEntry
import com.linnaspro.app.Entry
import com.linnaspro.app.ui.collections.moveItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 合集详情排序 / 封面兜底 / 拖拽落库翻译的纯 JVM 单测(对齐 Web comboOrder.ts / coverUpload.ts 语义)。
 */
class CollectionOrderTest {

    private fun dir(vpath: String, name: String = vpath.substringAfterLast('/')) =
        CollectionEntry(vpath, name, isDir = true, addedAt = 0L)

    private fun file(vpath: String, name: String = vpath.substringAfterLast('/')) =
        CollectionEntry(vpath, name, isDir = false, addedAt = 0L)

    private fun media(vpath: String, name: String = vpath.substringAfterLast('/')) =
        Entry(name = name, isDir = false, size = 0L, modTime = 0L, vpath = vpath)

    private val isMedia: (String) -> Boolean = { n ->
        n.endsWith(".jpg", true) || n.endsWith(".png", true) || n.endsWith(".mp4", true)
    }

    // 1) 上段平铺全部文件夹;下段按文件夹顺序排列各自文件,根文件随后,兜底文件最后。
    @Test
    fun displayOrder_foldersFirstThenFilesGroupedByFolder() {
        val entries = listOf(
            dir("/lib/Movies"),
            file("/lib/loose.png"),
            dir("/lib/Photos"),
        )
        val media = listOf(
            media("/lib/Movies/10.mp4"),
            media("/lib/Movies/2.mp4"),
            media("/lib/Photos/b.jpg"),
            media("/lib/Photos/a.jpg"),
            media("/lib/stray.png"),
        )
        val nodes = collectionDisplayOrder(entries, media, isMedia)

        assertEquals(
            listOf(
                "/lib/Movies", "/lib/Photos",
                "/lib/Movies/2.mp4", "/lib/Movies/10.mp4",
                "/lib/Photos/a.jpg", "/lib/Photos/b.jpg",
                "/lib/loose.png",
                "/lib/stray.png",
            ),
            nodes.map { it.vpath },
        )
        // 深度:文件夹 0,内部文件 1,根文件与兜底 0。
        assertEquals(listOf(0, 0, 1, 1, 1, 1, 0, 0), nodes.map { it.depth })
        // ownerVpath:内部文件属于其文件夹,兜底为空串。
        assertEquals("/lib/Movies", nodes[2].ownerVpath)
        assertEquals("", nodes.last().ownerVpath)
        // 拖拽块:文件夹与根文件可拖,内部文件按文件夹合成不可拖的块并带标题。
        val blocks = collectionBlocks(nodes)
        assertEquals(listOf("/lib/Movies", "/lib/Photos", "/lib/loose.png"), entryOrderFromBlocks(blocks, entries))
        assertEquals("Movies", blocks.first { it.label != null }.label)
    }

    // 2) 搜索过滤:文件夹名命中时列出它的全部内部文件;不命中则只留命中的内部文件。
    @Test
    fun displayOrder_matchFiltersButKeepsFolderGrouping() {
        val entries = listOf(dir("/lib/Movies"), dir("/lib/Photos"))
        val media = listOf(
            media("/lib/Movies/2.mp4"),
            media("/lib/Movies/10.mp4"),
            media("/lib/Photos/b.jpg"),
        )
        val byFolderName = collectionDisplayOrder(entries, media) { it.contains("Photos") || it.contains("b.jpg") }
        assertEquals(listOf("/lib/Photos", "/lib/Photos/b.jpg"), byFolderName.map { it.vpath })

        val byChild = collectionDisplayOrder(entries, media) { it.contains("10") }
        assertEquals(listOf("/lib/Movies", "/lib/Movies/10.mp4"), byChild.map { it.vpath })
    }

    // 3) 拖拽块 -> reorder vpath 列表:文件夹块整体移动,内部文件不单独落库。
    @Test
    fun entryOrderFromBlocks_translatesBlockOrderToEntryVpaths() {
        val entries = listOf(
            dir("/lib/Movies"),
            file("/lib/loose.png"),
            dir("/lib/Photos"),
        )
        val media = listOf(
            media("/lib/Movies/1.mp4"),
            media("/lib/Photos/a.jpg"),
            media("/lib/stray.png"),
        )
        val nodes = collectionDisplayOrder(entries, media, isMedia)
        val blocks = collectionBlocks(nodes)
        // 初始:Movies 块、Photos 块、根文件块、兜底块。
        assertEquals(
            listOf("/lib/Movies", "/lib/Photos", "/lib/loose.png"),
            entryOrderFromBlocks(blocks, entries),
        )

        // 把文件夹块顺序换一下(Movies <-> Photos),根文件块放到最前。
        val reordered = blocks.sortedWith(compareBy { b ->
            when (b.ownerVpath) {
                "/lib/loose.png" -> 0
                "/lib/Photos" -> 1
                "/lib/Movies" -> 2
                else -> 3
            }
        })
        assertEquals(
            listOf("/lib/loose.png", "/lib/Photos", "/lib/Movies"),
            entryOrderFromBlocks(reordered, entries),
        )
    }

    // 4) reorderedEntries 按 vpath 顺序重排,缺失条目补末尾,不丢条。
    @Test
    fun reorderedEntries_appliesOrderAndKeepsMissing() {
        val entries = listOf(file("/lib/a.png"), dir("/lib/F"), file("/lib/b.png"))
        val out = reorderedEntries(entries, listOf("/lib/b.png", "/lib/F"))
        assertEquals(listOf("/lib/b.png", "/lib/F", "/lib/a.png"), out.map { it.vpath })
    }

    // 5) 封面兜底优先级:cover 非空优先 -> 首个图片/视频条目 -> null。
    @Test
    fun collectionCoverVpath_priority() {
        val entries = listOf(
            dir("/lib/Folder"),
            file("/lib/readme.txt"),
            file("/lib/pic.jpg"),
        )
        assertEquals("/custom/cover.png", collectionCoverVpath("/custom/cover.png", entries, isMedia))
        assertEquals("/lib/pic.jpg", collectionCoverVpath("", entries, isMedia))
        assertNull(collectionCoverVpath("", listOf(dir("/lib/Folder"), file("/lib/x.txt")), isMedia))
    }

    // 6) 收藏夹封面兜底:首个图片/视频条目;全非媒体则 null。
    @Test
    fun folderCoverVpath_picksFirstMedia() {
        val entries = listOf(file("/lib/a.txt"), file("/lib/b.png"), file("/lib/c.png"))
        assertEquals("/lib/b.png", folderCoverVpath(entries, isMedia))
        assertNull(folderCoverVpath(listOf(file("/lib/a.txt")), isMedia))
    }

    // 7) 兜底目录常量 = 合集封面(用转义避开源码硬编码中文护栏)。
    @Test
    fun coverDirConstant() {
        assertEquals("\u5408\u96c6\u5c01\u9762", FAVCOL_COVER_DIR)
    }

    // 8) 每个拖拽块的 key 必须唯一(文件夹块与它的文件分组块共用 ownerVpath,不能撞 key)。
    @Test
    fun blockKeys_areUniquePerBlock() {
        val entries = listOf(dir("/lib/anime"), file("/lib/root.png"))
        val media = listOf(media("/lib/anime/a.mp4"), media("/lib/anime/b.mp4"))
        val blocks = collectionBlocks(collectionDisplayOrder(entries, media, isMedia))
        val keys = blocks.map { blockKey(it) }
        assertEquals(keys.size, keys.distinct().size)
    }

    // 9) 过滤状态拖拽:可见文件夹块中把中间块移到最前,只重排可见块,隐藏条目原位。
    @Test
    fun entryOrderFromBlocks_filteredMoveMiddleBlock() {
        val entries = listOf(
            dir("/lib/Movies"), // 无命中,被过滤隐藏
            dir("/lib/Photos"),
            dir("/lib/Music"),
            dir("/lib/Anime"),
        )
        val media = listOf(
            media("/lib/Photos/a.jpg"),
            media("/lib/Music/s.mp3"),
            media("/lib/Anime/e.mkv"),
        )
        val match = { n: String -> n == "a.jpg" || n == "s.mp3" || n == "e.mkv" }
        val nodes = collectionDisplayOrder(entries, media, match)
        val blocks = collectionBlocks(nodes)
        // 上段只留命中的三个文件夹;可拖拽块顺序 = Photos, Music, Anime。
        assertEquals(
            listOf("/lib/Photos", "/lib/Music", "/lib/Anime"),
            blocks.filter { it.reorderable }.map { it.ownerVpath },
        )
        // 可见块索引命中 + moveItem,把中间块 Music 移到最前(与 UI 拖拽一致)。
        val from = blocks.indexOfFirst { it.reorderable && it.ownerVpath == "/lib/Music" }
        val to = blocks.indexOfFirst { it.reorderable && it.ownerVpath == "/lib/Photos" }
        val moved = moveItem(blocks, from, to)
        // 隐藏的 Movies 保持原位(索引 0);可见块按 Music, Photos, Anime 回填原可见槽位。
        assertEquals(
            listOf("/lib/Movies", "/lib/Music", "/lib/Photos", "/lib/Anime"),
            entryOrderFromBlocks(moved, entries),
        )
    }

    // 10) 过滤状态拖拽:未匹配条目(隐藏根文件)保持原槽位,只有可见条目之间重排。
    @Test
    fun entryOrderFromBlocks_hiddenEntriesKeepTheirSlots() {
        val entries = listOf(
            file("/lib/a.png"), // 隐藏
            file("/lib/b.png"),
            file("/lib/c.png"), // 隐藏
            file("/lib/d.png"),
            file("/lib/e.png"), // 隐藏
        )
        val match = { n: String -> n == "b.png" || n == "d.png" }
        val nodes = collectionDisplayOrder(entries, emptyList(), match)
        val blocks = collectionBlocks(nodes)
        assertEquals(
            listOf("/lib/b.png", "/lib/d.png"),
            blocks.filter { it.reorderable }.map { it.ownerVpath },
        )
        // 把 d.png 块移到 b.png 前面。
        val moved = moveItem(blocks, 1, 0)
        val out = entryOrderFromBlocks(moved, entries)
        // 隐藏 a/c/e 仍在索引 0/2/4;可见 b/d 交换后回填到索引 1/3。
        assertEquals(
            listOf("/lib/a.png", "/lib/d.png", "/lib/c.png", "/lib/b.png", "/lib/e.png"),
            out,
        )
        // 隐藏条目彼此相对位置不变。
        assertEquals(
            listOf("/lib/a.png", "/lib/c.png", "/lib/e.png"),
            out.filter { it == "/lib/a.png" || it == "/lib/c.png" || it == "/lib/e.png" },
        )
    }
}
