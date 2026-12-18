package com.linnaspro.app.architecture

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * PlayerController 瘦身守卫（第 3 批拆分后）。
 *
 * `PlayerController.kt` 已从 1700+ 行降到 1400 行出头：播放进度 / 转码 / 媒体准备拆到
 * `PlayerProgressTranscode.kt`，全屏 / 旋转 / 画面比例 / 画中画拆到 `PlayerWindowController.kt`。
 *
 * 这里只锁两件事：
 * 1. 主文件不许再长回去（第四批后已降到 1100 行出头，超过 1150 行说明又有整块逻辑塞回来了）；
 * 2. 拆出去的那两块必须还在，且仍挂在 `PlayerController` 上（防止有人「顺手」复制一份新实现）。
 */
class PlayerControllerSplitGuardTest {

    private fun root(): File? {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(6) {
            for (candidate in listOf("app/src/main", "android/app/src/main")) {
                val d = File(dir, candidate)
                if (File(d, "java").isDirectory) return File(d, "java/com/linnaspro/app")
            }
            dir = dir.parentFile ?: return null
        }
        return null
    }

    @Test
    fun 主文件不超过1500行且拆分文件仍在() {
        val root = root() ?: return
        val main = File(root, "PlayerController.kt")
        val lines = main.readLines().size
        assertTrue("PlayerController.kt 已 ${lines} 行，超过 1150 行请把整块逻辑拆到 PlayerProgressTranscode / PlayerWindowController / PlayerPlaylistFlow / PlayerMediaInfo", lines <= 1150)

        val progress = File(root, "PlayerProgressTranscode.kt").readText()
        for (fn in listOf("prepareMedia", "reloadTranscode", "seekToLogical", "saveProgressToServer")) {
            assertTrue("PlayerProgressTranscode.kt 必须保留 PlayerController.$fn", progress.contains("fun PlayerController.$fn("))
        }

        val window = File(root, "PlayerWindowController.kt").readText()
        for (fn in listOf("enterFullscreen", "exitFullscreen", "supportsPip", "enterPictureInPictureIfPossible", "onUserLeaveHintEnterPip")) {
            assertTrue("PlayerWindowController.kt 必须保留 PlayerController.$fn", window.contains("fun PlayerController.$fn("))
        }

        // 第三批：手势装配 / 亮度桥接 / 播放错误面板
        val gesture = File(root, "PlayerGestureAndError.kt").readText()
        for (fn in listOf("seekBy", "buildGestureController", "startLongPressSpeed", "endLongPressSpeed", "currentBrightness", "setBrightness", "showPlaybackError", "retryPlayback", "openExternalPlayer")) {
            assertTrue("PlayerGestureAndError.kt 必须保留 PlayerController.$fn", gesture.contains("fun PlayerController.$fn("))
        }
        assertFalse("手势块不得被复制回主文件", main.readText().contains("fun buildGestureController("))

        // 第四批：播放列表推进 / 媒体信息
        val playlistFlow = File(root, "PlayerPlaylistFlow.kt").readText()
        for (fn in listOf("loadListIndex", "findSubFor", "refreshEpisodes", "updateTitleWithIndex", "setupPlaylistButtons")) {
            assertTrue("PlayerPlaylistFlow.kt 必须保留 PlayerController.$fn", playlistFlow.contains("fun PlayerController.$fn("))
        }
        val mediaInfo = File(root, "PlayerMediaInfo.kt").readText()
        for (fn in listOf("loadIntro", "buildIntroText", "updateQualityLabel", "restoreSpeed", "cycleSpeed")) {
            assertTrue("PlayerMediaInfo.kt 必须保留 PlayerController.$fn", mediaInfo.contains("fun PlayerController.$fn("))
        }
        assertFalse("播放列表块不得被复制回主文件", main.readText().contains("fun PlayerController.loadListIndex("))
        assertFalse("媒体信息块不得被复制回主文件", main.readText().contains("fun PlayerController.loadIntro("))

        // 第五批：媒体装载域（媒体项 / 字幕 / 磁盘缓存 / 播放列表解析 / 播放策略纯函数）
        val mediaItem = File(root, "PlayerMediaItem.kt").readText()
        for (fn in listOf("updateProgress", "buildMediaItem", "applySubtitle")) {
            assertTrue("PlayerMediaItem.kt 必须保留 PlayerController.$fn", mediaItem.contains("fun PlayerController.$fn("))
        }
        assertTrue("PlayerMediaItem.kt 必须保留 parsePlaylist", mediaItem.contains("fun parsePlaylist("))
        assertTrue("PlayerMediaItem.kt 必须保留 VAULT_PREFIX", mediaItem.contains("const val VAULT_PREFIX"))
        assertTrue("PlayerMediaItem.kt 必须保留 VideoCacheStore", mediaItem.contains("object VideoCacheStore"))
        assertFalse("媒体装载块不得被复制回主文件", main.readText().contains("fun PlayerController.buildMediaItem("))
        assertFalse("媒体装载块不得被复制回主文件", main.readText().contains("fun PlayerController.applySubtitle("))
    }
}
