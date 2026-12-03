package com.linnaspro.app.ui.home

import com.linnaspro.app.data.Overview
import com.linnaspro.app.data.OverviewLib
import com.linnaspro.app.data.ServerTask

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

/** 首页「传输中心」任务行(服务端任务中心 /api/tasks 的活动任务)。 */
data class HomeTaskRow(
    val id: String,
    val title: String,
    val percent: Int,
    val kind: String,
    val meta: String,
)

/**
 * 把服务端任务映射成首页任务行:只取活动任务、最多 3 条。
 * 标签由调用方传入(资源化),保持本文件纯 Kotlin 可单测。
 */
fun homeTaskRowsFrom(
    tasks: List<ServerTask>,
    kindLabel: (String) -> String,
    stateLabel: (String) -> String,
    speed: (Long) -> String,
): List<HomeTaskRow> = tasks.filter { it.isActive }.take(3).map { t ->
    val pct = (t.progress * 100f).toInt().coerceIn(0, 100)
    val parts = buildList {
        kindLabel(t.kind).takeIf { it.isNotBlank() }?.let { add(it) }
        if (t.speedBps > 0L) add(speed(t.speedBps))
        (t.error.ifBlank { stateLabel(t.state) }).takeIf { it.isNotBlank() }?.let { add(it) }
    }
    HomeTaskRow(
        id = t.id,
        title = t.title.ifBlank { t.kind },
        percent = pct,
        kind = t.kind,
        meta = parts.joinToString(" · "),
    )
}

/** 首页「继续观看」行。 */
data class HomeWatchRow(
    val vpath: String,
    val progressPercent: Int,
    /** 已看秒数/总秒数(0 表示未知),用于首页点击后直接续播。 */
    val positionSec: Int = 0,
    val durationSec: Int = 0,
)

/** 首页「照片备份」行(count = 该设备已备份张数,0 表示未知)。 */
data class HomeBackupRow(
    val deviceName: String,
    val ok: Boolean,
    val hasFailure: Boolean,
    val count: Int = 0,
)

/**
 * 首页状态:纯数据 + 纯 mapper,全部逻辑可单测。
 * UI 只负责资源化文案与布局,不在这里拼接中文字符串。
 */
/**
 * 首页「最近文件」一行:来自本机最近打开记录([com.linnaspro.app.FavoritesStore])。
 * [kind] 只用于选图标/底色:folder / video / image / audio / other。
 */
data class HomeRecentRow(
    val name: String,
    val sub: String,
    val kind: String,
)

/** 取最近 3 条;目录单独归类,文件按扩展名分组。 */
fun homeRecentRowsFrom(refs: List<com.linnaspro.app.FavoritesStore.Ref>): List<HomeRecentRow> =
    refs.take(3).map { r ->
        val ext = com.linnaspro.app.FileKinds.extOf(r.name)
        val kind = when {
            r.isDir -> "folder"
            ext in com.linnaspro.app.FileKinds.VIDEO -> "video"
            ext in com.linnaspro.app.FileKinds.IMAGE -> "image"
            ext in com.linnaspro.app.FileKinds.AUDIO -> "audio"
            else -> "other"
        }
        HomeRecentRow(name = r.name, sub = if (r.isDir) "" else ext.uppercase(), kind = kind)
    }

data class HomeUiState(
    val greeting: Greeting = Greeting.Evening,
    /** 问候文案资源(由 greeting 推导,UI 直接 stringResource)。 */
    val greetingRes: Int = com.linnaspro.app.R.string.home_greeting_evening,
    /** 当前登录用户名(用于「下午好,林」);空串表示未登录/未知。 */
    val userName: String = "",
    /** 是否管理员(状态卡右上角角色 chip)。 */
    val roleAdmin: Boolean = false,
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
    /** 传输中心任务行(真实服务端任务,空表示无活动任务)。 */
    val tasks: List<HomeTaskRow> = emptyList(),
    /** 最近打开的文件/文件夹(首页「最近文件」),最多 3 条。 */
    val recent: List<HomeRecentRow> = emptyList(),
    val watch: List<HomeWatchRow> = emptyList(),
    val backups: List<HomeBackupRow> = emptyList(),
    /** 除本机外还有几台设备在做照片备份(0 表示无需提示)。 */
    val backupOthers: Int = 0,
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
        HomeWatchRow(
            vpath = vpath,
            progressPercent = pct,
            positionSec = pos.toInt().coerceAtLeast(0),
            durationSec = dur.toInt().coerceAtLeast(0),
        )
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

/** 问候枚举 → 文案资源。 */
fun greetingResOf(g: Greeting): Int = when (g) {
    Greeting.Morning -> com.linnaspro.app.R.string.home_greeting_morning
    Greeting.Afternoon -> com.linnaspro.app.R.string.home_greeting_afternoon
    Greeting.Evening -> com.linnaspro.app.R.string.home_greeting_evening
    Greeting.Night -> com.linnaspro.app.R.string.home_greeting_night
}

/**
 * 单台设备的备份行:失败张数 > 0 或结果为 fail/error 时为异常。
 */
fun backupRowOf(d: com.linnaspro.app.BackupDevice): HomeBackupRow {
    val failed = d.failed > 0 || d.result.lowercase() in setOf("fail", "error")
    return HomeBackupRow(
        deviceName = d.name,
        ok = !failed,
        hasFailure = failed,
        count = d.uploaded,
    )
}

/**
 * 首页备份行(真实设备):失败张数 > 0 或结果为 fail/error 时为异常。
 * 与 [backupRowsOf] 并存——后者供 overview 的简单设备对使用。
 */
fun backupRowsFromDevices(devices: List<com.linnaspro.app.BackupDevice>): List<HomeBackupRow> =
    devices.map(::backupRowOf)

/**
 * 首页「照片备份」汇总:只给本机一行 + 其余设备台数。
 * [okCount]/[total] 按「同名合并」后的设备统计,不会被卸载重装产生的重复记录撑大。
 */
data class HomeBackupSummary(
    val self: HomeBackupRow? = null,
    val others: Int = 0,
    val okCount: Int = 0,
    val total: Int = 0,
)

/**
 * 设备列表按设备 ID 去重:同一个 ID 只保留最近一次上报(时间取 [com.linnaspro.app.BackupDevice.ranAt])。
 *
 * 服务端按「账号 + 设备 ID」归档备份记录,正常不会重复;但改名、卸载重装、跨账号合并等边界
 * 情况下客户端仍可能拿到同 ID 多条(时间戳不同)。首页只做展示统计,先做一层兜底去重,
 * 避免「另有 N 台」把同一台设备算两次。[com.linnaspro.app.BackupDevice.id] 为空的记录不参与去重,保持原顺序。
 */
fun dedupeDevicesById(
    devices: List<com.linnaspro.app.BackupDevice>,
): List<com.linnaspro.app.BackupDevice> {
    if (devices.size < 2) return devices
    val byId = LinkedHashMap<String, com.linnaspro.app.BackupDevice>()
    devices.forEachIndexed { index, d ->
        val key = d.id.trim().ifEmpty { "#$index" }
        val prev = byId[key]
        if (prev == null || d.ranAt > prev.ranAt) byId[key] = d
    }
    return byId.values.toList()
}

/**
 * 设备列表 → 首页备份汇总。
 *
 * 首页只需要「本机这一台」:服务端按 X-Device-Id 归并备份记录,而卸载重装后 ANDROID_ID
 * 会变、同一台手机在列表里出现新旧两条(设备名相同);另外同一设备也可能因为改名/重装
 * 留下同 ID 多条。因此先按设备 ID 去重(只留最近一次),再定位本机记录(优先设备 ID,
 * 其次同名,最后退到最近一次备份),然后把同名记录并进本机,其余设备只计数。
 */
fun backupSummaryOf(
    devices: List<com.linnaspro.app.BackupDevice>,
    selfId: String,
    selfName: String,
): HomeBackupSummary {
    val unique = dedupeDevicesById(devices)
    if (unique.isEmpty()) return HomeBackupSummary()
    val self = unique.firstOrNull { selfId.isNotBlank() && it.id == selfId }
        ?: unique
            .filter { selfName.isNotBlank() && it.name.trim().equals(selfName.trim(), ignoreCase = true) }
            .maxByOrNull { it.ranAt }
        ?: unique.maxByOrNull { it.ranAt }
    val selfKey = self?.name?.trim()?.lowercase().orEmpty()
    val others = unique
        .filterNot { it === self }
        .filterNot { selfKey.isNotEmpty() && it.name.trim().lowercase() == selfKey }
        .groupBy { it.name.trim().lowercase().ifEmpty { it.id } }
        .values
        .map { group -> group.maxByOrNull { it.ranAt }!! }
    val merged = listOfNotNull(self) + others
    val rows = merged.map(::backupRowOf)
    return HomeBackupSummary(
        self = self?.let(::backupRowOf),
        others = others.size,
        okCount = rows.count { it.ok && !it.hasFailure },
        total = rows.size,
    )
}

/** MB → 展示文本(「1.23 TB」/「456 GB」/「78 MB」);仅供 UI,单位不翻译。 */
fun sizeTextMB(mb: Double): String = when {
    mb >= 1024.0 * 1024.0 -> String.format(java.util.Locale.US, "%.2f TB", mb / 1024.0 / 1024.0)
    mb >= 1024.0 -> String.format(java.util.Locale.US, "%.1f GB", mb / 1024.0)
    else -> String.format(java.util.Locale.US, "%.0f MB", mb)
}

/** 「不在媒体库展示」判定:libs 中任一条目的 mediaHide 前缀命中 vpath 即视为隐藏(大小写不敏感)。 */
fun isMediaHidden(libs: List<com.linnaspro.app.Library>, vpath: String): Boolean {
    val vp = vpath.replace('\\', '/').trimEnd('/').lowercase()
    if (vp.isEmpty()) return false
    for (lib in libs) {
        for (rel in lib.mediaHide) {
            val r = rel.replace('\\', '/').trimEnd('/').lowercase()
            if (r.isEmpty()) continue
            val prefix = ("/" + lib.id + "/" + r).lowercase()
            if (vp == prefix || vp.startsWith(prefix + "/")) return true
        }
    }
    return false
}
