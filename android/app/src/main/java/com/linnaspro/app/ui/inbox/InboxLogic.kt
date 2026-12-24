package com.linnaspro.app.ui.inbox

import android.content.res.Resources
import com.linnaspro.app.InboxPendingFile
import com.linnaspro.app.R
import kotlin.math.floor
import kotlin.math.round

/**
 * 上传收集箱的纯逻辑:体积格式化、有效期剩余文案、扩展名解析、全选可见行、表单数值校验。
 *
 * 这里不碰网络与状态,只做可单测的转换;界面在 `InboxScreen.kt` / `InboxPendingScreen.kt`,
 * 数据访问与动作在 `InboxActivity.kt` 等根包文件里。
 */

/** 有效期的结构化展示结果。 */
internal data class InboxExpiry(
    /** true 表示永久有效(expiresAt <= 0)。 */
    val forever: Boolean,
    /** true 表示已过期。 */
    val expired: Boolean,
    val days: Long,
    val hours: Long,
    val minutes: Long,
)

/** 计算有效期剩余,返回结构化值,便于直接断言。 */
internal fun inboxExpiry(expiresAt: Long, nowSec: Long): InboxExpiry {
    if (expiresAt <= 0L) return InboxExpiry(forever = true, expired = false, days = 0, hours = 0, minutes = 0)
    val left = expiresAt - nowSec
    if (left <= 0L) return InboxExpiry(forever = false, expired = true, days = 0, hours = 0, minutes = 0)
    return InboxExpiry(
        forever = false,
        expired = false,
        days = left / 86400L,
        hours = (left % 86400L) / 3600L,
        minutes = (left % 3600L) / 60L,
    )
}

/** 有效期剩余文案(本地化)。 */
internal fun inboxExpiryText(expiresAt: Long, nowSec: Long, res: Resources): String {
    val e = inboxExpiry(expiresAt, nowSec)
    if (e.forever) return res.getString(R.string.inbox_forever)
    if (e.expired) return res.getString(R.string.inbox_expired)
    val duration = when {
        e.days > 0L -> res.getString(R.string.inbox_dur_dh, e.days, e.hours)
        e.hours > 0L -> res.getString(R.string.inbox_dur_hm, e.hours, e.minutes)
        else -> res.getString(R.string.inbox_dur_m, if (e.minutes > 0L) e.minutes else 1L)
    }
    return res.getString(R.string.inbox_expires_in, duration)
}

/** 人类可读体积,单位 B/KB/MB/GB,最多一位小数。 */
internal fun inboxSizeText(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return trimUnit(kb) + " KB"
    val mb = kb / 1024.0
    if (mb < 1024.0) return trimUnit(mb) + " MB"
    return trimUnit(mb / 1024.0) + " GB"
}

private fun trimUnit(value: Double): String {
    val r = round(value * 10.0) / 10.0
    return if (r == floor(r)) r.toLong().toString() else r.toString()
}

/** 待审核文件总体积。 */
internal fun inboxPendingBytes(files: List<InboxPendingFile>): Long = files.sumOf { it.size }

/** 解析逗号 / 分号 / 空白分隔的扩展名列表:去空白、去前导点、转小写、去重。 */
internal fun inboxParseExts(raw: String): List<String> {
    if (raw.isBlank()) return emptyList()
    return raw.split(',', '，', ';', '；', ' ', '\n', '\t')
        .map { it.trim().trimStart('.').lowercase() }
        .filter { it.isNotEmpty() }
        .distinct()
}

/** 新建表单的数值校验结果。 */
internal enum class InboxCreateError { None, Expires, MaxFiles, MaxFileMb }

internal fun inboxValidateCreate(expiresHours: Int?, maxFiles: Int?, maxFileMb: Int?): InboxCreateError {
    if (expiresHours == null || expiresHours !in 1..8760) return InboxCreateError.Expires
    if (maxFiles == null || maxFiles !in 1..200) return InboxCreateError.MaxFiles
    if (maxFileMb == null || maxFileMb !in 1..10240) return InboxCreateError.MaxFileMb
    return InboxCreateError.None
}

/** 扩展名归类(用于文件图标与配色)。 */
internal fun inboxKindOf(ext: String): String {
    return when (ext.lowercase().trimStart('.')) {
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "heic", "avif", "tif", "tiff" -> "image"
        "mp4", "mov", "mkv", "avi", "webm", "m4v", "flv", "wmv", "ts", "3gp" -> "video"
        "mp3", "wav", "flac", "aac", "m4a", "ogg", "opus", "wma" -> "audio"
        "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "csv", "rtf", "epub", "odt" -> "doc"
        "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso" -> "archive"
        else -> "other"
    }
}

/** 收件时间展示:今天 / 昨天 / MM-DD HH:mm / YYYY-MM-DD。 */
internal fun inboxReviewTime(tsSec: Long, nowSec: Long, res: Resources): String {
    if (tsSec <= 0L) return "—"
    val d = java.util.Date(tsSec * 1000L)
    val now = java.util.Date(nowSec * 1000L)
    val cal = java.util.Calendar.getInstance()
    cal.time = now
    cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
    cal.set(java.util.Calendar.MINUTE, 0)
    cal.set(java.util.Calendar.SECOND, 0)
    cal.set(java.util.Calendar.MILLISECOND, 0)
    val dayStart = cal.timeInMillis / 1000L
    return when {
        tsSec >= dayStart -> res.getString(R.string.inbox_time_today, inboxClock(d))
        tsSec >= dayStart - 86400L -> res.getString(R.string.inbox_time_yesterday, inboxClock(d))
        else -> java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(d)
    }
}

private fun inboxClock(d: java.util.Date): String =
    java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(d)

/** 全选仅作用于可见行:可见行已全选则从选中集移除这些行,否则把这些行加入选中集。 */
internal fun inboxToggleAllVisible(visible: List<String>, selected: Set<String>): Set<String> {
    if (visible.isEmpty()) return selected
    val allSelected = visible.all { it in selected }
    return if (allSelected) selected - visible.toSet() else selected + visible
}
