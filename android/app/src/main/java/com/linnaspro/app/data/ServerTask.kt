package com.linnaspro.app.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * 服务端统一任务中心的任务条目(`GET /api/tasks`),对应 server/tasks.go 的 Task。
 *
 * 安卓端只读展示(状态/进度/错误),暂停/继续/取消由 Web 任务中心与上传侧 409 机制驱动;
 * 这里保持纯数据 + 纯映射,便于 JVM 单测。
 */
data class ServerTask(
    val id: String,
    val kind: String,
    val state: String,
    val title: String,
    val totalBytes: Long = 0L,
    val doneBytes: Long = 0L,
    val speedBps: Long = 0L,
    val error: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
) {
    val progress: Float
        get() = when {
            state == "done" -> 1f
            totalBytes <= 0L -> if (state == "running") 0f else 0f
            else -> (doneBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
        }

    /** 是否属于「活动」段(排队/运行/暂停),用于传输页状态卡计数。 */
    val isActive: Boolean get() = state == "pending" || state == "running" || state == "paused"
}

/**
 * 解析单个任务对象(列表条目与 SSE `task` 快照同一结构)。
 * 没有 id 的坏条目返回 null,不抛异常。
 */
fun serverTaskFrom(o: JSONObject): ServerTask? {
    val id = o.optString("id")
    if (id.isBlank()) return null
    return ServerTask(
        id = id,
        kind = o.optString("kind"),
        state = o.optString("state"),
        title = o.optString("title"),
        totalBytes = o.optLong("totalBytes"),
        doneBytes = o.optLong("doneBytes"),
        speedBps = o.optLong("speedBps"),
        error = o.optString("error"),
        createdAt = o.optLong("createdAt"),
        updatedAt = o.optLong("updatedAt"),
    )
}

/** 解析 `/api/tasks` 响应;坏条目跳过,不抛异常。 */
fun serverTasksFrom(json: JSONObject): List<ServerTask> {
    val arr: JSONArray = json.optJSONArray("tasks") ?: return emptyList()
    return (0 until arr.length()).mapNotNull { i ->
        arr.optJSONObject(i)?.let { serverTaskFrom(it) }
    }
}

/** 活动任务数(状态卡用)。 */
fun activeServerTaskCount(tasks: List<ServerTask>) = tasks.count { it.isActive }
