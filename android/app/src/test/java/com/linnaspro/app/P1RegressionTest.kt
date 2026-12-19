package com.linnaspro.app

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 2026-12-08 四路审查所列 P1 的回归护栏(2.4.25)。
 *
 * 这些都是「靠代码结构保证正确性」的修复:相册查询的 API 分支、上传暂停的竞态窗口、
 * 续传定位失败时的退化读、字幕重建时保留播放意图、睡眠定时回前台重挂、锁定即取消任务…
 * 一旦有人把分支/守卫改回去,这里会立刻失败。
 */
class P1RegressionTest {

    private fun readMain(relative: String): String {
        val candidates = listOf(
            File("src/main/java/com/linnaspro/app/$relative"),
            File("app/src/main/java/com/linnaspro/app/$relative"),
            File("../app/src/main/java/com/linnaspro/app/$relative"),
        )
        for (f in candidates) if (f.exists()) return f.readText()
        throw AssertionError("找不到源文件 $relative(工作目录 ${File(".").absolutePath})")
    }

    @Test
    fun 相册查询按系统版本分支不再静默失败() {
        val s = readMain("backup/PhotoBackup.kt")
        // API 29+ 用 RELATIVE_PATH,24-28 用 DATA;两边都要有,否则老系统整机备份静默失效。
        assertTrue("缺少 API 29 分支", s.contains("Build.VERSION_CODES.Q"))
        assertTrue("缺少老系统 DATA 回退", s.contains("MediaStore.MediaColumns.DATA"))
        // 查询异常必须被记录并让上层报错重试。
        assertTrue(s.contains("lastQueryError = "))
        assertTrue("失败原因必须走字符串资源", s.contains("R.string.backup_query_failed"))
        assertFalse("查询异常不允许再完全静默", s.contains("catch (_: Exception) { /* 权限缺失等,跳过 */ }"))
    }

    @Test
    fun 相册备份失败不推进游标() {
        val s = readMain("backup/PhotoBackup.kt")
        assertTrue("缺少 stalled 冻结位", s.contains("var stalled = false"))
        assertTrue(s.contains("stalled = true"))
        // 失败分支里不能再出现「failed++ 紧跟 lastTs 前移」。
        assertFalse(
            "失败分支仍在推进 lastTs",
            s.contains("failed++\n                lastTs = maxOf(lastTs, item.dateAdded)"),
        )
        assertTrue("水位线前移必须受 stalled 约束", s.contains("if (!stalled) lastTs = maxOf(lastTs, item.dateAdded)"))
    }

    @Test
    fun 全选只选当前列表可见行() {
        val s = (readMain("ui/tabs/FileTabController.kt") + readMain("ui/tabs/FileTabBatchOps.kt") + readMain("ui/tabs/FileTabSortView.kt") + readMain("ui/tabs/FileTabDirPicker.kt") + readMain("ui/tabs/FileTabVaultTransfer.kt")).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","")
        val body = s.substringAfter("private fun selectAllFiles()").substringBefore("private fun toggleSelection")
        assertTrue("全选必须基于 listState.rows(筛选后)", body.contains("listState.rows.filterIsInstance<ListRow.FileRow>()"))
        assertFalse("全选不得再基于未过滤全集", body.contains("allRowsPrivate.filterIsInstance"))
    }

    @Test
    fun 目录请求带代号避免旧响应覆盖() {
        val s = (readMain("ui/tabs/FileTabController.kt") + readMain("ui/tabs/FileTabBatchOps.kt") + readMain("ui/tabs/FileTabSortView.kt") + readMain("ui/tabs/FileTabDirPicker.kt") + readMain("ui/tabs/FileTabVaultTransfer.kt")).replace("internal lateinit var ","private lateinit var ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal fun FileTabController.","private fun ").replace("internal fun ","private fun ").replace("FileTabController.","")
        assertTrue(s.contains("private var dirGen = 0"))
        assertTrue(s.contains("val gen = ++dirGen"))
        assertTrue("响应应用前必须校验代号", s.contains("if (gen != dirGen) return@withContext"))
        val root = s.substringAfter("fun showRoot()").substringBefore("fun enterLib")
        assertTrue("回根目录要让在飞请求失效", root.contains("dirGen++"))
    }

    @Test
    fun 出队后暂停或取消要生效() {
        val s = readMain("upload/UploadService.kt")
        // 动态并发下不再有 Semaphore 槽位:出队后先检查暂停/取消,再占用 active 名额,
        // 保证被暂停/取消的任务既不会被改回「上传中」,也不会白占一个并行名额。
        val dispatch = s.substringAfter("val task = queue.poll()")
            .substringBefore("队列空且没有在跑的任务")
        val guard = "if (task.state == ST_CANCELLED || task.state == ST_PAUSED) continue"
        assertTrue("出队后必须重新检查暂停/取消", dispatch.contains(guard))
        assertTrue(
            "暂停/取消检查必须在占用并发槽之前",
            dispatch.indexOf(guard) < dispatch.indexOf("active.incrementAndGet()"),
        )
        assertFalse("动态并发不应再遗留 Semaphore 槽位释放", s.contains("slots.release()"))
        assertTrue(
            "uploadTask 入口也必须拒绝暂停/取消",
            s.contains("if (task.state == ST_CANCELLED || task.state == ST_PAUSED) return"),
        )
    }

    @Test
    fun 续传定位失败退化为读丢弃() {
        val s = readMain("ClientUpload.kt")
        assertFalse("不允许 skip 返回 0 就 break", s.contains("if (n <= 0) break"))
        assertTrue(s.contains("resume offset failed"))
        assertTrue("必须用读丢弃兜底", s.contains("val m = input.read(buffer, 0, need)"))
    }

    @Test
    fun 换字幕保留播放意图() {
        // applySubtitle 于 A-P2-9 拆分为顶层扩展函数,位于 PlayerMediaItem.kt。
        val s = readMain("PlayerMediaItem.kt")
        val body = s.substringAfter("internal fun PlayerController.applySubtitle(")
        assertTrue("必须先记住 wasPlaying", body.contains("val wasPlaying = p.isPlaying"))
        assertTrue("重建后按 wasPlaying 恢复", body.contains("p.playWhenReady = wasPlaying"))
        assertFalse("不得在 prepare 之后再读 isPlaying", body.contains("p.playWhenReady = p.isPlaying"))
    }

    @Test
    fun 睡眠定时回前台重新挂上() {
        val timer = readMain("ui/player/PlayerSleepTimer.kt")
        assertTrue(timer.contains("fun resumeTicking()"))
        val ctrl = readMain("PlayerController.kt")
        val onStart = ctrl.substringAfter("fun onStart()").substringBefore("fun onStop()")
        assertTrue("onStart 必须重挂定时器", onStart.contains("sleep.resumeTicking()"))
    }

    @Test
    fun 锁定保险箱即取消任务并清临时明文() {
        val s = (readMain("VaultActivity.kt") + readMain("VaultLockPrompt.kt") + readMain("VaultListCore.kt") + readMain("VaultOpeners.kt") + readMain("VaultTransferOps.kt")).replace("internal fun VaultActivity.","private fun ").replace("internal suspend fun VaultActivity.","private suspend fun ").replace("internal fun ","private fun ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal const val ","private const val ").replace("VaultActivity.","")
        val body = s.substringAfter("private fun lockNow()").substringBefore("private fun loadList()")
        assertTrue("必须先取消在飞任务", body.contains("lifecycleScope.coroutineContext.cancelChildren()"))
        assertTrue("必须清 vault_dl 临时明文", body.contains("vault_dl\").deleteRecursively()"))
        assertTrue("必须清空条目缓存", body.contains("vaultEntries.clear()"))
        assertTrue("本地先锁定,服务端异步", body.indexOf("VaultSession.lock()") < body.indexOf("client.vaultLock(token)"))
    }

    @Test
    fun 保险箱列表不再吞异常() {
        val s = readMain("ClientVault.kt")
        val body = s.substringAfter("internal fun LinNasProClient.vaultList(").substringBefore("/** 保险箱内图片")
        assertFalse("不得把异常吞成空列表", body.contains("catch (_: Exception)"))
        assertTrue("必须让异常上抛", body.contains("JSONArray(get(\"/api/vault/ls\""))
    }
}
