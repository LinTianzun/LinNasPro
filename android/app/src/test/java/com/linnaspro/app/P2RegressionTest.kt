package com.linnaspro.app

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 评审 P2 批次的源码护栏(2026-12-08,2.4.26)。
 *
 * 这些行为大多只能在真机上复现(系统分享授权、进程被杀、服务端不按 Range 返回、
 * 触底翻页失败、按 Home 进小窗……),所以用文本断言把「已经修好的写法」钉住,
 * 避免以后重构时悄悄退回去。断言只读源码文本,不依赖 Android 运行时。
 */
class P2RegressionTest {

    private fun readMain(relative: String): String {
        val candidates = listOf(
            "src/main/java/com/linnaspro/app/$relative",
            "app/src/main/java/com/linnaspro/app/$relative",
            "../app/src/main/java/com/linnaspro/app/$relative",
        )
        for (path in candidates) {
            val f = File(path)
            if (f.exists()) return f.readText()
        }
        throw AssertionError("找不到源码:$relative(工作目录 ${File(".").absolutePath})")
    }

    @Test
    fun 分享进来的文件要持久化读取授权() {
        val src = readMain("ShareReceiverActivity.kt")
        assertTrue(
            "系统分享的 URI 授权只在当前进程有效,入队前必须 takePersistableUriPermission:" +
                "否则后台上传必 SecurityException",
            src.contains("takePersistableUriPermission(") &&
                src.contains("Intent.FLAG_GRANT_READ_URI_PERMISSION"),
        )
    }

    @Test
    fun 清空离线缓存要同时删掉磁盘文件() {
        val src = readMain("OfflineStore.kt")
        val body = src.substringAfter("fun clearAll(ctx: Context)").substringBefore("fun totalBytes")
        assertTrue("clearAll 必须删已完成文件", body.contains("fileFor(ctx, e.vpath).delete()"))
        assertTrue("clearAll 必须删 .part 残留", body.contains("partFor(ctx, e.vpath).delete()"))
        assertTrue("删文件必须发生在清表之前", body.indexOf("delete()") < body.indexOf("clearAll()"))
    }

    @Test
    fun 非断点响应要先把偏移归零再算总长() {
        val src = readMain("transfer/TransferService.kt")
        val reset = src.indexOf("if (resp.code != 206 && startAt > 0) startAt = 0")
        val total = src.indexOf("val total = if (contentLength > 0) startAt + contentLength else item.total")
        assertTrue("两处标记都要在", reset > 0 && total > 0)
        assertTrue("startAt 归零必须排在 total 之前,否则进度永远到不了 100%", reset < total)
    }

    @Test
    fun 进程重启后未完成下载自动续传() {
        val src = readMain("OfflineDownloader.kt")
        val recover = src.substringAfter("suspend fun recoverInterrupted")
            .substringBefore("// ---- 队列调度 ----")
        assertTrue(
            "重启时 DOWNLOADING 应重新入队(ST_QUEUED)交给 pump 续传,而不是一律挂成 PAUSED",
            recover.contains("OfflineStore.ST_QUEUED"),
        )
    }

    @Test
    fun 翻页失败后还能再次触发() {
        val src = readMain("ui/tabs/MediaTabController.kt")
        assertTrue("必须有翻页退避字段", src.contains("private var pageRetryAt = 0L"))
        assertTrue(
            "翻页失败不能把 canLoadMore 关死",
            src.contains("pageRetryAt = System.currentTimeMillis() + PAGE_RETRY_BACKOFF_MS") &&
                src.contains("screen.canLoadMore = true"),
        )
        assertTrue("触底重试要在退避期内直接返回", src.contains("if (System.currentTimeMillis() < pageRetryAt) return"))
    }

    @Test
    fun 字幕选择跨集记住() {
        // 弹层代码已拆到 ui/player/PlayerSheetsController.kt（B1），两文件合并断言
        val src = readMain("PlayerController.kt") + readMain("ui/player/PlayerSheetsController.kt") +
            readMain("PlayerPlaylistFlow.kt")
        assertTrue("要有字幕偏好键", src.contains("PREF_SUBTITLE = \"player_subtitle\""))
        assertTrue(
            "要有稳定的轨标识",
            src.contains("fun subtitleKey(t: SubtitleTrack)") ||
                src.contains("fun PlayerController.subtitleKey(t: SubtitleTrack)"),
        )
        // C④ 拆到 PlayerPlaylistFlow.kt 后,函数变成 PlayerController 扩展函数。
        val find = src.substringAfter("fun PlayerController.findSubFor")
            .substringBefore("fun PlayerController.updateTitleWithIndex")
        assertTrue("取字幕时要先看用户的选择", find.contains("PREF_SUBTITLE"))
        assertTrue(
            "用户主动关闭要记住",
            src.contains("putString(PREF_SUBTITLE, \"off\")") ||
                src.contains("putString(PlayerController.PREF_SUBTITLE, \"off\")"),
        )
    }

    @Test
    fun 多音轨可选且换集自动复位() {
        val src = readMain("PlayerController.kt") + readMain("ui/player/PlayerSheetsController.kt") +
            readMain("PlayerProgressTranscode.kt")
        assertTrue("要有音轨面板", src.contains("showAudioTrackPanel()"))
        assertTrue("切换要走 TrackSelectionOverride", src.contains("setOverrideForType("))
        assertTrue("换视频必须清掉上一集的音轨覆盖", src.contains("clearOverrides()"))
        val sheets = readMain("ui/player/PlayerSheets.kt")
        assertTrue("更多面板要有音轨入口", sheets.contains("PlayerMoreAction.AUDIO"))
        assertTrue("音轨入口要用新图标", sheets.contains("R.drawable.ic_player_audio"))
    }

    @Test
    fun 按Home离开自动进画中画() {
        val src = readMain("PlayerActivity.kt")
        assertTrue("PlayerActivity 必须覆写 onUserLeaveHint", src.contains("override fun onUserLeaveHint()"))
        assertTrue("委托给控制器", src.contains("controller.onUserLeaveHintEnterPip()"))
        // 第 2 批拆分后 onUserLeaveHintEnterPip 在 ui/player/PlayerWindowController.kt
        val window = readMain("PlayerController.kt") + readMain("PlayerWindowController.kt")
        assertTrue("只在播放中进小窗", window.contains(".onUserLeaveHintEnterPip(") && window.contains("if (!p.isPlaying) return"))
    }

    @Test
    fun 保险箱与图片页禁止截屏() {
        val vault = (readMain("VaultActivity.kt") + readMain("VaultLockPrompt.kt") + readMain("VaultListCore.kt") + readMain("VaultOpeners.kt") + readMain("VaultTransferOps.kt")).replace("internal fun VaultActivity.","private fun ").replace("internal suspend fun VaultActivity.","private suspend fun ").replace("internal fun ","private fun ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal const val ","private const val ").replace("VaultActivity.","")
        assertTrue("保险箱要 FLAG_SECURE", vault.contains("LayoutParams.FLAG_SECURE"))
        assertTrue("图片页要 FLAG_SECURE", readMain("ImageActivity.kt").contains("LayoutParams.FLAG_SECURE"))
        // 2026-12-11:仅保险箱来源禁止截屏;普通图片必须可截图,否则用户连自己照片都截不了。
        assertTrue(
            "图片页 FLAG_SECURE 必须按 EXTRA_SECURE 条件生效",
            readMain("ImageActivity.kt").contains("getBooleanExtra(EXTRA_SECURE, false)"),
        )
        assertTrue("保险箱打开图片必须带 secure = true", readMain("VaultOpeners.kt").contains("secure = true"))
        assertTrue("分享页要 FLAG_SECURE", readMain("SharesActivity.kt").contains("LayoutParams.FLAG_SECURE"))
    }

    @Test
    fun 保险箱解锁一次进程内保持不退后台自锁() {
        val vault = (readMain("VaultActivity.kt") + readMain("VaultLockPrompt.kt") + readMain("VaultListCore.kt") + readMain("VaultOpeners.kt") + readMain("VaultTransferOps.kt")).replace("internal fun VaultActivity.","private fun ").replace("internal suspend fun VaultActivity.","private suspend fun ").replace("internal fun ","private fun ").replace("internal var ","private var ").replace("internal val ","private val ").replace("internal const val ","private const val ").replace("VaultActivity.","")
        // 用户 2026-12-08 反馈:解锁不要频繁,退出 App/登出/升级前不再重复验证。
        assertTrue("退后台不得再自锁(不得覆写 onStop 调 lockNow)", "override fun onStop()" !in vault)
        assertTrue("不得再有 suppressAutoLock 自动锁逻辑", "suppressAutoLock" !in vault)
        // 解锁态必须仍然只存在于进程内存里(进程被杀即失效)。
        val session = vault.substringAfter("object VaultSession")
        assertTrue("VaultSession 必须仍是内存对象", session.contains("private var token") && "SharedPreferences" !in session)
        // 真正重新验证的时机必须保留。
        assertTrue("手动锁定按钮要保留", vault.contains("private fun lockNow()") && vault.contains("VaultSession.lock()"))
        val logoutSrc = readMain("ui/settings/SettingsLogic.kt")
        assertTrue("退出登录必须锁保险箱", logoutSrc.contains("VaultSession.lock()"))
        val appSrc = readMain("LinNasApp.kt")
        assertTrue("App 升级必须锁保险箱", appSrc.contains("vault_last_version_code") && appSrc.contains("VaultSession.lock()"))
    }

    @Test
    fun 进程被杀后下载队列在应用启动时重建() {
        val app = readMain("LinNasApp.kt")
        assertTrue(
            "LinNasApp.onCreate 必须调 TransferService.restore() 重建进程死亡后丢失的下载队列",
            app.contains("TransferService.restore("),
        )
        val src = readMain("transfer/TransferService.kt")
        assertTrue("TransferService 必须有 suspend restore", src.contains("suspend fun restore(ctx: Context)"))
        assertTrue(
            "restore 必须把 ST_RUNNING / ST_QUEUED 重新入队",
            src.contains("TransferStore.ST_RUNNING") && src.contains("TransferStore.ST_QUEUED"),
        )
        assertTrue(
            "resume 必须接受 ST_RUNNING 的残留状态",
            src.contains("canResume(state: String)") && src.contains("state == TransferStore.ST_RUNNING"),
        )
    }
}
