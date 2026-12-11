package com.linnaspro.app.ui.settings

import android.content.Context
import androidx.annotation.StringRes
import com.linnaspro.app.BiometricGate
import com.linnaspro.app.Prefs
import com.linnaspro.app.R
import com.linnaspro.app.ServerConfig
import com.linnaspro.app.space.SpaceNotifyConfig
import com.linnaspro.app.VaultSession
import com.linnaspro.app.data.NasRepository
import org.json.JSONObject

/**
 * 设置页纯逻辑 / 无 View 依赖的服务封装。
 *
 * 从旧 `ui/tabs/SettingsTabController` 里提炼:`SettingsTabController` 直接吃 `View` 与 `findViewById`,
 * 既不能单测、又和 XML 页面耦合。这里只保留「规则与文案选择」这类纯函数(可 JVM 单测),
 * 真正的网络调用(改密码 / 改口令 / 退出登录)集中在 [logout] 与 Activity 内的一个协程里。
 */
object SettingsLogic {

    const val MIN_PASSWORD_LEN = 4
    const val MIN_TOKEN_LEN = 4
    const val UPLOAD_LIMIT_MIN_KBPS = 1L
    const val UPLOAD_LIMIT_MAX_KBPS = 1_048_576L
    const val UPLOAD_LIMIT_DEFAULT_KBPS = 1024L

    /** 修改密码表单的校验结果。 */
    enum class PasswordProblem { NONE, OLD_OR_SHORT, MISMATCH }

    /** 与旧 `ensureDefaultPasswordChanged` / `changePasswordFlow` 同一校验口径。 */
    fun passwordProblem(old: String, new: String, confirm: String): PasswordProblem = when {
        old.isBlank() || new.length < MIN_PASSWORD_LEN -> PasswordProblem.OLD_OR_SHORT
        new != confirm -> PasswordProblem.MISMATCH
        else -> PasswordProblem.NONE
    }

    /** 访问口令校验结果;[CLEAR] = 两项都留空即取消口令(旧 `doSaveToken` 的语义)。 */
    enum class TokenProblem { CLEAR, OK, TOO_SHORT, MISMATCH }

    fun tokenProblem(first: String, second: String): TokenProblem = when {
        first.isEmpty() && second.isEmpty() -> TokenProblem.CLEAR
        first.length < MIN_TOKEN_LEN -> TokenProblem.TOO_SHORT
        first != second -> TokenProblem.MISMATCH
        else -> TokenProblem.OK
    }

    fun uploadLimitHintRes(on: Boolean): Int =
        if (on) R.string.settings_upload_limit_hint_on else R.string.settings_upload_limit_hint_off

    /** 上传限速输入:trim 后 1..1048576 KB/s,否则 null。 */
    fun parseLimitKbps(text: String): Long? {
        val value = text.trim().toLongOrNull() ?: return null
        return value.takeIf { it in UPLOAD_LIMIT_MIN_KBPS..UPLOAD_LIMIT_MAX_KBPS }
    }

    /** 打开限速开关时若当前值非法则补默认值(旧 `applyUploadLimitToggle` 行为)。 */
    fun limitTextOnToggle(nowOn: Boolean, currentText: String): String =
        if (nowOn && parseLimitKbps(currentText) == null) UPLOAD_LIMIT_DEFAULT_KBPS.toString() else currentText

    /** 语言选项(与 `SettingsAppearanceScreen.LANGUAGE_TAGS` 同源,值直接用 Locale 标签)。 */
    val LANGUAGE_KEYS: List<String> = listOf("", "zh-CN", "en")

    /** 选项 → `AppCompatDelegate.setApplicationLocales` 需要的标签。 */
    fun localeTagFor(key: String): String = when (key) {
        "zh-CN", "zh" -> "zh-CN"
        "en" -> "en"
        else -> ""
    }

    /** 当前 ApplicationLocales 标签 → 选项 key。 */
    fun languageKeyFor(tags: String): String {
        val first = tags.substringBefore(',').trim().lowercase()
        return when {
            first.startsWith("zh") -> "zh-CN"
            first.startsWith("en") -> "en"
            else -> ""
        }
    }

    /**
     * 服务端全局传输策略(并发 + 限速 + 播放时降速)。
     * 四个数字与 Web 端设置页是同一份 config.json,双端改的是同一个值。
     */
    data class ServerTransferValues(
        val maxUploads: Int = 3,
        val maxDownloads: Int = 3,
        val uploadLimitKBps: Int = 0,
        val downloadLimitKBps: Int = 0,
        val throttleDuringPlayback: Boolean = true,
    ) {
        /** 与服务端一致的取值范围:并发 1–16,限速 0–1GB/s(0 = 不限)。 */
        fun normalized(): ServerTransferValues = copy(
            maxUploads = maxUploads.coerceIn(1, 16),
            maxDownloads = maxDownloads.coerceIn(1, 16),
            uploadLimitKBps = uploadLimitKBps.coerceIn(0, 1024 * 1024),
            downloadLimitKBps = downloadLimitKBps.coerceIn(0, 1024 * 1024),
        )

        /** 一句话摘要,用于卡片副标题(纯 ASCII,避免硬编码中文进 I18nGuard 基线)。 */
        fun summary(): String =
            "U $maxUploads / D $maxDownloads · " +
                (if (uploadLimitKBps == 0) "U∞" else "U ${uploadLimitKBps}KB/s") + " · " +
                (if (downloadLimitKBps == 0) "D∞" else "D ${downloadLimitKBps}KB/s")
    }

    /** 系统信息弹层的服务端字段(纯数据,便于单测分组逻辑)。 */
    data class SysInfoValues(
        val version: String = "",
        val tokenSet: Boolean = false,
        val vaultExists: Boolean = false,
        val multiUser: Boolean = false,
        val userCount: Int = 0,
        val idleLockMinutes: Int = 0,
        val port: Int = 0,
        val ffmpeg: Boolean = false,
        val libCount: Int = 0,
        val trashRetentionDays: Int = 0,
        val transcodeCacheMB: Int = 0,
        val indexScanning: Boolean? = null,
        val videoCount: Int = 0,
        val imageCount: Int = 0,
        val audioCount: Int = 0,
    )

    /** 一行键值:[valueRes] 优先,否则用 [raw] 原样文本(版本号 / 端口等)。 */
    data class SysInfoRow(
        @StringRes val labelRes: Int,
        @StringRes val valueRes: Int? = null,
        val args: List<Any> = emptyList(),
        val raw: String? = null,
    )

    data class SysInfoGroup(@StringRes val titleRes: Int, val rows: List<SysInfoRow>)

    /** 旧 `showSysInfo()` 的分节与文案口径;`index` 不存在时不出现「索引」分节。 */
    fun sysInfoGroups(v: SysInfoValues): List<SysInfoGroup> {
        val groups = mutableListOf<SysInfoGroup>()
        groups += SysInfoGroup(
            R.string.settings_sysinfo_app,
            listOf(
                SysInfoRow(R.string.settings_sysinfo_version, raw = v.version),
                SysInfoRow(
                    R.string.settings_sysinfo_token,
                    if (v.tokenSet) R.string.settings_sysinfo_set else R.string.settings_sysinfo_unset,
                ),
                SysInfoRow(
                    R.string.settings_sysinfo_vault,
                    if (v.vaultExists) R.string.settings_sysinfo_created else R.string.settings_sysinfo_missing,
                ),
            ),
        )
        groups += SysInfoGroup(
            R.string.settings_sysinfo_device,
            listOf(
                SysInfoRow(
                    R.string.settings_sysinfo_multiuser,
                    if (v.multiUser) R.string.settings_sysinfo_users_on else R.string.settings_sysinfo_off,
                    if (v.multiUser) listOf<Any>(v.userCount) else emptyList(),
                ),
                SysInfoRow(R.string.settings_sysinfo_idle_lock, R.string.settings_sysinfo_minutes, listOf<Any>(v.idleLockMinutes)),
            ),
        )
        groups += SysInfoGroup(
            R.string.settings_sysinfo_network,
            listOf(
                SysInfoRow(R.string.settings_sysinfo_port, raw = v.port.toString()),
                SysInfoRow(
                    R.string.settings_sysinfo_ffmpeg,
                    if (v.ffmpeg) R.string.settings_sysinfo_available else R.string.settings_sysinfo_unavailable,
                ),
            ),
        )
        groups += SysInfoGroup(
            R.string.settings_sysinfo_storage,
            listOf(
                SysInfoRow(R.string.settings_sysinfo_libs, R.string.settings_sysinfo_count, listOf<Any>(v.libCount)),
                SysInfoRow(R.string.settings_sysinfo_trash, R.string.settings_sysinfo_days, listOf<Any>(v.trashRetentionDays)),
                SysInfoRow(R.string.settings_sysinfo_transcode, R.string.settings_sysinfo_mb, listOf<Any>(v.transcodeCacheMB)),
            ),
        )
        val scanning = v.indexScanning
        if (scanning != null) {
            groups += SysInfoGroup(
                R.string.settings_sysinfo_index,
                listOf(
                    SysInfoRow(
                        R.string.settings_sysinfo_scanning,
                        if (scanning) R.string.settings_sysinfo_yes else R.string.settings_sysinfo_no,
                    ),
                    SysInfoRow(
                        R.string.settings_sysinfo_media,
                        R.string.settings_sysinfo_media_counts,
                        listOf<Any>(v.videoCount, v.imageCount, v.audioCount),
                    ),
                ),
            )
        }
        return groups
    }

    /** `/api/settings` 的 JSON → [SysInfoValues];字段名与旧 `showSysInfo` 一致。 */
    fun sysInfoValues(json: JSONObject): SysInfoValues {
        val index = json.optJSONObject("index")
        val stats = index?.optJSONObject("stats")
        return SysInfoValues(
            version = json.optString("version"),
            tokenSet = json.optBoolean("tokenSet"),
            vaultExists = json.optBoolean("vaultExists"),
            multiUser = json.optBoolean("multiUser"),
            userCount = json.optInt("userCount"),
            idleLockMinutes = json.optInt("idleLockMinutes"),
            port = json.optInt("port"),
            ffmpeg = json.optBoolean("ffmpeg"),
            libCount = json.optInt("libCount"),
            trashRetentionDays = json.optInt("trashRetentionDays"),
            transcodeCacheMB = json.optInt("transcodeCacheMB"),
            indexScanning = if (index == null) null else index.optBoolean("scanning"),
            videoCount = stats?.optInt("video") ?: 0,
            imageCount = stats?.optInt("image") ?: 0,
            audioCount = stats?.optInt("audio") ?: 0,
        )
    }

    /**
     * 退出登录(旧 `SettingsTabController.doLogout` 等价实现):通知服务端 → 锁保险箱 →
     * 清生物识别保存的保险箱密码与指纹登录账号密码 → 清会话 → 停空间通知调度。
     *
     * 指纹凭据必须在这里清:「退出登录」是用户表达「这台设备不再代表我」的动作,
     * 若保留加密的账号密码,设备被转手/取证时拿到的就是可反复使用的口令,而不是失效的 token。
     * 代价是退出后无法再用指纹静默重登,需要重新输入密码(输入一次后指纹自动恢复)。
     * 异常不影响本地登出。
     */
    suspend fun logout(ctx: Context, repo: NasRepository) {
        try {
            repo.logout()
        } catch (_: Exception) {
            // 离线 / 服务端不可达时也要能本地登出(与旧实现一致)。
        }
        val base = ServerConfig.baseUrl
        VaultSession.lock()
        if (base.isNotBlank()) {
            BiometricGate.clearSecret(ctx, "bio_vault_pw|" + base.trimEnd('/'))
        }
        // 必须在 clearSession() 之前:凭据键按 ServerConfig.baseUrl 拼接。
        Prefs.clearBioCredentials(ctx)
        ServerConfig.clearSession()
        SpaceNotifyConfig.reset(ctx)
    }
}
