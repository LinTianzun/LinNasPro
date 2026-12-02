package com.linnaspro.app.ui.home

import com.linnaspro.app.data.Overview
import com.linnaspro.app.data.OverviewLib

/** 首页问候时段(按本地小时)。 */
enum class Greeting { Morning, Afternoon, Evening, Night }

/** 首页「库」行:容量 + 状态徽标。 */
data class HomeLibRow(
    val id: Long,
    val name: String,
    val usedPercent: Int,
    val readOnly: Boolean,
    val offline: Boolean,
)

/** 首页「继续观看」行。 */
data class HomeWatchRow(val vpath: String, val progressPercent: Int)

/** 首页「照片备份」行。 */
data class HomeBackupRow(val deviceName: String, val ok: Boolean, val hasFailure: Boolean)

/**
 * 首页状态:纯数据 + 纯 mapper,全部逻辑可单测。
 * UI 只负责资源化文案与布局,不在这里拼接中文字符串。
 */
data class HomeUiState(
    val greeting: Greeting = Greeting.Evening,
    val serverName: String = "",
    val serverVersion: String = "",
    val usedMB: Double = 0.0,
    val totalMB: Double = 0.0,
    val freeMB: Double = 0.0,
    val usedPercent: Int = 0,
    val warn: Boolean = false,
    val critical: Boolean = false,
    val indexedFiles: Long = 0,
    val activeTasks: Int = 0,
    val backupsOk: Int = 0,
    val backupsTotal: Int = 0,
    val libs: List<HomeLibRow> = emptyList(),
    val scanLine: String = "",
    val watch: List<HomeWatchRow> = emptyList(),
    val backups: List<HomeBackupRow> = emptyList(),
    val unreadAlerts: Int = 0,
    val hasTrash: Boolean = false,
    val shares: Int = 0,
    val devices: Int = 0,
) {
    val watchTop: List<HomeWatchRow> get() = watch.take(3)
    val libTop: List<HomeLibRow> get() = libs.take(3)
}

fun greetingFor(hour: Int): Greeting = when (hour) {
    in 5..10 -> Greeting.Morning
    in 11..17 -> Greeting.Afternoon
    in 18..22 -> Greeting.Evening
    else -> Greeting.Night
}

fun libRowOf(lib: OverviewLib): HomeLibRow = HomeLibRow(
    id = lib.id,
    name = lib.name,
    usedPercent = lib.usedPercent,
    readOnly = lib.readOnly,
    offline = lib.offline,
)

fun homeStateOf(
    overview: Overview,
    hour: Int,
    activeTasks: Int,
    backupsOk: Int,
    backupsTotal: Int,
    scanPercent: Int = -1,
    serverName: String = "",
): HomeUiState = HomeUiState(
    greeting = greetingFor(hour),
    serverName = serverName,
    serverVersion = overview.version,
    usedMB = (overview.totalMB - overview.freeMB).coerceAtLeast(0.0),
    totalMB = overview.totalMB,
    freeMB = overview.freeMB,
    usedPercent = overview.usedPercent,
    warn = overview.inWarn,
    critical = overview.inCritical,
    indexedFiles = overview.indexFiles,
    activeTasks = activeTasks,
    backupsOk = backupsOk,
    backupsTotal = backupsTotal,
    libs = overview.libs.map(::libRowOf),
    scanLine = if (overview.indexScanning && scanPercent in 0..100) "scan:$scanPercent" else "",
    unreadAlerts = overview.unreadAlerts,
    hasTrash = overview.trash > 0,
    shares = overview.shares,
    devices = overview.devices,
)

/** 继续观看行:按观看进度算百分比(0..100),未知时长按 0 处理。 */
fun watchRowsOf(items: List<Triple<String, Double, Double>>): List<HomeWatchRow> =
    items.filter { it.first.isNotBlank() }.map { (vpath, pos, dur) ->
        val pct = if (dur <= 0.0) 0 else ((pos / dur) * 100).toInt().coerceIn(0, 100)
        HomeWatchRow(vpath = vpath, progressPercent = pct)
    }

/** 备份行:设备状态来自服务端英文状态码(ok/fail/error),不在客户端做中文匹配。 */
fun backupRowsOf(devices: List<Pair<String, String>>): List<HomeBackupRow> =
    devices.map { (name, status) ->
        val s = status.lowercase()
        HomeBackupRow(
            deviceName = name,
            ok = s == "ok",
            hasFailure = s == "fail" || s == "error",
        )
    }

/** MB → 展示文本(「1.23 TB」/「456 GB」/「78 MB」);仅供 UI,单位不翻译。 */
fun sizeTextMB(mb: Double): String = when {
    mb >= 1024.0 * 1024.0 -> String.format(java.util.Locale.US, "%.2f TB", mb / 1024.0 / 1024.0)
    mb >= 1024.0 -> String.format(java.util.Locale.US, "%.1f GB", mb / 1024.0)
    else -> String.format(java.util.Locale.US, "%.0f MB", mb)
}
