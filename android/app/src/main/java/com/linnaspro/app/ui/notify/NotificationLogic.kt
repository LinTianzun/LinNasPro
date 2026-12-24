package com.linnaspro.app.ui.notify

/**
 * 通知中心(NotificationCenterActivity)的纯逻辑层:数据模型、筛选、排序、未读口径、
 * 深链路由映射与相对时间。这里不依赖任何 Android / Compose 类型,便于 JVM 单测。
 *
 * 与服务端 GET /api/notifications 的 notificationItem 字段一一对应:
 * id / type / level / title / detail / time / link / acked / active。
 */
data class NotifyItem(
    val id: String,
    val type: String = "",
    val level: String = "info",
    val title: String = "",
    val detail: String = "",
    val time: Long = 0L,
    val link: String = "",
    val acked: Boolean = false,
    val active: Boolean = true,
)

/** 顶部筛选胶囊:全部 / 未读 + 四个来源类型(磁盘 / 索引 / 备份 / 上传)。 */
enum class NotifyFilter { All, Unread, Disk, Index, Backup, Upload }

/** 胶囊展示顺序。 */
val notifyFilters: List<NotifyFilter> = listOf(
    NotifyFilter.All, NotifyFilter.Unread, NotifyFilter.Disk,
    NotifyFilter.Index, NotifyFilter.Backup, NotifyFilter.Upload,
)

/** 类型筛选对应的服务端 type 值;All / Unread 不对应单一类型,返回 null。 */
fun notifyFilterType(filter: NotifyFilter): String? = when (filter) {
    NotifyFilter.Disk -> "disk"
    NotifyFilter.Index -> "index"
    NotifyFilter.Backup -> "backup"
    NotifyFilter.Upload -> "upload"
    NotifyFilter.All, NotifyFilter.Unread -> null
}

/**
 * 未读口径与服务端 notificationUnread 保持一致:未 ack,且等级为 warn/error,或仍在活跃状态。
 */
fun notifyIsUnread(item: NotifyItem): Boolean {
    if (item.acked) return false
    return item.level == "warn" || item.level == "error" || item.active
}

/** 全量未读计数(与筛选无关,始终是「全部类型」的未读数)。 */
fun notifyUnreadCount(items: List<NotifyItem>): Int = items.count { notifyIsUnread(it) }

/** 单条是否通过筛选。 */
fun notifyMatches(item: NotifyItem, filter: NotifyFilter): Boolean = when (filter) {
    NotifyFilter.All -> true
    NotifyFilter.Unread -> notifyIsUnread(item)
    else -> item.type == notifyFilterType(filter)
}

/** 按筛选返回可见列表。 */
fun notifyFiltered(items: List<NotifyItem>, filter: NotifyFilter): List<NotifyItem> =
    items.filter { notifyMatches(it, filter) }

/**
 * 列表排序:活跃(active=true)优先,其次时间倒序,最后按 id 升序保证稳定。
 * 与服务端 buildNotifications 的口径一致,本地排序让「已恢复」沉到下面。
 */
fun notifySort(items: List<NotifyItem>): List<NotifyItem> = items.sortedWith(
    compareByDescending<NotifyItem> { it.active }
        .thenByDescending { it.time }
        .thenBy { it.id },
)

/** 深链目标:服务端 link 取值 → 本端页面。 */
enum class NotifyLinkTarget { None, Storage, Settings, Devices, Search, Browse }

/**
 * 把服务端的 link 归一化到已知目标;未知 / 空链接返回 None(调用方忽略跳转)。
 * 允许带查询串或尾部斜杠,例如 "/storage?tab=backup"。
 */
fun notifyLinkTarget(link: String): NotifyLinkTarget {
    val path = link.trim().substringBefore('?').substringBefore('#').trimEnd('/')
    return when (path) {
        "", "/" -> NotifyLinkTarget.None
        "/storage" -> NotifyLinkTarget.Storage
        "/settings" -> NotifyLinkTarget.Settings
        "/devices" -> NotifyLinkTarget.Devices
        "/search" -> NotifyLinkTarget.Search
        "/browse" -> NotifyLinkTarget.Browse
        else -> NotifyLinkTarget.None
    }
}

/** 相对时间单位;Old 表示超过一周,回退到绝对时间展示。 */
enum class NotifyRelUnit { Now, Minutes, Hours, Days, Old }

data class NotifyRelTime(val unit: NotifyRelUnit, val amount: Long)

/**
 * 计算从 [timeSec] 到 [nowSec] 的相对时间(秒级)。负值(时钟漂移)按「刚刚」处理。
 * 文案由 UI 层用字符串资源渲染,这里只给结构化结果,方便单测。
 */
fun notifyRelative(nowSec: Long, timeSec: Long): NotifyRelTime {
    if (timeSec <= 0L) return NotifyRelTime(NotifyRelUnit.Old, 0L)
    val diff = nowSec - timeSec
    return when {
        diff < 60L -> NotifyRelTime(NotifyRelUnit.Now, 0L)
        diff < 3600L -> NotifyRelTime(NotifyRelUnit.Minutes, diff / 60L)
        diff < 86_400L -> NotifyRelTime(NotifyRelUnit.Hours, diff / 3600L)
        diff < 7L * 86_400L -> NotifyRelTime(NotifyRelUnit.Days, diff / 86_400L)
        else -> NotifyRelTime(NotifyRelUnit.Old, 0L)
    }
}
