package com.linnaspro.app.upload

/**
 * 上传失败态判定(纯逻辑,不碰 Context / UI,便于本地单测)。
 *
 * 失败任务的持久化状态形如「失败: timeout」:前缀由 [UploadService.ST_FAILED] 决定,
 * 后面跟可读原因。文件页的「N 个文件上传失败 · 重试」聚合条、传输页单条重试、
 * 通知里的失败文案共用这一份判定,避免三处各自写一遍字符串前缀比较。
 */
object UploadQueuePolicy {

    /** state 是否为失败态(以 failedPrefix 开头)。 */
    fun isFailed(state: String, failedPrefix: String): Boolean =
        failedPrefix.isNotEmpty() && state.startsWith(failedPrefix)

    /** 失败任务数:驱动聚合条显示与批量重试。 */
    fun failedCount(states: Collection<String>, failedPrefix: String): Int =
        states.count { isFailed(it, failedPrefix) }

    /** 并行上传数的兜底值(用户没打开过设置页时用它)。 */
    const val DEFAULT_UPLOAD_CONCURRENCY = 3

    /**
     * 把服务端传输策略的 maxUploads(可能是空串 / 非法值)归一成 1..16 的并行数。
     * 必须保持纯函数:上传服务启动时读 Prefs 得字符串,这里只做字符串→整数。
     */
    fun clampConcurrency(raw: String?, default: Int = DEFAULT_UPLOAD_CONCURRENCY): Int =
        (raw?.toIntOrNull() ?: default).coerceIn(1, 16)
}
