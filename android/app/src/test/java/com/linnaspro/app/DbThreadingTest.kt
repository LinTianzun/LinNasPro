package com.linnaspro.app

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B5 护栏:确认「主线程查库」这条路已经被堵死,热路径都改成了内存缓存 / IO 线程。
 *
 * 这些断言读源码文本,属于结构性回归护栏 —— 有人再把 `OfflineStore.get` / `PlaybackStore.position`
 * 这类 runBlocking 查询塞回主线程、或者把 `allowMainThreadQueries()` 加回去,单测立刻红。
 * 运行时行为由其余单测与真机 StrictMode / 冷启动 Fully drawn 观测覆盖。
 */
class DbThreadingTest {

    // ---------- 读取工具 ----------

    private fun mainDir(): File {
        val candidates = listOf(
            File("src/main/java/com/linnaspro/app"),
            File("app/src/main/java/com/linnaspro/app"),
            File("../app/src/main/java/com/linnaspro/app"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: throw AssertionError("cannot locate src/main/java from ${File(".").absolutePath}")
    }

    private fun read(relative: String): String {
        val f = File(mainDir(), relative)
        assertTrue("missing source file: ${f.absolutePath}", f.isFile)
        return f.readText()
    }

    private fun linesWith(text: String, vararg needles: String): List<String> =
        text.lineSequence().filter { line -> needles.any { line.contains(it) } }.toList()

    /**
     * 找出「在主线程调用」的匹配行:命中行本身没有 withContext( 时,再看上一行
     * (允许 `val x = withContext(Dispatchers.IO) {\n    OfflineStore.localFile(...)` 这种换行写法)。
     */
    private fun badCalls(text: String, vararg needles: String): List<String> {
        val lines = text.lines()
        val bad = ArrayList<String>()
        for ((i, line) in lines.withIndex()) {
            if (needles.none { line.contains(it) }) continue
            if (line.contains("withContext(")) continue
            val prev = if (i > 0) lines[i - 1] else ""
            if (prev.contains("withContext(")) continue
            bad.add(line.trim())
        }
        return bad
    }

    // ---------- 开关与缓存 ----------

    @Test
    fun mainThreadQueries开关已移除且全仓无残留() {
        val hit = mainDir().walkTopDown()
            .filter { it.isFile && it.name.endsWith(".kt") }
            .filter { it.readText().contains("allowMainThreadQueries") }
            .map { it.relativeTo(mainDir()).path }
            .toList()
        assertTrue("still calls allowMainThreadQueries: $hit", hit.isEmpty())
    }

    @Test
    fun OfflineStore提供主线程安全的内存索引() {
        val src = read("OfflineStore.kt")
        assertTrue("OfflineStore must expose primeIndex()", src.contains("fun primeIndex("))
        assertTrue("OfflineStore must expose localFileCached()", src.contains("fun localFileCached("))
        assertTrue("OfflineStore must expose localFilesCached()", src.contains("fun localFilesCached("))
        assertTrue("OfflineStore must expose cachedSize()", src.contains("fun cachedSize("))
        assertTrue("OfflineStore index must be volatile", src.contains("private var doneIndex"))
    }

    @Test
    fun PlaybackStore提供主线程安全的续播缓存() {
        val src = read("PlaybackStore.kt")
        assertTrue("PlaybackStore must expose primeCache()", src.contains("fun primeCache("))
        assertTrue("PlaybackStore must expose positionCached()", src.contains("fun positionCached("))
    }

    @Test
    fun App启动时后台预热两个缓存() {
        val src = read("LinNasApp.kt")
        assertTrue(src.contains("OfflineStore.primeIndex("))
        assertTrue(src.contains("PlaybackStore.primeCache("))
    }

    // ---------- 热路径不得同步查库 ----------

    @Test
    fun 播放器不再同步查库或扫离线目录() {
        val src = read("PlayerController.kt")
        assertTrue(
            "PlayerController must not call PlaybackStore.position() on the main thread",
            badCalls(src, "PlaybackStore.position(").isEmpty(),
        )
        assertTrue(
            "PlayerController must not call OfflineStore.get() on the main thread",
            badCalls(src, "OfflineStore.get(").isEmpty(),
        )
        assertTrue(src.contains("PlaybackStore.positionCached("))
    }

    @Test
    fun 文件与媒体Tab不再同步扫离线目录() {
        for (f in listOf(
            "ui/tabs/FileTabController.kt",
            "ui/tabs/MediaTabController.kt",
            "CollectionsActivity.kt",
            "ImageActivity.kt",
        )) {
            val src = read(f)
            val bad = badCalls(src, "OfflineStore.localFile(", "OfflineStore.localFiles(")
            assertTrue("$f still touches OfflineStore.localFile on the caller thread: $bad", bad.isEmpty())
            val badAll = badCalls(src, "OfflineStore.all(")
            assertTrue("$f still scans OfflineStore.all() on the caller thread: $badAll", badAll.isEmpty())
            val badGet = badCalls(src, "OfflineStore.get(")
            assertTrue("$f still calls OfflineStore.get() on the caller thread: $badGet", badGet.isEmpty())
        }
    }

    @Test
    fun 传输Tab所有改库操作都在协程里() {
        val src = read("ui/tabs/TransferTabController.kt")
        val bad = badCalls(src, "OfflineStore.remove(", "TransferStore.remove(", "TransferStore.put(")
        assertTrue("TransferTabController mutates DB outside withContext: $bad", bad.isEmpty())
        assertTrue(
            "TransferTabController must not call OfflineStore.get() directly",
            badCalls(src, "OfflineStore.get(").isEmpty(),
        )
    }

    @Test
    fun 离线缓存页不再在主线程采集状态() {
        val src = read("OfflineCacheActivity.kt")
        assertFalse(
            "refresh() must not collect on the main thread",
            src.contains("private fun refresh() = applyFrame(collectFrame())"),
        )
        assertTrue(src.contains("refreshOffMain()"))
    }

    @Test
    fun 传输服务状态变更是挂起函数() {
        val src = read("transfer/TransferService.kt")
        for (fn in listOf("enqueue", "resume", "pause", "cancel", "remove")) {
            assertTrue(
                "TransferService.$fn must be suspend",
                src.contains("suspend fun $fn(ctx: Context"),
            )
        }
        assertTrue(src.contains("import kotlinx.coroutines.withContext"))
    }
}
