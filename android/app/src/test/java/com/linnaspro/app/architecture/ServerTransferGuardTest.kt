package com.linnaspro.app.architecture

import com.linnaspro.app.ui.settings.SettingsLogic
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * 传输策略(并发 + 限速 + 播放降速)的双端一致性护栏:
 * - Android 侧取值归一化与服务端校验区间一致(1–16 / 0–1GB/s);
 * - 文案两套语言都在(缺一个就是中文兜底或空白);
 * - 设置页仍挂在这条链路上(卡片 → 保存回调 → 仓�� settingsUpdate);
 * - 能读到服务端源码时,顺带核对字段名与限速实现不被改回(独立跑 Android 的 CI 会跳过这段)。
 */
class ServerTransferGuardTest {

    private fun read(path: String): String = File(path).readText(Charsets.UTF_8)

    private fun android(path: String) = read("src/main/java/com/linnaspro/app/$path")

    private fun serverRoot(): File? =
        listOf(File("../../server"), File("../../../server")).firstOrNull { it.isDirectory }

    @Test
    fun valuesClampToServerBounds() {
        val v = SettingsLogic.ServerTransferValues(
            maxUploads = 0,
            maxDownloads = 99,
            uploadLimitKBps = -5,
            downloadLimitKBps = 10 * 1024 * 1024,
        ).normalized()
        assertEquals(1, v.maxUploads)
        assertEquals(16, v.maxDownloads)
        assertEquals(0, v.uploadLimitKBps)
        assertEquals(1024 * 1024, v.downloadLimitKBps)
    }

    @Test
    fun summaryShowsUnlimitedAsInfinity() {
        val limited = SettingsLogic.ServerTransferValues(
            maxUploads = 2, maxDownloads = 4, uploadLimitKBps = 512, downloadLimitKBps = 0,
        ).summary()
        assertTrue(limited, limited.contains("U 2 / D 4"))
        assertTrue(limited, limited.contains("U 512KB/s"))
        assertTrue(limited, limited.contains("D∞"))
    }

    @Test
    fun stringsExistInBothLocales() {
        val names = listOf(
            "settings_server_transfer_title", "settings_server_transfer_desc",
            "settings_max_uploads", "settings_max_downloads",
            "settings_upload_limit_kbps", "settings_download_limit_kbps",
            "settings_throttle_playback", "settings_throttle_playback_hint",
            "settings_server_transfer_save", "settings_transfer_saved",
            "settings_transfer_admin_only",
        )
        for (res in listOf("values", "values-en")) {
            val xml = read("src/main/res/$res/strings.xml")
            for (n in names) assertTrue("$res 缺 $n", xml.contains("name=\"$n\""))
        }
    }

    @Test
    fun settingsScreenStillWired() {
        val screen = android("ui/settings/SettingsScreen.kt")
        assertTrue(screen, screen.contains("class ServerTransferState"))
        assertTrue(screen, screen.contains("onSaveServerTransfer"))
        assertTrue(screen, screen.contains("canEditServerTransfer = state.canAdmin"))
        val card = android("ui/settings/SettingsTransferScreen.kt")
        assertTrue(card, card.contains("R.string.settings_server_transfer_title"))
        assertTrue(card, card.contains(".normalized()"))
        val repo = android("data/NasRepository.kt")
        assertTrue(repo, repo.contains("suspend fun settingsUpdate(fields: Map<String, Any>)"))
        val activity = android("ui/settings/PreferencesActivity.kt")
        assertTrue(activity, activity.contains("onSaveServerTransfer = { saveServerTransfer(it) }"))
        assertTrue(activity, activity.contains("repo.settingsUpdate("))
    }

    @Test
    fun serverContractMatchesWhenSourceAvailable() {
        val root = serverRoot()
        assumeTrue("只在仓库内运行(独立跑 Android 的 CI 跳过)", root != null)
        val config = read("${root!!.path}/config.go")
        for (tag in listOf(
            "maxUploads", "maxDownloads", "uploadLimitKBps", "downloadLimitKBps", "throttleDuringPlayback",
        )) assertTrue("config.go 缺 json:\"$tag\"", config.contains("json:\"$tag\""))

        val throttle = read("${root.path}/throttle.go")
        assertTrue("throttle.go 必须实现播放降速比例", throttle.contains("playbackThrottlePercent"))
        assertTrue("throttle.go 必须有不限速时的兜底带宽", throttle.contains("playbackFallbackBps"))

        val settings = read("${root.path}/settings.go")
        assertTrue(settings, settings.contains("\"throttleDuringPlayback\""))
        assertTrue(settings, settings.contains("1024 * 1024"))

        val upload = read("${root.path}/upload.go")
        assertTrue(upload, upload.contains("acquireTransfer") && upload.contains("wrapUpload"))
        val downloads = read("${root.path}/downloads.go")
        assertTrue(downloads, downloads.contains("acquireTransfer") && downloads.contains("wrapDownload"))
        val media = read("${root.path}/media.go")
        assertTrue("播放流必须计入播放活动", media.contains("playGauge.inc()") && media.contains("playGauge.dec()"))
    }
}
