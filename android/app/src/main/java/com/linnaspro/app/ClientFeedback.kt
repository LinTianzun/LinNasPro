package com.linnaspro.app

import org.json.JSONObject

// 用户反馈:服务端代理创建 GitHub Issue;Token 只在服务端,客户端只读通道状态。

data class FeedbackStatus(
    val configured: Boolean,
    val repo: String,
    val repoUrl: String,
    val issuesUrl: String,
    val tokenSource: String,
)

data class FeedbackSubmitResult(
    val number: Int,
    val url: String,
    val repo: String,
)

internal fun LinNasProClient.feedbackStatus(): FeedbackStatus {
    val o = JSONObject(get("/api/feedback/status"))
    return FeedbackStatus(
        configured = o.optBoolean("configured"),
        repo = o.optString("repo"),
        repoUrl = o.optString("repoUrl"),
        issuesUrl = o.optString("issuesUrl"),
        tokenSource = o.optString("tokenSource"),
    )
}

internal fun LinNasProClient.submitFeedback(
    category: String,
    title: String,
    content: String,
    contact: String,
    clientVersion: String,
    diagnostics: String,
): FeedbackSubmitResult {
    val payload = JSONObject()
        .put("category", category)
        .put("title", title)
        .put("content", content)
        .put("contact", contact)
        .put("platform", "android")
        .put("clientVersion", clientVersion)
        .put("diagnostics", diagnostics)
    val o = JSONObject(post("/api/feedback", payload.toString()))
    return FeedbackSubmitResult(
        number = o.optInt("number"),
        url = o.optString("url"),
        repo = o.optString("repo"),
    )
}