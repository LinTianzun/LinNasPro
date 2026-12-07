package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * T-24:PlayerController 播放列表解析单测。
 *
 * `parsePlaylist` 解析 EXTRA_PLAYLIST JSON(选集/连播入口)。历史上坏 JSON 会走进
 * Exception 兜底返回空列表——但「vpath 为空被跳过」「name 缺省回退 vpath」这些
 * 细节此前没有断言。解析已提为 companion internal,单测直接覆盖。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlayerPlaylistTest {

    @Test
    fun `null 或空串返回空列表`() {
        assertTrue(PlayerController.parsePlaylist(null).isEmpty())
        assertTrue(PlayerController.parsePlaylist("").isEmpty())
        assertTrue(PlayerController.parsePlaylist("   ").isEmpty())
        assertTrue(PlayerController.parsePlaylist("[]").isEmpty())
    }

    @Test
    fun `合法条目解析为 vpath 与 name`() {
        val json = """[{"name": "第一集", "vpath": "/lib1/a.mp4"}, {"name": "第二集", "vpath": "/lib1/b.mp4"}]"""
        val list = PlayerController.parsePlaylist(json)
        assertEquals(2, list.size)
        assertEquals("/lib1/a.mp4", list[0].first)
        assertEquals("第一集", list[0].second)
        assertEquals("/lib1/b.mp4", list[1].first)
    }

    @Test
    fun `name 缺省时回退 vpath`() {
        val list = PlayerController.parsePlaylist("""[{"vpath": "/lib1/x.mp4"}]""")
        assertEquals(1, list.size)
        assertEquals("/lib1/x.mp4", list[0].first)
        assertEquals("/lib1/x.mp4", list[0].second)
    }

    @Test
    fun `vpath 为空白的条目被跳过`() {
        val list = PlayerController.parsePlaylist(
            """[{"name": "坏条目", "vpath": "  "}, {"name": "好条目", "vpath": "/lib1/y.mp4"}]"""
        )
        assertEquals(1, list.size)
        assertEquals("/lib1/y.mp4", list[0].first)
    }

    @Test
    fun `非对象元素退化为空列表`() {
        assertTrue(PlayerController.parsePlaylist("[1, 2, 3]").isEmpty())
    }

    @Test
    fun `坏 JSON 退化为空列表而不是抛异常`() {
        assertTrue(PlayerController.parsePlaylist("{bad json").isEmpty())
    }

    @Test
    fun `vpath 为 null 的条目被跳过`() {
        assertTrue(PlayerController.parsePlaylist("[{\"vpath\": null}]").isEmpty())
    }
}
