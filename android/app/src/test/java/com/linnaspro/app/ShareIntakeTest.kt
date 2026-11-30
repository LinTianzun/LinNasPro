package com.linnaspro.app

import com.linnaspro.app.share.ShareIntake
import org.junit.Assert.assertEquals
import org.junit.Test

class ShareIntakeTest {

    @Test
    fun `mergeUris 保序去重并过滤空白`() {
        val out = ShareIntake.mergeUris(
            listOf("content://media/1", " ", null, "content://media/2"),
            listOf("content://media/2", "content://media/3"),
        )
        assertEquals(
            listOf("content://media/1", "content://media/2", "content://media/3"),
            out,
        )
    }

    @Test
    fun `fallbackName 优先显示名`() {
        assertEquals("假期照片.jpg", ShareIntake.fallbackName(" 假期照片.jpg ", "content://x/1"))
    }

    @Test
    fun `fallbackName 使用 URI 末段并解码`() {
        val uri = "content://media/external/images/1/%E6%88%91%E7%9A%84%20%E6%96%87%E4%BB%B6.jpg"
        assertEquals("我的 文件.jpg", ShareIntake.fallbackName(null, uri))
    }

    @Test
    fun `fallbackName 清理非法字符并在空时兜底`() {
        assertEquals("a_b_c.txt", ShareIntake.fallbackName("a/b:c.txt", "content://x/1"))
        assertEquals("分享文件", ShareIntake.fallbackName(null, "content://x/"))
    }

    @Test
    fun `totalKnownSize 忽略未知大小`() {
        assertEquals(300L, ShareIntake.totalKnownSize(listOf(100, -1, 200)))
        assertEquals(0L, ShareIntake.totalKnownSize(listOf(-1, -1)))
    }

    @Test
    fun `summary 展示数量与大小`() {
        assertEquals("2 个文件 · 300 B", ShareIntake.summary(2, listOf(100, 200)))
        assertEquals("2 个文件 · 100 B（部分大小未知）", ShareIntake.summary(2, listOf(100, -1)))
        assertEquals("1 个文件 · 大小未知", ShareIntake.summary(1, listOf(-1)))
    }

    @Test
    fun `defaultUploadDir 优先可写库内的最近目录`() {
        assertEquals(
            "/lib2/photos",
            ShareIntake.defaultUploadDir(listOf("/lib1/x", "/lib2/photos"), listOf("lib2")),
        )
    }

    @Test
    fun `defaultUploadDir 跳过只读库并回退到首个可写库根`() {
        assertEquals(
            "/lib2",
            ShareIntake.defaultUploadDir(listOf("/lib1/x"), listOf("lib2", "lib3")),
        )
        assertEquals("", ShareIntake.defaultUploadDir(listOf("/lib1/x"), emptyList()))
    }

    @Test
    fun `snippet 单行截断`() {
        assertEquals("a b", ShareIntake.snippet("a\nb"))
        assertEquals("abc…", ShareIntake.snippet("abcdef", 4))
    }
}
