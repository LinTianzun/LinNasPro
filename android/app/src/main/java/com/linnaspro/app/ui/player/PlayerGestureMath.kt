package com.linnaspro.app.ui.player

import kotlin.math.abs

/**
 * 播放器视频区手势的纯计算部分(C③ 从 `PlayerController.handleVideoTouch` 抽出)。
 *
 * 这里只做「坐标/差值 → 目标值」的换算,不持有 View/Player 状态,
 * 便于单测覆盖边界(音量上下限、亮度下限、进度钳制、模式判定)。
 * 手势回调本身仍留在控制器里,保证音量/亮度/进度的副作用顺序与原先一致。
 */

/** 竖屏时「上下滑动」不参与调节(左右滑动优先),返回 true 表示本次 MOVE 应被忽略。 */
internal fun portraitVerticalIgnored(dx: Float, dy: Float, landscape: Boolean): Boolean =
    !landscape && abs(dx) <= abs(dy) && abs(dy) > 24f

/**
 * 判定本次滑动进入哪种模式:`0` 未判定 / `1` 音量(右半屏)/ `2` 亮度(左半屏)/ `3` 水平拖动进度。
 * 仅在尚未判定时调用(v1.8.1 起左右滑动优先于上下滑动)。
 */
internal fun gestureModeFor(dx: Float, dy: Float, downX: Float, videoWidth: Int): Int {
    val half = videoWidth / 2f
    return when {
        abs(dx) > 12f && abs(dx) >= abs(dy) -> 3
        abs(dy) > 24f && abs(dy) > abs(dx) -> if (downX < half) 2 else 1
        else -> 0
    }
}

/** 音量目标值:向上滑(dy<0)增大,结果钳制在 0..max。 */
internal fun volumeTarget(start: Int, dy: Float, areaH: Float, max: Int, sens: Float): Int {
    val delta = (-dy / areaH.coerceAtLeast(1f) * max * sens).toInt()
    return (start + delta).coerceIn(0, max)
}

/** 亮度目标值:向上滑(dy<0)增大,结果钳制在 0.01..1。 */
internal fun brightnessTarget(start: Float, dy: Float, areaH: Float, sens: Float): Float {
    val delta = -dy / areaH.coerceAtLeast(1f) * sens
    return (start + delta).coerceIn(0.01f, 1f)
}

/** 水平拖动对应的目标播放位置(ms):松手前只预览,不动播放器。 */
internal fun seekTargetFor(startMs: Long, dx: Float, areaW: Float, total: Long): Long {
    val safeTotal = total.coerceAtLeast(1L)
    val deltaMs = (dx / areaW.coerceAtLeast(1f) * safeTotal).toLong()
    return (startMs + deltaMs).coerceIn(0L, safeTotal)
}

/** 水平拖动的提示文案:`→ 1:23  (+12 秒)` / `→ 0:40  (-5 秒)`。[deltaMs] 是未钳制的原始偏移,与旧实现一致。 */
internal fun seekHintFor(targetMs: Long, deltaMs: Long, timeText: String): String {
    val deltaSec = deltaMs / 1000
    val sign = if (deltaSec >= 0) "+" else ""
    return "→ $timeText  ($sign$deltaSec 秒)"
}
