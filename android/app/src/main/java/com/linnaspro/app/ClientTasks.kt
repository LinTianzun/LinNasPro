package com.linnaspro.app

import com.linnaspro.app.data.ServerTask
import com.linnaspro.app.data.serverTaskFrom
import com.linnaspro.app.data.serverTasksFrom
import okhttp3.Call
import okhttp3.Request
import org.json.JSONObject

// ---------- 服务端任务中心(GET /api/tasks + SSE /api/tasks/stream):传输页「服务端任务」段 ----------

internal fun LinNasProClient.serverTasks(kind: String = ""): List<ServerTask> {
    val query = if (kind.isBlank()) emptyMap() else mapOf("kind" to kind)
    return serverTasksFrom(JSONObject(get("/api/tasks", query)))
}

// 下面四个控制接口服务端都从查询串取 `?id=`,不读请求体;失败抛 ApiException(带服务端中文提示)。

/** POST /api/tasks/pause?id= —— 仅 pending / running 可暂停(其它状态 409)。 */
internal fun LinNasProClient.pauseTask(id: String) {
    post("/api/tasks/pause", "{}", mapOf("id" to id))
}

/** POST /api/tasks/resume?id= —— 仅 paused / failed 可恢复(failed 恢复成 pending 即重试)。 */
internal fun LinNasProClient.resumeTask(id: String) {
    post("/api/tasks/resume", "{}", mapOf("id" to id))
}

/** POST /api/tasks/cancel?id= —— 终态幂等返回 ok;非终态转 canceled。 */
internal fun LinNasProClient.cancelTask(id: String) {
    post("/api/tasks/cancel", "{}", mapOf("id" to id))
}

/** DELETE /api/tasks/remove?id= —— 仅 done / failed / canceled 可移除,非终态 409。 */
internal fun LinNasProClient.removeTask(id: String) {
    del("/api/tasks/remove", mapOf("id" to id))
}

/**
 * 一条 SSE 帧里的事件:服务端只推 `{"type":"update"|"remove","id":"tk..."}`,
 * 不推完整任务列表(见 server/tasks.go handleTaskStream 的注释:客户端收到后 refetch)。
 */
internal data class TaskStreamEvent(
    val type: String,
    val id: String,
    /**
     * update 帧随带的完整任务快照(服务端 1.18.9 起):
     * 有快照时就地更新行,不必整表 refetch;老服务端没有该字段时为 null,走 refetch 兜底。
     */
    val task: ServerTask? = null,
)

/** 解析一帧 `data:` 载荷;不是合法 JSON、或没有 id 时返回 null(心跳 / 空帧不会走到这里)。 */
internal fun parseTaskStreamFrame(data: String): TaskStreamEvent? {
    if (data.isBlank()) return null
    val obj = try {
        JSONObject(data)
    } catch (_: Exception) {
        return null
    }
    val id = obj.optString("id")
    if (id.isBlank()) return null
    val task = obj.optJSONObject("task")?.let { serverTaskFrom(it) }
    return TaskStreamEvent(obj.optString("type").ifBlank { "update" }, id, task)
}

/**
 * 订阅任务事件流(GET /api/tasks/stream,text/event-stream)。
 *
 * 服务端先写 `retry: 3000`,之后每帧是 `event: task` + `data: {...}`,另有 20s 一次的
 * `: ping` 心跳;进度推送在服务端按 400ms 节流。这里只把 `data:` 行交给 [onFrame],
 * 调用方拿到事件后自己 `GET /api/tasks` 取完整列表(推送里没有任务数组,别想着直接解析)。
 *
 * 同步 `execute()` 读流并在当前线程阻塞到流结束(服务端重启、网络切换或被 [Call.cancel])为止:
 * 调用方负责放到 IO 线程、并在页面销毁 / 切走时 [Call.cancel]。返回的 [Call] 通过 [onCall]
 * 提前交出去,免得调用方为了拿句柄干等阻塞结束。
 */
internal fun LinNasProClient.taskStream(
    onCall: (Call) -> Unit = {},
    onFrame: (String) -> Unit,
): Call {
    val req = Request.Builder()
        .url(url("/api/tasks/stream"))
        .header("Accept", "text/event-stream")
        .header("Cache-Control", "no-cache")
        .withSession()
        .build()
    val call = http.newCall(req)
    onCall(call)
    call.execute().use { resp ->
        if (!resp.isSuccessful) throw apiFailure(resp.code, resp.body?.string().orEmpty())
        val source = resp.body?.source() ?: return call
        while (!call.isCanceled()) {
            // 断流 / 取消时 readUtf8Line 抛 IOException,由调用方的「3s 重试」兜住
            val line = source.readUtf8Line() ?: break
            // `event:` / 空行 / `retry:` / `: ping` 都在这里消化,只有 data 交给回调
            if (line.startsWith("data:")) onFrame(line.substring(5).trim())
        }
    }
    return call
}
