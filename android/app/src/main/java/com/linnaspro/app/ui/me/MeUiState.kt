package com.linnaspro.app.ui.me

import com.linnaspro.app.DiskInfo
import com.linnaspro.app.Library

/** 「我的」页 profile 卡的展示数据。 */
data class MeProfile(
    val userName: String,
    /** 显示名优先于登录名;头像直链为空时回退首字母。 */
    val displayName: String = "",
    val avatarUrl: String = "",
    val roleAdmin: Boolean,
    val serverName: String,
    val serverVersion: String,
    val connected: Boolean,
    val usedText: String,
    val freeText: String,
    val totalText: String,
    val usedPercent: Int,
)

/** 存储卡里的一行存储库(容量来自 /api/disks,只读来自 /api/libs)。 */
data class MeDiskRow(
    val id: String,
    val name: String,
    val path: String,
    val freeMB: Long,
    val totalMB: Long,
    val readOnly: Boolean,
) {
    /** 已用占比(0..100);无容量信息时为 0。 */
    fun usedPercent(): Int {
        if (totalMB <= 0) return 0
        val used = (totalMB - freeMB).coerceAtLeast(0)
        return ((used * 100) / totalMB).toInt().coerceIn(0, 100)
    }
}

/** 把 disks 与 libs 关联成存储卡行(按磁盘顺序;只读/名称优先取存储库)。 */
fun meDiskRows(libs: List<Library>, disks: List<DiskInfo>): List<MeDiskRow> = disks.map { d ->
    val lib = libs.firstOrNull { it.id == d.id }
    MeDiskRow(
        id = d.id,
        name = lib?.name ?: d.name,
        path = lib?.path ?: d.path,
        freeMB = d.freeMB,
        totalMB = d.totalMB,
        readOnly = lib?.readOnly == true,
    )
}

/** 分组折叠键 = buildGroups 的下标(8 组,与权限无关)。 */
object MeGroupKeys {
    const val PERSONAL = 0
    const val SECURITY = 1
    const val STORAGE = 2
    const val ACCOUNT = 3
    const val APPEARANCE = 4
    const val TRANSFER = 5
    const val ABOUT = 6
    const val SYSTEM = 7

    val all: Set<Int> = setOf(0, 1, 2, 3, 4, 5, 6, 7)
}

/** 首次启动默认展开的组:个人 / 数据安全 / 关于。 */
fun defaultExpandedGroups(): Set<Int> =
    setOf(MeGroupKeys.PERSONAL, MeGroupKeys.SECURITY, MeGroupKeys.ABOUT)

/** 切换一个分组的展开状态。 */
fun toggleGroup(expanded: Set<Int>, key: Int): Set<Int> =
    if (key in expanded) expanded - key else expanded + key
