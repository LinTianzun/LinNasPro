package com.linnaspro.app

import android.content.Context
import android.content.pm.PackageManager
import android.annotation.SuppressLint

// ---------- 简易 SharedPreferences 包装 ----------

@SuppressLint("StaticFieldLeak", "HardwareIds")
object Prefs {
    // 会话持久化键：token 仅进加密存储；user/role/baseUrl 为非敏感元数据，可明文。
    private const val KEY_SESS_TOKEN = "sess_token"
    /** 全局访问口令在加密存储里的键名(明文键 "token" 已废弃,见 [migrateLegacyAccessToken])。 */
    private const val KEY_ACCESS_TOKEN = "access_token"
    private const val KEY_TOKEN = "token"
    private const val KEY_SESS_USER = "sess_user"
    private const val KEY_SESS_ROLE = "sess_role"
    /** 评审安全 #22:设备标识改为首次启动随机生成的值,不再从 ANDROID_ID 派生。 */
    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_SESS_BASE = "sess_base_url"
    private const val KEY_AUTO_LOGIN = "auto_login"

    // 指纹登录用的加密凭据键（存于 BiometricGate 的 linnas_secure，不明文落盘）。
    private const val KEY_BIO_USER = "bio_user"
    private const val KEY_BIO_PASS = "bio_pass"

    // 服务端自定义显示名缓存(与 baseUrl 绑定)。
    private const val KEY_SERVER_NAME = "server_name"
    private const val KEY_SERVER_NAME_BASE = "server_name_base"

    private lateinit var sp: android.content.SharedPreferences
    private var appCtx: Context? = null
    private var cachedDeviceId: String? = null

    /**
     * 与服务端「设备管理」对齐的稳定设备标识。
     *
     * 评审安全 #22:改为**首次启动随机生成的 16 位十六进制值**并持久化,不再由
     * `ANDROID_ID` 派生——派生的值在同一 WiFi 上被旁观者从 `X-Device-Id` 抓到后,
     * 即使换 IP、换网络也能长期认出这台设备,属可追踪标识。随机值只用于本机去重,
     * 清数据 / 重装即重置(设备管理里会多一条,可接受)。
     */
    fun deviceId(): String {
        cachedDeviceId?.let { return it }
        val ctx = appCtx ?: return "unknown"
        val stored = sp.getString(KEY_DEVICE_ID, null)
        if (!stored.isNullOrBlank()) {
            cachedDeviceId = stored
            return stored
        }
        val id = java.util.UUID.randomUUID().toString().replace("-", "").take(16)
        sp.edit().putString(KEY_DEVICE_ID, id).apply()
        cachedDeviceId = id
        return id
    }

    /**
     * 本进程内「已激活」的会话 token：进程重启后为空，
     * 直到 SessionRestore（auto_login）或本次登录把它激活。
     * 这样 MainActivity 才能依据 auto_login 决定是直接进入还是回登录页（询问指纹）。
     */
    private var activeSessionToken: String? = null

    /**
     * 本进程内的全局访问口令(单用户模式的长期口令)。
     * 与 [activeSessionToken] 不同:它跨进程重启保留,启动时从加密存储读回,
     * 因此 [init] 里一定要先完成 [migrateLegacyAccessToken] 才能返回正确值。
     */
    private var activeAccessToken: String? = null
    private var initialized = false

    /** 应用级 Context(Prefs.init 之后可用);给无法拿 Context 的拦截器用。 */
    fun appContext(): Context? = appCtx

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("linnas", Context.MODE_PRIVATE)
        if (appCtx == null) appCtx = ctx.applicationContext
        if (initialized) return
        initialized = true
        // 进程首次初始化时先迁移旧版本会话与明文口令，再尝试恢复。
        // 多个 Activity 都会调用 init，用 initialized 兜住，保证只做一次。
        appCtx?.let { migrateLegacySession(it) }
        appCtx?.let { migrateLegacyAccessToken(it) }
        appCtx?.let { SessionRestore.tryRestore(it) }
    }

    /** 读取本机 versionName(PackageManager,不依赖 BuildConfig);失败回退 "unknown"。 */
    /** B4:`getPackageInfo` 是 IPC,原来每个 HTTP 请求的 UA 里都调一次;版本号运行期不变,缓存即可。 */
    @Volatile private var cachedVersionName: String? = null

    fun versionName(): String {
        cachedVersionName?.let { return it }
        val ctx = appCtx ?: return "unknown"
        val v = try {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "unknown"
        } catch (_: PackageManager.NameNotFoundException) {
            "unknown"
        }
        cachedVersionName = v
        return v
    }

    /**
     * 升级迁移：把旧版本的会话搬到新存储，避免用户升级后还要重新输密码。
     * - 旧版把 token 明文存在 "session_token"；
     * - 旧版勾选「记住」时把会话加密存在 "bio_session_token" 等键。
     * 迁移后统一存 sess_*，并清掉旧键。
     */
    private fun migrateLegacySession(ctx: Context) {
        val plain = sp.getString("session_token", null)
        if (!plain.isNullOrBlank()) {
            if (BiometricGate.loadSecret(ctx, KEY_SESS_TOKEN).isNullOrBlank()) {
                BiometricGate.saveSecret(ctx, KEY_SESS_TOKEN, plain)
                sp.edit()
                    .putString(KEY_SESS_USER, sp.getString("session_user", "") ?: "")
                    .putString(KEY_SESS_ROLE, sp.getString("session_role", "") ?: "")
                    .putString(KEY_SESS_BASE, sp.getString("base_url", "") ?: "")
                    .apply()
            }
            sp.edit().remove("session_token").apply()
        }
        val legacyBio = BiometricGate.loadSecret(ctx, "bio_session_token")
        if (!legacyBio.isNullOrBlank() && BiometricGate.loadSecret(ctx, KEY_SESS_TOKEN).isNullOrBlank()) {
            BiometricGate.saveSecret(ctx, KEY_SESS_TOKEN, legacyBio)
            sp.edit()
                .putString(KEY_SESS_USER, BiometricGate.loadSecret(ctx, "bio_session_user") ?: "")
                .putString(KEY_SESS_ROLE, BiometricGate.loadSecret(ctx, "bio_session_role") ?: "")
                .putString(KEY_SESS_BASE, BiometricGate.loadSecret(ctx, "bio_base_url") ?: "")
                .apply()
        }
        BiometricGate.clearSecret(ctx, "bio_session_token")
        BiometricGate.clearSecret(ctx, "bio_session_user")
        BiometricGate.clearSecret(ctx, "bio_session_role")
        BiometricGate.clearSecret(ctx, "bio_base_url")
    }

    /**
     * 全局访问口令(旧版明文存在 "token" 键)迁移进加密存储。
     *
     * 明文口令留在 `linnas.xml` 里,会随 Auto Backup 上云、也能被取证工具读出,
     * 所以这里做一次搬移并删除明文键;之后只有内存副本 + Keystore 加密副本。
     * 没有明文键时从加密存储读回(覆盖进程重启场景)。
     */
    private fun migrateLegacyAccessToken(ctx: Context) {
        val plain = sp.getString(KEY_TOKEN, null)
        if (!plain.isNullOrBlank()) {
            // 加密失败(密钥暂不可用,例如设备刚开机)时保留明文键留给下次启动再迁移,
            // 否则会「删了明文却没存下密文」,直接丢掉访问口令把用户踢下线。
            if (BiometricGate.saveSecret(ctx, KEY_ACCESS_TOKEN, plain)) {
                sp.edit().remove(KEY_TOKEN).apply()
            }
            activeAccessToken = plain
        } else {
            // 只读一次,避免每个 Activity 启动都做一次 Keystore 解密。
            activeAccessToken = BiometricGate.loadSecret(ctx, KEY_ACCESS_TOKEN)
        }
    }

    fun get(key: String, def: String): String = when (key) {
        "session_token" -> activeSessionToken ?: def
        KEY_TOKEN -> activeAccessToken ?: def
        else -> sp.getString(key, def) ?: def
    }

    fun set(key: String, value: String) {
        when (key) {
            "session_token" -> {
                activeSessionToken = value
                val ctx = appCtx
                if (ctx != null && value.isNotBlank()) BiometricGate.saveSecret(ctx, KEY_SESS_TOKEN, value)
            }
            KEY_TOKEN -> {
                activeAccessToken = value
                val ctx = appCtx
                if (ctx != null) {
                    if (value.isBlank()) BiometricGate.clearSecret(ctx, KEY_ACCESS_TOKEN)
                    else BiometricGate.saveSecret(ctx, KEY_ACCESS_TOKEN, value)
                }
            }
            else -> sp.edit().putString(key, value).apply()
        }
    }

    fun getBool(key: String, def: Boolean): Boolean = sp.getBoolean(key, def)
    fun setBool(key: String, value: Boolean) = sp.edit().putBoolean(key, value).apply()

    // ---------- 首启新手引导 ----------
    // 是否已看过/完成首启向导。完成后置 true,之后登录不再自动进入;
    // 「我的 → 新手引导」可手动重看(重看不会清掉该标记)。
    private const val KEY_ONBOARDED = "onboarded_done"

    fun onboarded(): Boolean = getBool(KEY_ONBOARDED, false)
    fun setOnboarded(value: Boolean) = setBool(KEY_ONBOARDED, value)

    /** 保存会话元数据：token 加密，其余明文。登录成功时无条件调用。 */
    fun saveSessionMeta(token: String, user: String, role: String, baseUrl: String) {
        val ctx = appCtx ?: return
        if (token.isNotBlank()) BiometricGate.saveSecret(ctx, KEY_SESS_TOKEN, token)
        activeSessionToken = token
        sp.edit()
            .putString(KEY_SESS_USER, user)
            .putString(KEY_SESS_ROLE, role)
            .putString(KEY_SESS_BASE, baseUrl)
            .apply()
    }

    /** 读取已保存会话 [token,user,role,baseUrl]；没有加密 token 时返回 null。 */
    fun sessionMeta(): Array<String>? {
        val ctx = appCtx ?: return null
        val token = BiometricGate.loadSecret(ctx, KEY_SESS_TOKEN)
        if (token.isNullOrBlank()) return null
        return arrayOf(
            token,
            sp.getString(KEY_SESS_USER, "") ?: "",
            sp.getString(KEY_SESS_ROLE, "") ?: "",
            sp.getString(KEY_SESS_BASE, "") ?: "",
        )
    }

    /** 仅清除已保存会话（保留 base_url 等设备设置）。 */
    fun clearSessionMeta() {
        appCtx?.let { BiometricGate.clearSecret(it, KEY_SESS_TOKEN) }
        sp.edit().remove(KEY_SESS_USER).remove(KEY_SESS_ROLE).remove(KEY_SESS_BASE).apply()
    }

    /**
     * 退出登录 / 会话失效：清空内存会话、明文会话与自动登录开关。
     *
     * 注意：这里不清除「加密保存的会话」——因为 MainActivity 在会话校验失败（可能只是
     * 网络/服务端临时不可达）时也会调用 clearSession()，若一并删掉加密会话，用户就会
     * 在服务器临时离线时永久丢失指纹登录。真正退出登录由 [LinNasProClient.logout] 额外调用
     * clearSessionMeta() 清除加密会话。
     */
    fun clearSession() {
        activeSessionToken = null
        sp.edit()
            .remove("session_token")
            .remove("session_user")
            .remove("session_role")
            .remove(KEY_AUTO_LOGIN)
            .apply()
    }

    // ---------- 退出登录后仍保留的「身份」与「指纹凭据」 ----------

    /** 记住身份（明文，与现有 sess_* 语义一致）：退出登录后仍保留，供登录页展示与指纹登录使用。 */
    fun saveIdentity(user: String, baseUrl: String) {
        sp.edit()
            .putString(KEY_SESS_USER, user)
            .putString(KEY_SESS_BASE, baseUrl)
            .apply()
    }

    /**
     * 只清除会话 token（加密存储 + 内存激活态），不动 sess_user/sess_role/sess_base_url/auto_login，
     * 也不动指纹凭据。退出登录后因此仍能凭指纹用保存的账号密码重新换取新 token。
     */
    fun clearSessionToken() {
        activeSessionToken = null
        appCtx?.let { BiometricGate.clearSecret(it, KEY_SESS_TOKEN) }
        sp.edit().remove(KEY_SESS_TOKEN).apply()
    }

    /**
     * 指纹登录凭据也按服务器地址分开存：换过服务端后，旧服务器的账号密码
     * 不能拿去登新服务器（否则指纹一点就报「用户名或密码错误」），
     * 新服务器首次进入时没有凭据 → 走密码登录，登录一次后才启用指纹。
     */
    private fun bioKey(kind: String): String =
        "$kind|${ServerConfig.baseUrl.trimEnd('/')}"

    /** 加密保存用于指纹登录的账号密码（best effort，任一失败返回 false）。 */
    fun saveBioCredentials(ctx: Context, user: String, pass: String): Boolean {
        val okUser = BiometricGate.saveSecret(ctx, bioKey(KEY_BIO_USER), user)
        val okPass = BiometricGate.saveSecret(ctx, bioKey(KEY_BIO_PASS), pass)
        return okUser && okPass
    }

    /** 已保存的指纹登录用户名（加密读取，仅用于展示；没有则 null）。 */
    fun bioUser(): String? =
        appCtx?.let { BiometricGate.loadSecret(it, bioKey(KEY_BIO_USER)) }?.takeIf { it.isNotBlank() }

    /** 是否已保存可用于指纹重登的账号密码（当前服务器）。 */
    fun hasBioCredentials(ctx: Context): Boolean =
        BiometricGate.hasSecret(ctx, bioKey(KEY_BIO_USER)) &&
            BiometricGate.hasSecret(ctx, bioKey(KEY_BIO_PASS))

    /** 读取加密保存的账号密码；任一为空返回 null。 */
    fun loadBioCredentials(ctx: Context): Pair<String, String>? {
        val u = BiometricGate.loadSecret(ctx, bioKey(KEY_BIO_USER))
        val p = BiometricGate.loadSecret(ctx, bioKey(KEY_BIO_PASS))
        if (u.isNullOrBlank() || p.isNullOrBlank()) return null
        return u to p
    }

    /** 清除指纹登录凭据（密码失效 / 用户关闭指纹时调用）。 */
    fun clearBioCredentials(ctx: Context) {
        BiometricGate.clearSecret(ctx, bioKey(KEY_BIO_USER))
        BiometricGate.clearSecret(ctx, bioKey(KEY_BIO_PASS))
    }

    /**
     * 缓存服务端的自定义显示名(与 baseUrl 绑定,换地址自动失效)。
     * 只在本地展示用,非敏感信息,明文存 SharedPreferences。
     */
    fun setServerName(baseUrl: String, name: String) {
        sp.edit()
            .putString(KEY_SERVER_NAME, name)
            .putString(KEY_SERVER_NAME_BASE, baseUrl.trimEnd('/'))
            .apply()
    }

    /** 取 [baseUrl] 对应缓存的服务端显示名;未缓存或地址不匹配返回 ""。 */
    fun serverNameFor(baseUrl: String): String {
        val base = baseUrl.trimEnd('/')
        if (base.isBlank()) return ""
        if (sp.getString(KEY_SERVER_NAME_BASE, "") != base) return ""
        return sp.getString(KEY_SERVER_NAME, "") ?: ""
    }
}
