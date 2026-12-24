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

data class FeedbackHistoryItem(
    val id: String,
    val number: Int,
    val url: String,
    val category: String,
    val categoryLabel: String,
    val title: String,
    val platform: String,
    val createdAt: Long,
)

internal fun LinNasProClient.feedbackHistory(): List<FeedbackHistoryItem> {
    val o = JSONObject(get("/api/feedback/history"))
    val arr = o.optJSONArray("items") ?: return emptyList()
    val out = ArrayList<FeedbackHistoryItem>(arr.length())
    for (i in 0 until arr.length()) {
        val it = arr.optJSONObject(i) ?: continue
        out.add(
            FeedbackHistoryItem(
                id = it.optString("id"),
                number = it.optInt("number"),
                url = it.optString("url"),
                category = it.optString("category"),
                categoryLabel = it.optString("categoryLabel"),
                title = it.optString("title"),
                platform = it.optString("platform"),
                createdAt = it.optLong("createdAt"),
            ),
        )
    }
    return out
}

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