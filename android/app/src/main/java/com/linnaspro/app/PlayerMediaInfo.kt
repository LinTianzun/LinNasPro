@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.linnaspro.app

import com.linnaspro.app.ui.player.formatClock
import com.linnaspro.app.ui.player.nextCycleSpeed
import com.linnaspro.app.ui.player.playerTitle
import com.linnaspro.app.ui.player.speedLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 播放页的「媒体信息」:简介 / 清晰度标签 / 文件大小 / 倍速设置(C⑤)。
 *
 * 这些都是围绕「当前这一集是什么、多大、放多快」的展示与偏好,与播放内核无关,
 * 拆出来让主控制器只剩播放与生命周期。全部以 PlayerController 扩展函数挂回。
 */

// ---------- 简介 ----------

internal fun PlayerController.loadIntro() {
    if (introLoading) return
    if (playbackKey.startsWith(VAULT_PREFIX)) {
        detailState.intro = ""
        updateQualityLabel(null)
        return
    }
    introLoading = true
    host.scope.launch {
        val info = withContext(Dispatchers.IO) {
            try { client.info(playbackKey) } catch (_: Exception) { null }
        }
        introLoading = false
        detailState.intro = buildIntroText(info)
        // 横屏左下角清晰度标签(用 /api/info 的分辨率估算)
        updateQualityLabel(info)
    }
}

/** 用视频分辨率估算清晰度标签(4K/1080P/720P…),拿不到就显示"自动"。 */
internal fun PlayerController.updateQualityLabel(info: FileInfo?) {
    // 已选定画质档位时,底栏显示档位名(由 applyQualitySelection 写入),不再用源分辨率覆盖。
    if (uiState.qualityProfileId.isNotBlank()) return
    val h = info?.height ?: 0
    uiState.quality = when {
        h >= 2000 -> "4K"
        h >= 1000 -> "1080P"
        h >= 700 -> "720P"
        h > 0 -> "${h}P"
        else -> "自动"
    }
}

internal fun PlayerController.buildIntroText(info: FileInfo?): String {
    val lines = mutableListOf<String>()
    lines.add("路径：${(info?.path ?: "").ifBlank { playbackKey }}")
    val size = if (info != null && info.size > 0) info.size else introSizeFallback()
    lines.add("大小：${if (size > 0) fmtSize(size) else "未知"}")
    if (info != null && info.width > 0 && info.height > 0) {
        lines.add("分辨率：${info.width}×${info.height}")
    }
    if (info != null && info.duration > 0) {
        lines.add("时长：${formatClock((info.duration * 1000).toLong())}")
    }
    if (!info?.videoCodec.isNullOrBlank()) {
        val audio = info.audioCodec
        lines.add("编码：${info.videoCodec}${if (audio.isNotBlank()) " / $audio" else ""}")
    }
    lines.add("服务器：${serverLabel()}")
    return lines.joinToString("\n")
}

/** /api/info 失败时用离线登记表里的大小兜底。 */
internal fun PlayerController.introSizeFallback(): Long = OfflineStore.cachedSize(playbackKey)

internal fun PlayerController.serverLabel(): String {
    val base = ServerConfig.baseUrl.trim()
    return base.ifBlank { "未连接" }
}

/** A-17:体积文案只有一份实现 —— 见 [FileFormat.size]。 */
internal fun PlayerController.fmtSize(bytes: Long): String = FileFormat.size(bytes)

internal fun PlayerController.updateSpeedButton() {
    uiState.speed = speedLabel(speeds[speedIdx])
}

/** 倍速持久化:面板选中与顶栏循环都写入 player_speed,下次进播放页恢复。 */
internal fun PlayerController.persistSpeed(speed: Float) {
    uiPrefs.edit().putFloat(PlayerController.PREF_SPEED, speed).apply()
}

/** 恢复倍速(默认 1.0x;面板可选 0.5~2.0,非法值回退 1.0x)并立即应用到播放器。 */
internal fun PlayerController.restoreSpeed() {
    val saved = uiPrefs.getFloat(PlayerController.PREF_SPEED, 1f)
    val idx = speeds.indexOfFirst { kotlin.math.abs(it - saved) < 0.001f }
    speedIdx = if (idx >= 0) idx else speeds.indexOf(1f).coerceAtLeast(0)
    player?.setPlaybackSpeed(speeds[speedIdx])
    updateSpeedButton()
}

/** 顶栏「当前倍速」chip:1.0 → 1.25 → 1.5 → 2.0 → 1.0(循环外的倍速回到 1.0)。 */
internal fun PlayerController.cycleSpeed() {
    val p = player ?: return
    val next = nextCycleSpeed(p.playbackParameters.speed)
    val idx = speeds.indexOfFirst { kotlin.math.abs(it - next) < 0.001f }
    if (idx >= 0) speedIdx = idx
    p.setPlaybackSpeed(next)
    persistSpeed(next)
    updateSpeedButton()
    toast(activity.getString(R.string.player_speed_toast, speedLabel(next)))
}
