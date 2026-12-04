package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * 服务端任务 SSE 帧解析:
 * 服务端只推 `{"type":"update"|"remove","id":"tk..."}`(没有任务数组),客户端解析出事件后
 * 自己 refetch `GET /api/tasks`。JSONObject 需要 Robolectric 提供真实实现。
 */
@RunWith(RobolectricTestRunner::class)
class ClientTasksTest {

    @Test
    fun `update 帧解析出任务 id`() {
        val event = parseTaskStreamFrame("""{"type":"update","id":"tk1"}""")
        assertEquals(TaskStreamEvent("update", "tk1"), event)
    }

    @Test
    fun `remove 帧解析出任务 id`() {
        val event = parseTaskStreamFrame("""{"type":"remove","id":"tk2"}""")
        assertEquals("remove", event?.type)
        assertEquals("tk2", event?.id)
    }

    @Test
    fun `update 帧带任务快照时解析出完整任务`() {
        val frame = """{"type":"update","id":"tk9","task":{"id":"tk9","kind":"upload","state":"running","title":"a.mp4","totalBytes":100,"doneBytes":40,"speedBps":2048}}"""
        val event = parseTaskStreamFrame(frame)!!
        assertEquals("tk9", event.id)
        val task = event.task!!
        assertEquals("a.mp4", task.title)
        assertEquals(40L, task.doneBytes)
        assertEquals(0.4f, task.progress, 0.001f)
    }

    @Test
    fun `remove 帧不带任务快照`() {
        val event = parseTaskStreamFrame("""{"type":"remove","id":"tk9"}""")!!
        assertNull(event.task)
    }

    @Test
    fun `缺 type 时按 update 处理`() {
        assertEquals(TaskStreamEvent("update", "tk3"), parseTaskStreamFrame("""{"id":"tk3"}"""))
    }

    @Test
    fun `空帧与坏帧一律丢弃`() {
        assertNull(parseTaskStreamFrame(""))
        assertNull(parseTaskStreamFrame("   "))
        assertNull(parseTaskStreamFrame("not-json"))
        assertNull(parseTaskStreamFrame("{"))
        assertNull(parseTaskStreamFrame("""{"type":"update"}"""))
        assertNull(parseTaskStreamFrame("""{"type":"update","id":""}"""))
    }
}