package com.linnaspro.app

import com.linnaspro.app.transfer.TransferService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 回归(P1-9):进程被杀 / 重启后 TransferService 的内存下载队列(ConcurrentLinkedQueue)会丢,
 * 但 TransferStore 里的记录还停在 ST_RUNNING / ST_QUEUED —— 不重建就永远卡在「排队中」。
 *
 * 判定逻辑抽成纯函数(restorePlan / canResume)在这里覆盖;「启动时真的调 restore()」由
 * P2RegressionTest 的源码守卫守住。
 *
 * 注:不启动 Robolectric / Room —— @SQLiteMode(NATIVE) 的 Room 查询在 Windows 全量单测里会让
 * robolectric-nativeruntime.dll 段错误(EXCEPTION_ACCESS_VIOLATION),所以这里只测纯逻辑。
 */
class TransferRestoreTest {
    private fun item(id: String, state: String) =
        TransferStore.Item(id = id, title = id, url = "http://127.0.0.1/$id", state = state)

    @Test
    fun 只重建running和queued两类() {
        val items = listOf(
            item("run", TransferStore.ST_RUNNING),
            item("que", TransferStore.ST_QUEUED),
            item("paused", TransferStore.ST_PAUSED),
            item("failed", TransferStore.ST_FAILED),
            item("done", TransferStore.ST_DONE),
            item("cancelled", TransferStore.ST_CANCELLED),
        )

        assertEquals(listOf("run", "que"), TransferService.restorePlan(items).map { it.id })
    }

    @Test
    fun restorePlan对空列表与全终态返回空() {
        assertTrue(TransferService.restorePlan(emptyList()).isEmpty())
        val finished = listOf(
            item("done", TransferStore.ST_DONE),
            item("cancelled", TransferStore.ST_CANCELLED),
            item("paused", TransferStore.ST_PAUSED),
            item("failed", TransferStore.ST_FAILED),
        )
        assertTrue(TransferService.restorePlan(finished).isEmpty())
    }

    @Test
    fun canResume接受paused_failed_queued_running() {
        assertTrue(TransferService.canResume(TransferStore.ST_PAUSED))
        assertTrue(TransferService.canResume(TransferStore.ST_FAILED))
        assertTrue(TransferService.canResume(TransferStore.ST_QUEUED))
        assertTrue(TransferService.canResume(TransferStore.ST_RUNNING))
        assertFalse(TransferService.canResume(TransferStore.ST_DONE))
        assertFalse(TransferService.canResume(TransferStore.ST_CANCELLED))
    }
}
