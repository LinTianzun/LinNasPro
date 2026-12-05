package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 文件类型 → 图标 / 强调色的唯一口径。
 *
 * 回归背景(1.9.71):图标曾散落在文件页、媒体页、首页最近文件各处 `when`,
 * mkv 在首页被显示成图片图标、压缩包一律显示空白文件图标。
 */
class FileKindsVisualTest {

    @Test
    fun `媒体类型走专属图标`() {
        assertEquals(FileVisual.Video, FileKinds.visualOf("movie-4k.mkv", false))
        assertEquals(FileVisual.Image, FileKinds.visualOf("IMG_0012.HEIC", false))
        assertEquals(FileVisual.Audio, FileKinds.visualOf("song.flac", false))
        assertEquals(R.drawable.ic_video, FileKinds.iconOf("movie-4k.mkv", false))
        assertEquals(R.drawable.ic_music, FileKinds.iconOf("song.flac", false))
    }

    @Test
    fun `文档压缩包安装包各有图标`() {
        assertEquals(R.drawable.ic_doc, FileKinds.iconOf("合同.pdf", false))
        assertEquals(R.drawable.ic_doc, FileKinds.iconOf("sheet.xlsx", false))
        assertEquals(R.drawable.ic_archive, FileKinds.iconOf("backup.zip", false))
        assertEquals(R.drawable.ic_archive, FileKinds.iconOf("app.apk", false))
    }

    @Test
    fun `未知扩展名与无扩展名回落通用文件图标`() {
        assertEquals(FileVisual.Other, FileKinds.visualOf("data.bin", false))
        assertEquals(R.drawable.ic_file, FileKinds.iconOf("README", false))
        assertFalse(FileKinds.emphasized("data.bin", false))
    }

    @Test
    fun `目录优先于扩展名判定`() {
        assertEquals(FileVisual.Folder, FileKinds.visualOf("movies.mp4", true))
        assertEquals(R.drawable.ic_folder, FileKinds.iconOf("movies.mp4", true))
    }

    @Test
    fun `媒体类型用主色强调,文档不强调`() {
        assertTrue(FileKinds.emphasized("a.mp4", false))
        assertTrue(FileKinds.emphasized("a.jpg", false))
        assertFalse(FileKinds.emphasized("a.pdf", false))
    }

    @Test
    fun `类型标签资源与分类一致`() {
        assertEquals(R.string.kind_video, FileKinds.labelRes("a.mp4", false))
        assertEquals(R.string.kind_archive, FileKinds.labelRes("a.7z", false))
        assertEquals(R.string.kind_folder, FileKinds.labelRes("any", true))
    }
}
