// media3 的 @UnstableApi 是 Java 的 @RequiresOptIn:编译期由下面的 @file:OptIn 约束,
// 而 lint 的 UnsafeOptInUsageError 只认 Java 注解,故在同一文件显式抑制,避免 50 条假错误。
@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")

package com.linnaspro.app

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import com.linnaspro.app.player.syncLiveVideoEffectsBeforePrepare
import org.json.JSONArray
import org.json.JSONObject

/**
 * 播放器「媒体装载」域 —— 从 [PlayerController] 拆出(第 2 批,行数预算)。
 *
 * 纯逻辑 / 无 UI:媒体项与字幕配置构建、播放列表 JSON 解析、磁盘缓存对象、
 * 以及播放策略纯函数(后台播放 / 画中画关闭)。仅依赖参数与 [PlayerController] 的
 * internal 状态,不触碰视图或回调。
 */

/**
 * 播放器磁盘缓存(512MB):复用已缓冲片段,局域网切集/回退少走网络。
 * 原为 PlayerActivity 顶层私有对象,随 C1a 抽取迁至控制器侧(行为 1:1)。
 */
internal object VideoCacheStore {
    private const val MAX_BYTES = 512L * 1024 * 1024

    @Volatile
    private var cache: androidx.media3.datasource.cache.SimpleCache? = null

    @Synchronized
    fun get(context: android.content.Context): androidx.media3.datasource.cache.SimpleCache {
        cache?.let { return it }
        val dir = java.io.File(context.cacheDir, "media_cache")
        val c = androidx.media3.datasource.cache.SimpleCache(
            dir,
            androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor(MAX_BYTES),
            androidx.media3.database.StandaloneDatabaseProvider(context),
        )
        cache = c
        return c
    }

    fun keyFactory(): androidx.media3.datasource.cache.CacheKeyFactory =
        androidx.media3.datasource.cache.CacheKeyFactory { spec ->
            // 同一 URL 但带不同 ?t=(转码起点)必须视为不同条目,否则转码跳转会串片。
            spec.uri.toString()
        }
}

/**
 * 解析 EXTRA_PLAYLIST JSON:[{"name":..,"vpath":..}]。
 * 纯逻辑放顶层(internal):单测直接覆盖,历史上「坏 JSON 崩播放页」
 * 就出在这里,实例方法测不到。
 */
internal fun parsePlaylist(json: String?): List<Pair<String, String>> {
    if (json.isNullOrBlank() || json == "[]") return emptyList()
    return try {
        val arr = JSONArray(json)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            // vpath 必须是非空字符串:null / 空白 / 缺键一律跳过,
            // 不能把 "null" 字面量当成路径混进播放列表。
            val raw = o.opt("vpath")
            val vp = if (raw == null || raw == JSONObject.NULL) "" else raw.toString()
            if (vp.isBlank()) null else vp to o.optString("name", vp)
        }
    } catch (_: Exception) { emptyList() }
}

/** 保险箱条目的播放键前缀:后面拼保险箱内相对路径(不含会话串,可安全持久化)。 */
internal const val VAULT_PREFIX = "vault:"

/**
 * isVaultVpath 判断播放地址是不是保险箱虚拟键(播放器统一用 `vault:<相对路径>`
 * 作为选集 / 进度的键,与普通文件的 `/libN/...` 区分)。
 */
internal fun isVaultVpath(vpath: String): Boolean = vpath.startsWith(VAULT_PREFIX)

/** 小窗被关掉(而非还原为全屏)后是否该停播:不在小窗、页面不再前台、且没有正在结束。 */
internal fun shouldPauseAfterPipDismiss(inPip: Boolean, pageResumed: Boolean, finishing: Boolean): Boolean =
    !inPip && !pageResumed && !finishing

/** 切后台时是否保持播放:仅当「后台播放」开启、播放器仍要播、且不在画中画时。 */
internal fun bgShouldKeepPlaying(bgAudio: Boolean, inPip: Boolean, playWhenReady: Boolean): Boolean =
    bgAudio && !inPip && playWhenReady

internal fun PlayerController.updateProgress() {
    val p = player ?: return
    val dur = logicalDuration()
    val pos = logicalPosition()
    uiState.positionMs = pos
    uiState.durationMs = dur
    // 竖屏详情区的进度条同样读状态;拖动期间不覆盖,免得指针被拉回
    detailState.positionMs = pos
    detailState.durationMs = dur
}

internal fun PlayerController.buildMediaItem(url: String, sub: String?): MediaItem {
    // task-30:换片/重试时记录首帧起点;换字幕走 applySubtitle 会临时抑制,避免误记。
    if (!suppressFirstFrameStart) {
        firstFrameStartUptime = SystemClock.uptimeMillis()
        firstFrameKind = playbackKindOf(url)
    }
    val builder = MediaItem.Builder().setUri(url)
    sub?.let {
        try {
            // 整片绝对时间轴的字幕:转码流从 t 秒起播(播放器时间轴从 0 开始)时,
            // 给字幕 URL 带 shift=<秒> 让服务端把 cue 前移;切档/换位置重建 MediaItem 时按新 URL 重算。
            val subUrl = shiftedSubtitleUrl(it, url)
            builder.setSubtitleConfigurations(
                listOf(
                    MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(subUrl))
                        // 侧载字幕轨用固定 Format.id,onTracksChanged 据此认出来并钉住轨道选择
                        .setId(EXTERNAL_SUBTITLE_TRACK_ID)
                        // 服务端 /api/subtitle/content 统一输出 WebVTT;file:// 本地字幕按扩展名判断
                        .setMimeType(
                            if (subUrl.startsWith("file:")) when (subUrl.substringAfterLast('.', "").lowercase()) {
                                "vtt" -> "text/vtt"
                                "ass", "ssa" -> "text/x-ssa"
                                else -> "application/x-subrip"
                            } else "text/vtt"
                        )
                        .setLanguage("zh")
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                        .build()
                )
            )
        } catch (_: Exception) { }
    }
    return builder.build()
}

internal fun PlayerController.applySubtitle(sub: String?) {
    val p = player ?: return
    currentSubtitleUrl = sub
    val pos = p.currentPosition.coerceAtLeast(0)
    // 评审 P1:prepare() 之后 isPlaying 恒为 false,以前直接读它会让「换字幕」把正在播的视频暂停。
    // 必须先记住播放意图,再重建 MediaItem。
    val wasPlaying = p.isPlaying
    suppressFirstFrameStart = true
    // 同播放器换字幕会重建 MediaItem,但本地滤镜效果在渲染器上保持不变;这里只同步暗角/取消在途回调。
    syncLiveVideoEffectsBeforePrepare()
    p.setMediaItem(buildMediaItem(currentMediaUrl, sub), pos)
    suppressFirstFrameStart = false
    p.prepare()
    p.playWhenReady = wasPlaying
}
