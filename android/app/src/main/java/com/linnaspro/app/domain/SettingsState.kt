package com.linnaspro.app.domain

/**
 * 设置 Tab 纯状态 —— Phase A2d 从 MainActivity 的 bindSettings / doSaveToken /
 * roleLabel / canAdmin 抽取。全部为纯函数,不依赖 Android Context,可 JVM 单测。
 *
 * 视图层只负责把 [SettingsView] 的字段写到 TextView / View.visibility,
 * 文案与可见性判定都在这里,与旧实现口径 1:1。
 */
object SettingsState {

    /** 角色显示名,与旧 roleLabel 完全一致。 */
    fun roleLabel(role: String): String = when (role) {
        "admin" -> "管理员"
        "viewer" -> "只读"
        "user" -> "用户"
        else -> "未登录"
    }

    /** 管理入口可见性:口令模式(非多用户)视为管理员;多用户模式需 admin 角色。 */
    fun canAdmin(multiUser: Boolean, role: String): Boolean = !multiUser || role == "admin"

    /** 服务器主标题:优先服务端自定义名,再 host,两者都空显示「未连接」。 */
    fun serverTitle(name: String, host: String): String =
        name.trim().ifBlank { host.trim() }.ifBlank { "未连接" }

    /** 服务器副标题:仅自定义名非空时显示 host,否则空串(视图据此 GONE)。 */
    fun serverSubtitle(name: String, host: String): String =
        if (name.trim().isBlank()) "" else host.trim()

    /** 口令标签:空白视为「无口令」。 */
    fun tokenLabel(token: String): String = if (token.isBlank()) "无口令" else "口令已设置"

    /** 服务端版本标签;版本为空时显示空串(隐藏)。 */
    fun serverVersionLabel(version: String): String =
        if (version.isBlank()) "" else "服务端 v$version"

    /** App 版本标签;版本名为 null 时只显示前缀(与旧 `?: ""` 一致)。 */
    fun appVersionLabel(version: String?): String = "LinNasPro App v" + (version ?: "")

    /** 登录态文案;未登录时显示「口令访问」。 */
    fun loginUserLabel(loggedIn: Boolean, user: String, role: String): String =
        if (loggedIn) "已登录:$user(${roleLabel(role)})" else "未登录(口令访问)"

    /**
     * 口令输入校验:两项都留空 = 清空口令(合法);否则长度 ≥4 且两次一致。
     * 与旧 doSaveToken 的 `a.isNotEmpty() || b.isNotEmpty()` 分支等价。
     */
    fun validateToken(a: String, b: String): TokenCheck = when {
        a.isEmpty() && b.isEmpty() -> TokenCheck.Ok(clear = true)
        a.length < 4 -> TokenCheck.Error("口令至少 4 位")
        a != b -> TokenCheck.Error("两次输入不一致")
        else -> TokenCheck.Ok(clear = false)
    }

    /** 一次设置页渲染所需的纯数据。 */
    data class SettingsView(
        val serverTitle: String,
        val serverSubtitle: String,
        val tokenLabel: String,
        val serverVersionLabel: String,
        val appVersionLabel: String,
        val loggedIn: Boolean,
        val loginUserLabel: String,
        val canAdmin: Boolean,
    )

    /**
     * 聚合入口:把设置页全部展示数据一次算好,便于单测整体口径。
     * [serverVersion] 为空表示未探测到服务端版本;[appVersion] 可为 null。
     */
    fun view(
        serverName: String,
        host: String,
        token: String,
        serverVersion: String,
        appVersion: String?,
        sessionUser: String,
        role: String,
        multiUser: Boolean,
    ): SettingsView {
        val loggedIn = sessionUser.isNotBlank()
        return SettingsView(
            serverTitle = serverTitle(serverName, host),
            serverSubtitle = serverSubtitle(serverName, host),
            tokenLabel = tokenLabel(token),
            serverVersionLabel = serverVersionLabel(serverVersion),
            appVersionLabel = appVersionLabel(appVersion),
            loggedIn = loggedIn,
            loginUserLabel = loginUserLabel(loggedIn, sessionUser, role),
            canAdmin = canAdmin(multiUser, role),
        )
    }

    /** 口令校验结果。 */
    sealed class TokenCheck {
        data class Ok(val clear: Boolean) : TokenCheck()
        data class Error(val message: String) : TokenCheck()
    }
}
