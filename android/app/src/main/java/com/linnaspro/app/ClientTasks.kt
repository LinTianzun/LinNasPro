package com.linnaspro.app

import com.linnaspro.app.data.ServerTask
import com.linnaspro.app.data.serverTasksFrom

// ---------- 服务端任务中心(只读,GET /api/tasks):传输页「服务端任务」段 ----------

internal fun LinNasProClient.serverTasks(kind: String = ""): List<ServerTask> {
    val query = if (kind.isBlank()) emptyMap() else mapOf("kind" to kind)
    return serverTasksFrom(org.json.JSONObject(get("/api/tasks", query)))
}
