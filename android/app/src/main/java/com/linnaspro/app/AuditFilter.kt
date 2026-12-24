package com.linnaspro.app

/** 操作日志筛选项(与 Web 端「状态 / 时间 / 关键词 / 排序」过滤口径一致)。 */
internal enum class AuditStatusFilter { All, Fail, Login, File, Admin }

internal enum class AuditTimeRange { All, Today, Week }

internal enum class AuditSort { Latest, Earliest }

internal data class AuditFilterState(
    val status: AuditStatusFilter = AuditStatusFilter.All,
    val time: AuditTimeRange = AuditTimeRange.All,
    val query: String = "",
    val sort: AuditSort = AuditSort.Latest,
)

private val AUDIT_FILE_PATHS = listOf("/upload", "/delete", "/mkdir", "/rename", "/move", "/copy", "/zip", "/trash")
private val AUDIT_ADMIN_PATHS = listOf("/users", "/settings", "/autostart", "/devices", "/libs", "/organize", "/patrol")

internal fun auditMatches(
    e: AuditEntry,
    filter: AuditFilterState,
    nowSec: Long,
    todayStartSec: Long,
    loginWord: String,
): Boolean {
    val statusOk = when (filter.status) {
        AuditStatusFilter.All -> true
        AuditStatusFilter.Fail -> e.status >= 400
        AuditStatusFilter.Login -> e.path.contains("/auth/") ||
            (loginWord.isNotBlank() && e.action.contains(loginWord)) ||
            e.action.contains("login", ignoreCase = true)
        AuditStatusFilter.File -> AUDIT_FILE_PATHS.any { e.path.contains(it) }
        AuditStatusFilter.Admin -> AUDIT_ADMIN_PATHS.any { e.path.contains(it) }
    }
    if (!statusOk) return false
    val timeOk = when (filter.time) {
        AuditTimeRange.All -> true
        AuditTimeRange.Today -> e.time >= todayStartSec
        AuditTimeRange.Week -> e.time >= nowSec - 7L * 24 * 3600
    }
    if (!timeOk) return false
    val kw = filter.query.trim().lowercase()
    if (kw.isEmpty()) return true
    val haystack = listOf(e.user, e.ip, e.action, e.method, e.path, e.target, e.status.toString())
        .joinToString(" ").lowercase()
    return haystack.contains(kw)
}

internal fun auditFiltered(
    list: List<AuditEntry>,
    filter: AuditFilterState,
    nowSec: Long,
    todayStartSec: Long,
    loginWord: String,
): List<AuditEntry> {
    val matched = list.filter { auditMatches(it, filter, nowSec, todayStartSec, loginWord) }
    return if (filter.sort == AuditSort.Earliest) {
        matched.sortedWith(compareBy<AuditEntry> { it.time })
    } else {
        matched.sortedWith(compareByDescending<AuditEntry> { it.time })
    }
}

/** 本地时区「今天 00:00」的秒级时间戳,供时间筛选与单测复用。 */
internal fun auditTodayStartSec(nowMs: Long, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Long {
    val cal = java.util.Calendar.getInstance(zone)
    cal.timeInMillis = nowMs
    cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
    cal.set(java.util.Calendar.MINUTE, 0)
    cal.set(java.util.Calendar.SECOND, 0)
    cal.set(java.util.Calendar.MILLISECOND, 0)
    return cal.timeInMillis / 1000
}