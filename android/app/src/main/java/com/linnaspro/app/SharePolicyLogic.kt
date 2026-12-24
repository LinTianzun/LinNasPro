package com.linnaspro.app

import kotlin.math.ceil
import kotlin.math.max

/** 分享策略编辑的校验错误。 */
internal enum class SharePolicyError { ExpiresRange, MaxRange, PasswordTooLong }

/** 分享策略编辑提交给 /api/shares/update 的载荷。 */
internal data class SharePolicyDraft(
    val expiresHours: Int,
    val password: String?,
    val clearPassword: Boolean,
    val allowDownload: Boolean,
    val maxDownloads: Long,
    val oneTime: Boolean,
)

internal sealed interface SharePolicyResult {
    data class Ok(val draft: SharePolicyDraft) : SharePolicyResult
    data class Err(val error: SharePolicyError) : SharePolicyResult
}

/**
 * 把编辑表单里的文本解析成服务端策略载荷。
 * - 有效期小时：留空或 0 表示永久（0..8760）。
 * - 下载次数：0 = 不限；1 = 单次链接（oneTime）；>1 = 次数上限。
 * - 密码留空表示保持原密码（clearPassword 由「清除访问密码」动作单独触发）；禁止下载时忽略次数。
 */
internal fun parseSharePolicy(
    hoursText: String,
    password: String,
    maxText: String,
    allowDownload: Boolean,
    clearPassword: Boolean = false,
): SharePolicyResult {
    val hours = hoursText.trim().ifEmpty { "0" }.toIntOrNull()
        ?: return SharePolicyResult.Err(SharePolicyError.ExpiresRange)
    if (hours < 0 || hours > MAX_SHARE_EXPIRES_HOURS) {
        return SharePolicyResult.Err(SharePolicyError.ExpiresRange)
    }
    val max = maxText.trim().ifEmpty { "0" }.toLongOrNull()
        ?: return SharePolicyResult.Err(SharePolicyError.MaxRange)
    if (max < 0 || max > MAX_SHARE_DOWNLOADS) {
        return SharePolicyResult.Err(SharePolicyError.MaxRange)
    }
    val pw = password.trim()
    if (!clearPassword && pw.length > 128) {
        return SharePolicyResult.Err(SharePolicyError.PasswordTooLong)
    }
    val allow = allowDownload
    val oneTime = allow && max == 1L
    val maxDownloads = if (allow && max > 1L) max else 0L
    return SharePolicyResult.Ok(
        SharePolicyDraft(
            expiresHours = hours,
            password = if (!clearPassword && pw.isNotEmpty()) pw else null,
            clearPassword = clearPassword,
            allowDownload = allow,
            maxDownloads = maxDownloads,
            oneTime = oneTime,
        )
    )
}

/** 编辑表单的初始值：把当前分享策略映射为（有效期小时 / 次数上限）文本。 */
internal fun sharePolicyInitialHours(expiresAt: Long, nowSec: Long): Int {
    if (expiresAt <= 0) return 0
    val remain = expiresAt - nowSec
    if (remain <= 0) return 0
    return max(1, ceil(remain / 3600.0).toInt()).coerceAtMost(MAX_SHARE_EXPIRES_HOURS)
}

internal fun sharePolicyInitialMax(share: Share): String = when {
    !share.allowDownload -> "0"
    share.oneTime -> "1"
    share.maxDownloads > 0 -> share.maxDownloads.toString()
    else -> "0"
}

internal const val MAX_SHARE_EXPIRES_HOURS = 24 * 365
internal const val MAX_SHARE_DOWNLOADS = 1_000_000L