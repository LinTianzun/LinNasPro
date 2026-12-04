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
}
