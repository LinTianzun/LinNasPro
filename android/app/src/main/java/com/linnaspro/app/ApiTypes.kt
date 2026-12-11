package com.linnaspro.app

import java.io.IOException

// ---------- API 客户端 ----------

open class ApiException(message: String, val code: Int = 0) : IOException(message)

/** 403 password_change_required:当前账号仍使用默认密码,必须先改密。 */
class PasswordChangeRequiredException(message: String) : ApiException(message)

/** 登录被锁定(服务端 v1.7.0 防爆破:429 + Retry-After)。 */
class LockoutException(val retryAfterSec: Int) :
    ApiException("尝试次数过多,请在 $retryAfterSec 秒后重试")

data class PlaybackPos(val positionMs: Long, val durationMs: Long)

/** Pair claim response (T-04): a short-lived pair code exchanged for a real session. */
data class PairClaimResult(
    val token: String,
    val username: String,
    val role: String,
    val expiresIn: Int,
    /** 该账号仍在使用默认密码:配对成功也要先弹改密页。 */
    val mustChangePassword: Boolean = false,
    /** 服务端是否处于多用户模式,决定重启后是否需要走登录页。 */
    val multiUser: Boolean = false,
) {
    companion object {
        /** Parse claim response; missing token means failure (never store an empty credential). */
        fun parse(json: String): PairClaimResult {
            val o = org.json.JSONObject(json)
            val tok = o.optString("token").trim()
            require(tok.isNotEmpty()) { "pair claim response missing token" }
            return PairClaimResult(
                token = tok,
                username = o.optString("username"),
                role = o.optString("role"),
                expiresIn = o.optInt("expiresIn", 0),
                mustChangePassword = o.optBoolean("mustChangePassword"),
                multiUser = o.optBoolean("multiUser"),
            )
        }
    }
}

/** 对话空间 SSE 订阅句柄:close 后后台读线程随 Call 取消退出。 */
class SpaceEventStream internal constructor(private val cancel: () -> Unit) {
    @Volatile
    var isClosed: Boolean = false
        private set

    fun close() {
        if (isClosed) return
        isClosed = true
        runCatching { cancel() }
    }
}
