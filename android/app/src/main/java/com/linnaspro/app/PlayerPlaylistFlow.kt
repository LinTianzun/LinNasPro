@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.linnaspro.app

import com.linnaspro.app.player.loadQualityProfiles
import com.linnaspro.app.player.resetQualityForPlayback
import com.linnaspro.app.ui.player.playerTitle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 播放列表 / 选集推进:从 PlayerController 拆出(C④)。
 *
 * 这一组函数负责「切到第 i 集」的全部副作用——标题、选集条、简介、字幕、
 * 每集独立续播位置,以及列表按钮的显隐;主控制器只保留播放内核与生命周期。
 * 全部以 PlayerController 扩展函数挂回,调用点不变。
 */

// ---------- 播放列表 ----------

internal fun PlayerController.setupPlaylistButtons() {
    // 上一集/下一集只在多集时出现(横屏中央控制行)
    uiState.showPrevNext = playlist.size > 1
    updateEpisodeButtonVisibility()
}

/** 切到播放列表第 i 集:本地缓存/转码/原流 + 服务端字幕 + 每集独立续播。 */
internal fun PlayerController.loadListIndex(i: Int) {
    if (i < 0 || i >= playlist.size) return
    val (vp, name) = playlist[i]
    playIdx = i
    playbackKey = vp
    playbackFallbacks = 0
    forceTranscode = false
    resetQualityForPlayback()
    // 切集后"播完本集"睡眠作废
    sleep.onEpisodeChanged()
    updateTitleWithIndex(name)
    refreshEpisodes()
    loadIntro()
    // B5:续播位置从内存缓存取,避免切集时主线程查库。
    val resume = PlaybackStore.positionCached(vp)
    host.scope.launch {
        val sub = withContext(Dispatchers.IO) { findSubFor(vp) }
        subTracks.clear()
        prepareMedia(vp, resume, sub)
        loadQualityProfiles()
        host.scope.launch {
            val remote = withContext(Dispatchers.IO) {
                runCatching { client.getPlayback(vp) }.getOrNull()
            }
            if (remote != null && remote.positionMs > resume) seekToLogical(remote.positionMs)
        }
        showControls()
    }
}

internal fun PlayerController.findSubFor(vp: String): String? {
    if (vp.startsWith(VAULT_PREFIX)) return null
    val tracks = try { client.subtitles(vp) } catch (_: Exception) { return null }
    if (tracks.isEmpty()) return null
    // 评审 P2:字幕开关 / 语言选择以前每集都回到默认,用户每集都要重选一次。
    val pref = uiPrefs.getString(PlayerController.PREF_SUBTITLE, "") ?: ""
    if (pref == "off") return null
    val pick = (if (pref.isNotBlank()) tracks.firstOrNull { subtitleKey(it) == pref } else null)
        ?: tracks.firstOrNull { it.lang.startsWith("zh") } ?: tracks.first()
    return try { client.absoluteUrl(pick.url) } catch (_: Exception) { null }
}

/** 字幕轨的稳定标识(语言 + 名称 + 标签),用于跨集记住用户的选择。 */
internal fun PlayerController.subtitleKey(t: SubtitleTrack): String = "${t.lang}|${t.name}|${t.label}"

internal fun PlayerController.updateTitleWithIndex(name: String) {
    // playIdx < 0(单文件、未定位到列表项)时不显示 n/N 前缀,避免出现「0/72」
    uiState.title = if (playIdx >= 0) playerTitle(name, playIdx, playlist.size) else name
    detailState.title = name
}

// ---------- 选集列表 ----------

internal fun PlayerController.refreshEpisodes() {
    // 列表与标题都由 Compose 渲染:只更新状态,滚动定位交给列表自己
    uiState.episodes = playlist
    uiState.episodeIndex = playIdx
}
