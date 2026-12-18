// media3 的 @UnstableApi 是 Java 的 @RequiresOptIn:编译期由下面的 @file:OptIn 约束,
// 而 lint 的 UnsafeOptInUsageError 只认 Java 注解,故在同一文件显式抑制,避免假错误。
@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")

package com.linnaspro.app

import androidx.media3.common.C
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks

/**
 * 外挂字幕的轨道选择/时间轴对齐(Android 播放器,Media3 1.4.1):
 *
 * 1. 时间轴对齐:字幕文件是整片绝对时间轴,转码流带 `t=<秒>` 时播放器时间轴从 0 开始;
 *    播放器从 0 起播,而转码流实际从 t 秒开始 → 给字幕 URL 追加 `shift=<秒>`,
 *    由服务端 /api/subtitle/content 把 cue 整体前移(见 server/subtitle.go applyVTTShift)。
 * 2. 轨道钉住:转码 mp4 里带内嵌 mov_text 字幕轨,与 SubtitleConfiguration 挂的外挂字幕
 *    同属文本轨,会竞争选择(C 轨可能被内嵌轨顶掉);外挂字幕激活时用
 *    TrackSelectionParameters 把文本轨选择钉在外挂字幕组上,关闭外挂字幕时清掉文本覆盖,
 *    内嵌字幕轨恢复默认自动选择。
 */

/** 外挂字幕轨的 Format.id:用于在 Tracks 里认出自挂载的那条字幕组。 */
internal const val EXTERNAL_SUBTITLE_TRACK_ID = "linnas-external-subtitle"

/** 解析媒体 URL 的转码起点 `t=<秒>`;没有、非法或 ≤0 时返回 0。 */
internal fun transcodeStartSeconds(mediaUrl: String): Long {
    val q = mediaUrl.substringAfter('?', "")
    if (q.isEmpty()) return 0
    for (pair in q.split('&')) {
        val i = pair.indexOf('=')
        if (i <= 0) continue
        if (pair.substring(0, i) != "t") continue
        return pair.substring(i + 1).toLongOrNull()?.coerceAtLeast(0) ?: 0
    }
    return 0
}

/**
 * 给字幕 URL 补上 `shift=<秒>`:
 * - 媒体 URL 不带 `t=`(直链/本地文件,时间轴从 0 开始)→ 原样返回;
 * - 字幕是本地 file://(无服务端平移能力)→ 原样返回;[mediaUrl] 不是 HTTP 无关紧要;
 * - 已有 `shift=` 不重复追加。
 */
internal fun shiftedSubtitleUrl(subUrl: String, mediaUrl: String): String {
    if (subUrl.isBlank()) return subUrl
    // file:// 本地字幕没有服务端平移能力;http(s) 与站内相对路径(/api/subtitle/content?... )都归服务端
    if (!subUrl.startsWith("http://") && !subUrl.startsWith("https://") && !subUrl.startsWith("/")) return subUrl
    val t = transcodeStartSeconds(mediaUrl)
    if (t <= 0) return subUrl
    if (SHIFT_PARAM.containsMatchIn(subUrl)) return subUrl
    return subUrl + (if (subUrl.contains('?')) "&" else "?") + "shift=" + t
}

private val SHIFT_PARAM = Regex("(?:[?&])shift=")

/** 在文本轨组里找外挂字幕组(Format.id == [EXTERNAL_SUBTITLE_TRACK_ID]);没有返回 null。 */
internal fun findExternalSubtitleGroup(tracks: Tracks): TrackGroup? =
    tracks.groups.firstOrNull { g ->
        g.type == C.TRACK_TYPE_TEXT && g.length > 0 && g.getTrackFormat(0).id == EXTERNAL_SUBTITLE_TRACK_ID
    }?.mediaTrackGroup

/**
 * 构造文本轨选择参数:[external] 非空时钉住外挂字幕组并屏蔽同类型的其它文本组(内嵌 mov_text);
 * null 时只清掉文本覆盖,其它类型(音轨)的覆盖保持不变。
 */
internal fun subtitleTrackSelection(
    base: TrackSelectionParameters,
    external: TrackGroup?,
): TrackSelectionParameters {
    val builder = base.buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT)
    if (external != null) builder.addOverride(TrackSelectionOverride(external, 0))
    return builder.build()
}

/** 当前参数里是否已经钉住 [external] 这一组的第一条轨道(用实例比较,重建 MediaItem 后需重新钉)。 */
internal fun isPinnedToExternal(base: TrackSelectionParameters, external: TrackGroup): Boolean {
    val text = base.overrides.values.filter { it.type == C.TRACK_TYPE_TEXT }
    return text.size == 1 &&
        text[0].mediaTrackGroup === external &&
        text[0].trackIndices.size == 1 &&
        text[0].trackIndices[0] == 0
}

/**
 * 把文本轨选择钉在当前挂载的外挂字幕组上;轨道组重建后由
 * [androidx.media3.exoplayer.ExoPlayer] 的 `onTracksChanged` 再次调用。
 * 外挂字幕组不在轨道列表里时只清掉文本覆盖,内嵌字幕轨按默认规则自行选择。
 */
internal fun PlayerController.pinExternalSubtitle(tracks: Tracks) {
    val p = player ?: return
    val external = findExternalSubtitleGroup(tracks)
    val base = p.trackSelectionParameters
    if (external == null) {
        if (base.overrides.values.any { it.type == C.TRACK_TYPE_TEXT }) {
            p.trackSelectionParameters = subtitleTrackSelection(base, null)
        }
    } else if (!isPinnedToExternal(base, external)) {
        p.trackSelectionParameters = subtitleTrackSelection(base, external)
    }
}
