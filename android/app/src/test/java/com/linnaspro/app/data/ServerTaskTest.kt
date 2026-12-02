package com.linnaspro.app.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 服务端任务中心解析与展示映射(JSONObject 需 Robolectric 提供真实实现)。 */
@RunWith(RobolectricTestRunner::class)
class ServerTaskTest {

    private fun json(tasks: String) = JSONObject("""{"tasks":$tasks}""")

    @Test
    fun `解析多个任务并跳过坏条目`() {
        val list = serverTasksFrom(
            json(
                """[
                  {"id":"a","kind":"upload","state":"running","title":"视频.mp4","totalBytes":200,"doneBytes":50,"speedBps":1024},
                  {"id":"","kind":"upload","state":"running","title":"坏条目"},
                  {"id":"b","kind":"transcode","state":"done","title":"转码","totalBytes":0,"doneBytes":0}
                ]""",
            ),
        )
        assertEquals(2, list.size)
        assertEquals("视频.mp4", list[0].title)
        assertEquals(0.25f, list[0].progress, 0.001f)
        assertEquals(1f, list[1].progress, 0.001f)
    }

    @Test
    fun `缺少 tasks 字段返回空列表`() {
        assertTrue(serverTasksFrom(JSONObject("{}")).isEmpty())
    }

    @Test
    fun `活动数只统计 pending running paused`() {
        val list = listOf(
            ServerTask("1", "upload", "running", "a"),
            ServerTask("2", "upload", "pending", "b"),
            ServerTask("3", "upload", "paused", "c"),
            ServerTask("4", "upload", "done", "d"),
            ServerTask("5", "upload", "failed", "e"),
        )
        assertEquals(3, activeServerTaskCount(list))
        assertFalse(list[3].isActive)
        assertTrue(list[2].isActive)
    }

    @Test
    fun `进度在缺少总量时不越界`() {
        assertEquals(0f, ServerTask("1", "x", "running", "t").progress, 0.001f)
        val over = ServerTask("2", "x", "running", "t", totalBytes = 10, doneBytes = 50)
        assertEquals(1f, over.progress, 0.001f)
    }
}
