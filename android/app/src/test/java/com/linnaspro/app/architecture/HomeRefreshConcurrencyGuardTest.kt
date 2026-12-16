package com.linnaspro.app.architecture

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** A-P2-5 / A-P2-7 护栏:发现首命中快返 + 首页刷新并发与状态判等。 */
class HomeRefreshConcurrencyGuardTest {

    private fun src(rel: String): String = File(rel).readText(Charsets.UTF_8)

    private val root = "src/main/java/com/linnaspro/app"

    @Test
    fun discoverReturnsAfterFirstHit() {
        val s = src("$root/Discovery.kt")
        assertTrue("discover 必须有可配聚合窗口", s.contains("aggregateWindowMs: Long = 400"))
        assertTrue("必须保留旧行为开关", s.contains("fullWindow: Boolean = false"))
        assertTrue("首命中必须用 Channel 通知", s.contains("Channel<Unit>(Channel.CONFLATED)"))
        assertTrue("无命中时要受总超时约束", s.contains("withTimeoutOrNull(totalTimeoutMs) { firstHit.receive() }"))
        assertTrue("首命中后只等聚合窗口", s.contains("delay(aggregateWindowMs)"))
    }

    @Test
    fun homeRefreshFanOutsIndependentReads() {
        val s = src("$root/ui/home/HomeTabController.kt")
        assertTrue("互不依赖的读取必须 async 并发", Regex("""=\s*async\s*\{""").findAll(s).count() >= 6)
        assertTrue("必须用 coroutineScope 收口", s.contains("coroutineScope {"))
        assertTrue("成功结果必须做 HomeUiState 判等", s.contains("if (next != lastState)"))
        assertTrue("必须记住上次成功状态", s.contains("lastState: HomeUiState?"))
    }
}
