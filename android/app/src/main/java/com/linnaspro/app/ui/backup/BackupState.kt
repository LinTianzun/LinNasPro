package com.linnaspro.app.ui.backup

import com.linnaspro.app.data.ServerBackupStatus

/** 服务端异地备份的六态(UI 只认这六种,避免散落字符串判断)。 */
enum class ServerBackupHealth {
    /** 没有状态数据(离线/无权限/请求失败)。 */
    Offline,

    /** 服务端备份开关未开。 */
    Disabled,

    /** 已开但没填目标目录。 */
    Unconfigured,

    /** 正在运行。 */
    Running,

    /** 上次成功且未过期。 */
    Ok,

    /** 上次失败。 */
    Failed,

    /** 成功过但已过期(stale)。 */
    Stale,
}

/**
 * 状态映射:优先使用服务端 health 字段,并处理客户端侧的补充语义。
 *
 * 规则:running 优先于 health(服务端 health 在运行中仍可能是上次结果);
 * 未知 health 文本回落 Ok 以保证只读展示不出错。
 */
fun serverBackupHealthOf(status: ServerBackupStatus?): ServerBackupHealth {
    if (status == null) return ServerBackupHealth.Offline
    if (status.running) return ServerBackupHealth.Running
    return when (status.health) {
        "disabled" -> ServerBackupHealth.Disabled
        "unconfigured" -> ServerBackupHealth.Unconfigured
        "failed" -> ServerBackupHealth.Failed
        "stale" -> ServerBackupHealth.Stale
        "ok" -> ServerBackupHealth.Ok
        "idle" -> if (status.lastSuccessAt > 0) ServerBackupHealth.Ok else ServerBackupHealth.Unconfigured
        else -> ServerBackupHealth.Ok
    }
}

/** 是否允许手动运行(未配置/离线/运行中都不允许,与服务端 400/409 对齐)。 */
fun canRunServerBackup(status: ServerBackupStatus?): Boolean {
    if (status == null) return false
    if (status.running) return false
    return status.target.isNotBlank()
}
