package com.linnaspro.app.upload

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.linnaspro.app.Prefs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * T-24:UploadService 状态机单测。
 *
 * 上传队列的状态迁移(排队 → 上传中 → 完成 / 暂停 / 取消 / 失败)是传输页与
 * 文件页聚合条的行为基础,此前零覆盖。companion 的状态常量与迁移函数都是
 * static 语义,用 Robolectric 直接驱动。
 *
 * 入队走 [UploadService.startForTests](不 kick 服务):单测要确定性——
 * worker 异步跑真实上传会污染断言;网络行为由 UploadQueuePolicy / ClientUpload 覆盖。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UploadServiceStateMachineTest {

    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        Prefs.init(ctx)
        UploadService.resetQueueForTests()
    }

    @After
    fun tearDown() {
        UploadService.resetQueueForTests()
    }

    /** 入队一个任务并返回其稳定任务 ID(progress 以 UUID 为键,不是文件名)。 */
    private fun start(name: String = "IMG_0001.jpg", size: Long = 1024): String =
        UploadService.startForTests(Uri.parse("content://media/1"), name, size, "/lib1")

    @Test
    fun `start 入队后状态为排队中且进度表有记录`() {
        val id = start()
        assertEquals(UploadService.ST_QUEUED, UploadService.progress[id]!!.state)
        assertEquals(1, UploadService.queue.size)
        assertEquals(1, UploadService.progress.size)
    }

    @Test
    fun `pause 把进行中任务置为已暂停并移出队列`() {
        val id = start()
        UploadService.progress[id]!!.state = UploadService.ST_RUNNING
        UploadService.pause(ctx, id)
        assertEquals(UploadService.ST_PAUSED, UploadService.progress[id]!!.state)
        assertEquals(0, UploadService.queue.size)
    }

    @Test
    fun `pause 对已完成或已取消的任务是幂等空操作`() {
        val id = start()
        UploadService.cancel(ctx, id)
        UploadService.pause(ctx, id)
        assertEquals(UploadService.ST_CANCELLED, UploadService.progress[id]!!.state)
        // 已取消记录仍在进度表里(供 UI 展示「已取消」),只是不能再操作
        assertEquals(1, UploadService.progress.size)
    }

    @Test
    fun `resume 只对已暂停或失败态生效并回到排队中`() {
        val id = start()
        UploadService.pause(ctx, id)
        assertTrue(UploadService.resume(ctx, id))
        assertEquals(UploadService.ST_QUEUED, UploadService.progress[id]!!.state)
        assertEquals(1, UploadService.queue.size)

        // 排队中的任务不能 resume(否则重复入队)
        assertFalse(UploadService.resume(ctx, id))
        assertEquals(1, UploadService.queue.size)
    }

    @Test
    fun `resume 对不存在的任务返回 false`() {
        assertFalse(UploadService.resume(ctx, "no-such-id"))
    }

    @Test
    fun `cancel 置为已取消,后续 resume 与 pause 均无效`() {
        val id = start()
        UploadService.cancel(ctx, id)
        assertEquals(UploadService.ST_CANCELLED, UploadService.progress[id]!!.state)
        assertFalse(UploadService.resume(ctx, id))
        UploadService.pause(ctx, id)
        assertEquals(UploadService.ST_CANCELLED, UploadService.progress[id]!!.state)
    }

    @Test
    fun `restore 把持久化的运行中或排队中恢复为已暂停并丢弃已完成`() {
        val now = System.currentTimeMillis()
        val saved = org.json.JSONArray()
        saved.put(org.json.JSONObject()
            .put("id", "t-run").put("uri", "content://media/1").put("name", "运行中.mp4")
            .put("size", 100).put("dir", "/lib1").put("sent", 50)
            .put("state", UploadService.ST_RUNNING).put("updatedAt", now))
        saved.put(org.json.JSONObject()
            .put("id", "t-done").put("uri", "content://media/2").put("name", "完成.mp4")
            .put("size", 100).put("dir", "/lib1").put("sent", 100)
            .put("state", UploadService.ST_DONE).put("updatedAt", now))
        Prefs.set(UploadService.PREF_TASKS, saved.toString())

        UploadService.restore()

        assertEquals(1, UploadService.progress.size)
        // 运行中的任务恢复为已暂停(不自动续传,防半上传文件被拼坏),
        // 排队中同样恢复为已暂停;完成与已取消的直接丢弃。
        assertEquals(UploadService.ST_PAUSED, UploadService.progress["t-run"]!!.state)
        assertNull(UploadService.queue.peek()?.id)
    }

    @Test
    fun `restore 兼容没有 id 的旧数据并回写稳定 id`() {
        val now = System.currentTimeMillis()
        val saved = org.json.JSONArray()
        saved.put(org.json.JSONObject()
            .put("uri", "content://media/9").put("name", "旧数据.mp4")
            .put("size", 100).put("dir", "/lib1").put("sent", 10)
            .put("state", UploadService.ST_QUEUED).put("updatedAt", now))
        Prefs.set(UploadService.PREF_TASKS, saved.toString())

        UploadService.restore()

        // 旧数据没有 id:回写一个稳定 id,避免每次启动都重新生成
        assertEquals(1, UploadService.progress.size)
        assertEquals(UploadService.ST_PAUSED, UploadService.progress.values.first().state)
        assertNotNull(UploadService.progress.values.first().id)
    }

    @Test
    fun `clearFinished 只清完成与取消,保留暂停与失败`() {
        val cancelled = start("a.mp4"); UploadService.cancel(ctx, cancelled)
        val paused = start("b.mp4"); UploadService.pause(ctx, paused)
        val failed = start("c.mp4"); UploadService.progress[failed]!!.state = UploadService.ST_FAILED + ": timeout"

        UploadService.clearFinished()

        assertEquals(2, UploadService.progress.size)
        assertTrue(UploadService.progress.values.all {
            it.state == UploadService.ST_PAUSED || UploadService.isFailed(it.state)
        })
    }

    @Test
    fun `retryFailed 只重试失败态任务`() {
        val failed = start("a.mp4"); UploadService.progress[failed]!!.state = UploadService.ST_FAILED + ": net"
        val paused = start("b.mp4"); UploadService.pause(ctx, paused)
        val cancelled = start("c.mp4"); UploadService.cancel(ctx, cancelled)

        assertEquals(1, UploadService.retryFailed(ctx))
        assertEquals(UploadService.ST_QUEUED, UploadService.progress[failed]!!.state)
        assertEquals(UploadService.ST_PAUSED, UploadService.progress[paused]!!.state)
        assertEquals(UploadService.ST_CANCELLED, UploadService.progress[cancelled]!!.state)
    }

    @Test
    fun `failedCount 与 observeFailedCount 统计失败前缀`() {
        assertEquals(0, UploadService.failedCount())
        val failed = start("a.mp4"); UploadService.progress[failed]!!.state = UploadService.ST_FAILED + ": x"
        assertEquals(1, UploadService.failedCount())

        var seen = -1
        val unsub = UploadService.observeFailedCount { seen = it }
        // 订阅时立即回调一次当前值(主线程 post 的后续变更不走这里)
        assertEquals(1, seen)
        unsub()
    }
}
