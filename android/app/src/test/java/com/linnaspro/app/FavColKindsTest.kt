package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 我的收藏 / 我的合集 类型筛选(对齐 Web aggRows.ts 的 AggFilterKind 口径)。 */
class FavColKindsTest {

    private fun col(id: String, vararg entries: CollectionEntry) = Collection(
        id = id, name = id, createdAt = 0, updatedAt = 0, entries = entries.toList(),
    )

    private fun dir(path: String) = CollectionEntry(vpath = path, name = path.substringAfterLast('/'), isDir = true, addedAt = 0)
    private fun file(path: String) = CollectionEntry(vpath = path, name = path.substringAfterLast('/'), isDir = false, addedAt = 0)

    @Test fun kindOfUsesFileKindsAuthority() {
        assertEquals("folder", FavColKinds.kindOf("目录", isDir = true))
        assertEquals("video", FavColKinds.kindOf("a.MP4", isDir = false))
        assertEquals("image", FavColKinds.kindOf("b.avif", isDir = false))
        assertEquals("audio", FavColKinds.kindOf("c.opus", isDir = false))
        assertEquals("doc", FavColKinds.kindOf("d.pdf", isDir = false))
        assertEquals("archive", FavColKinds.kindOf("e.7z", isDir = false))
        assertEquals("other", FavColKinds.kindOf("f.bin", isDir = false))
    }

    @Test fun favoriteMatchesOwnType() {
        assertTrue(FavColKinds.matchFavorite("/lib/a.mp4", "a.mp4", isDir = false, kind = "video"))
        assertFalse(FavColKinds.matchFavorite("/lib/a.mp4", "a.mp4", isDir = false, kind = "image"))
        assertTrue(FavColKinds.matchFavorite("/lib/目录", "目录", isDir = true, kind = "folder"))
        assertFalse(FavColKinds.matchFavorite("/lib/目录", "目录", isDir = true, kind = "video"))
        // 空 kind = 全部
        assertTrue(FavColKinds.matchFavorite("/lib/a.mp4", "a.mp4", isDir = false, kind = ""))
    }

    @Test fun favoriteFolderOnlyUnderAllOrFolder() {
        assertTrue(FavColKinds.matchFavoriteFolder(""))
        assertTrue(FavColKinds.matchFavoriteFolder("folder"))
        assertFalse(FavColKinds.matchFavoriteFolder("image"))
        assertFalse(FavColKinds.matchFavoriteFolder("video"))
    }

    @Test fun collectionMatchesByContainedEntryType() {
        val c1 = col("混合", dir("/lib/书"), file("/lib/片.mp4"), file("/lib/图.png"))
        val c2 = col("只有图片", file("/lib/x.jpg"))
        val c3 = col("空合集")

        assertTrue(FavColKinds.matchCollection(c1.entries, "folder"))
        assertTrue(FavColKinds.matchCollection(c1.entries, "video"))
        assertTrue(FavColKinds.matchCollection(c1.entries, "image"))
        assertFalse(FavColKinds.matchCollection(c1.entries, "audio"))
        // 目录条目不能当成视频命中
        assertFalse(FavColKinds.matchCollection(listOf(dir("/lib/片.mp4")), "video"))
        assertFalse(FavColKinds.matchCollection(c3.entries, "image"))
        assertTrue(FavColKinds.matchCollection(c3.entries, ""))

        assertEquals(listOf("混合", "只有图片"), FavColKinds.filterCollections(listOf(c1, c2, c3), "image").map { it.name })
        assertEquals(listOf("混合"), FavColKinds.filterCollections(listOf(c1, c2, c3), "video").map { it.name })
        assertEquals(listOf("混合"), FavColKinds.filterCollections(listOf(c1, c2, c3), "folder").map { it.name })
        assertEquals(3, FavColKinds.filterCollections(listOf(c1, c2, c3), "").size)
    }
}