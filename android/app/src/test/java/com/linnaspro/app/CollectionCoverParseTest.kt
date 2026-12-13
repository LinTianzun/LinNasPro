package com.linnaspro.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 合集 cover 字段解析 + 旧服务端兼容(缺字段/空串都默认空)。
 *
 * 封面是存储库内图片的 vpath;旧服务端不返回 cover 时,客户端必须照常解析出合集,
 * 只是没有封面、列表卡片回退首字母/图标占位。
 */
@RunWith(RobolectricTestRunner::class)
class CollectionCoverParseTest {

    private val client = LinNasProClient()

    @Test
    fun parsesCoverWhenPresent() {
        val o = JSONObject(
            """{"id":"c1","name":"旅行","createdAt":1,"updatedAt":2,
               "cover":"/lib1/covers/cover.jpg",
               "entries":[{"vpath":"/lib1/a.mp4","name":"a.mp4","isDir":false,"addedAt":3}]}""",
        )
        val col = client.parseCollection(o)
        assertEquals("/lib1/covers/cover.jpg", col.cover)
        assertEquals(1, col.entries.size)
        assertEquals("/lib1/a.mp4", col.entries[0].vpath)
    }

    @Test
    fun missingCoverDefaultsToEmpty() {
        val o = JSONObject("""{"id":"c2","name":"老合集","createdAt":1,"updatedAt":2,"entries":[]}""")
        val col = client.parseCollection(o)
        assertEquals("", col.cover)
        assertEquals(0, col.entries.size)
    }

    @Test
    fun emptyCoverStaysEmpty() {
        val o = JSONObject("""{"id":"c3","name":"x","createdAt":0,"updatedAt":0,"cover":"","entries":[]}""")
        assertEquals("", client.parseCollection(o).cover)
    }
}
