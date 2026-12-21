package com.linnaspro.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * B4 性能护栏:能纯函数验证的就验行为(日期格式、缩略图宽度),
 * 其余用「源码必须包含 / 必须不包含」守住回归 —— 这些点一旦被改回去就是性能回退,
 * 而行为测试在 Robolectric-free 单测里很难直接观测。
 *
 * 注意:断言消息保持 ASCII(I18nGuardTest 会把新增中文串当违规词条)。
 */
class PerfBudgetTest {

    private fun readMain(rel: String): String {
        val candidates = listOf(
            File("src/main/$rel"),
            File("app/src/main/$rel"),
            File("../app/src/main/$rel"),
        )
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: throw AssertionError("cannot locate src/main/$rel (cwd=${File(".").absolutePath})")
    }

    // ---------- 行为 ----------

    @Test
    fun recentDateUsesMonthDayAndTime() {
        val now = System.currentTimeMillis() / 1000
        assertTrue(
            "recent timestamps should render as MM-dd HH:mm",
            FileFormat.date(now - 60).matches(Regex("\\d{2}-\\d{2} \\d{2}:\\d{2}")),
        )
    }

    @Test
    fun oldDateUsesFullDate() {
        val now = System.currentTimeMillis() / 1000
        assertTrue(
            "timestamps older than a week should render as yyyy-MM-dd",
            FileFormat.date(now - 40 * 86400L).matches(Regex("\\d{4}-\\d{2}-\\d{2}")),
        )
    }

    @Test
    fun thumbWidthFollowsViewMode() {
        assertEquals(ThumbWidth.LIST, ThumbWidth.forViewMode(false))
        assertEquals(ThumbWidth.GRID, ThumbWidth.forViewMode(true))
        assertTrue(ThumbWidth.LIST < ThumbWidth.GRID)
        assertTrue(ThumbWidth.GRID < ThumbWidth.DETAIL)
        assertTrue(ThumbWidth.LIST < ThumbWidth.PLAYER_PICKER)
    }

    // ---------- 源码护栏 ----------

    @Test
    fun dateFormatterIsCachedPerThread() {
        val src = readMain("java/com/linnaspro/app/FileRows.kt")
        assertTrue(
            "FileFormat.date must reuse a per-thread SimpleDateFormat",
            src.contains("ThreadLocal<java.text.SimpleDateFormat>"),
        )
        assertTrue(src.contains("recentDateFormat.get()"))
        assertTrue(src.contains("oldDateFormat.get()"))
    }

    @Test
    fun transferPollingOnlyWhileVisible() {
        val src = readMain("java/com/linnaspro/app/ui/tabs/TransferTabController.kt")
        assertTrue(
            "poller must bail out when polling is disabled",
            src.contains("if (!polling) return"),
        )
        assertTrue(src.contains("polling = true"))
        assertTrue(src.contains("polling = false"))
    }

    @Test
    fun uiLayerNeverBlocksMainThread() {
        // T-06 follow-up: the 1s tick used to runBlocking twice per second on the
        // main thread (SQLite reads via TransferStore/OfflineStore, which are
        // runBlocking internally). All UI-layer reads now go through withContext(IO).
        val candidates = listOf(
            File("src/main/java/com/linnaspro/app/ui"),
            File("app/src/main/java/com/linnaspro/app/ui"),
            File("../app/src/main/java/com/linnaspro/app/ui"),
        )
        val uiDir = candidates.firstOrNull { it.isDirectory }
            ?: throw AssertionError("cannot locate ui dir (cwd=${File(".").absolutePath})")
        val offenders = uiDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .flatMap { f ->
                f.readText().lines()
                    .filter {
                        it.isNotBlank() &&
                            !it.trimStart().startsWith("//") &&
                            !it.trimStart().startsWith("/*") &&
                            !it.trimStart().startsWith("*") && // block-comment continuation lines
                            it.contains("runBlocking")
                    }
                    .map { "${f.name}: ${it.trim()}" }
            }
        assertTrue(
            "UI layer must not call runBlocking on the main thread, offenders=${offenders.toList()}",
            offenders.toList().isEmpty(),
        )
        val transferSrc = readMain("java/com/linnaspro/app/ui/tabs/TransferTabController.kt")
        assertTrue(
            "TransferTabController DB reads must hop to IO",
            transferSrc.contains("withContext(Dispatchers.IO)"),
        )
    }

    @Test
    fun failedUploadsArePushedNotPolled() {
        val src = (readMain("java/com/linnaspro/app/ui/tabs/FileTabController.kt") + readMain("java/com/linnaspro/app/ui/tabs/FileTabBatchOps.kt") + readMain("java/com/linnaspro/app/ui/tabs/FileTabSortView.kt") + readMain("java/com/linnaspro/app/ui/tabs/FileTabDirPicker.kt") + readMain("java/com/linnaspro/app/ui/tabs/FileTabVaultTransfer.kt")).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","")
        assertTrue(src.contains("observeFailedCount"))
        assertFalse(
            "the 1Hz failed-count polling must not come back",
            src.contains("delay(1_000)"),
        )
    }

    @Test
    fun coldStartFetchesDisksInParallelOnce() {
        val src = readMain("java/com/linnaspro/app/MainActivity.kt") +
            readMain("java/com/linnaspro/app/MainActivityConnection.kt")
        assertTrue(src.contains("async { repo.disks() }"))
        assertTrue(
            "me-page disks must reuse the already loaded disk list",
            src.contains("meDiskRows(loadedLibs, loadedDisks)"),
        )
    }

    @Test
    fun gifDecodingUsesLifecycleScopeWithByteCap() {
        val src = readMain("java/com/linnaspro/app/ImageActivity.kt")
        assertTrue(src.contains("MAX_IMAGE_BYTES = 32L * 1024 * 1024"))
        assertTrue(src.contains("readLimited("))
        assertFalse(
            "raw Thread per bind must not come back",
            src.contains("Thread {"),
        )
        assertTrue(src.contains("if (holder.zoom.tag != url) return@withContext"))
    }

    @Test
    fun listPartitionIsComputedOnce() {
        val src = readMain("java/com/linnaspro/app/ui/files/FilesList.kt")
        assertTrue(src.contains("remember(state.rows) { state.rows.partition { it is ListRow.Lib } }"))
        assertTrue(src.contains("items(fileRows, key ="))
        assertFalse(src.contains("state.rows.filterNot { it is ListRow.Lib }"))
    }

    @Test
    fun deviceHeadersAndVersionNameAreCached() {
        val http = readMain("java/com/linnaspro/app/HttpCore.kt")
        assertTrue(http.contains("cachedDeviceHeaders"))
        val prefs = readMain("java/com/linnaspro/app/Prefs.kt")
        assertTrue(prefs.contains("cachedVersionName"))
    }

    @Test
    fun photoBackupOnlyRunsOnUnmeteredWithBackoff() {
        val src = readMain("java/com/linnaspro/app/backup/PhotoBackup.kt")
        assertTrue(src.contains("NetworkType.UNMETERED"))
        assertTrue(src.contains("setBackoffCriteria(BackoffPolicy.EXPONENTIAL"))
        assertTrue(src.contains("setRequiresBatteryNotLow(true)"))
    }
}
