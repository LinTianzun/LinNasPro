package com.linnaspro.app.ui.tabs

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 文件页「纯格式化」域 —— 从 [FileTabController] 拆出(行数预算)。
 *
 * 纯逻辑 / 无 UI:仅依赖入参与 JDK 格式化,不触碰控制器状态或视图,
 * 便于单测直接覆盖。
 */

/** 秒级时间戳 → MM-dd HH:mm,用于「继续观看」最后播放时间。 */
internal fun fmtRecentTime(sec: Long): String =
    if (sec <= 0) "-" else SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
        .format(Date(sec * 1000))

/** 秒 → mm:ss / h:mm:ss,用于「继续观看」进度。 */
internal fun fmtClock(sec: Double): String {
    val total = sec.toLong().coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%02d:%02d", m, s)
}
