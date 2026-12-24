package com.linnaspro.app.ui.version

import org.json.JSONObject

/** 解析 `/api/app/version` 返回的 JSON;缺字段时保持旧行为(versionCode=-1 表示无法解析)。 */
internal fun parseServerVersion(body: String): ServerVer {
    val o = JSONObject(body)
    val history = mutableListOf<Pair<String, List<String>>>()
    o.optJSONArray("history")?.let { arr ->
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val ver = item.optString("version", "")
            val pts = mutableListOf<String>()
            item.optJSONArray("notes")?.let { na ->
                for (j in 0 until na.length()) {
                    na.optString(j).takeIf { it.isNotBlank() }?.let { pts.add(it) }
                }
            }
            if (ver.isNotBlank() && pts.isNotEmpty()) history.add(ver to pts)
        }
    }
    return ServerVer(
        code = o.optLong("versionCode", -1L),
        name = o.optString("versionName", ""),
        url = o.optString("url", ""),
        notes = o.optString("notes", ""),
        sha256 = o.optString("sha256", ""),
        history = history,
        source = o.optString("source", ""),
        message = o.optString("message", ""),
        repo = o.optString("repo", ""),
    )
}

/** 从错误响应体里取 `error` 字段;解析失败返回空串。 */
internal fun parseServerError(body: String): String =
    runCatching { JSONObject(body).optString("error", "") }.getOrDefault("")

/**
 * 判断一段报错是否像「GitHub 通道权限不足」:私有仓库 / 403 / 令牌缺 Contents: Read。
 * 仅在命中时展示权限引导,普通断网 / 解析失败不打扰用户。
 */
internal fun isGithubPermissionHint(text: String): Boolean {
    val s = text.lowercase()
    if (s.isBlank()) return false
    val keys = listOf("contents", "private", "forbidden", "rate limit", "gh_token", "linnas_update_token", "\u79c1\u6709", "403")
    if (keys.any { s.contains(it) }) return true
    // 「token」单出现在「登录已失效」等文案里也会命中,这里要求同时提到权限/读取类词。
    if (s.contains("token") && (s.contains("\u6743\u9650") || s.contains("permission") || s.contains("scope") || s.contains("read"))) {
        return true
    }
    return false
}

/** GitHub 仓库设置页(权限引导入口)。repo 为空时回退默认仓库。 */
internal fun githubRepoSettingsUrl(repo: String): String {
    val r = repo.trim().ifBlank { "LinTianzun/LinNasPro" }
    return "https://github.com/$r/settings"
}