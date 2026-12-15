package com.linnaspro.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * 通知权限守卫（Android 13+ 的 POST_NOTIFICATIONS）。
 *
 * 口径与 `upload/UploadService.kt`、`space/SpaceNotify.kt` 里各自的 `canNotify()` 一致：
 * - Android 13(API 33)及以上必须已授予 `POST_NOTIFICATIONS`；
 * - 更低的系统版本看「通知是否被用户在设置里关掉」；
 * - 任何异常（拿不到通知服务等）都按「不能通知」处理，静默降级。
 *
 * 没有权限时**不是错误**：前台服务照跑，只是不发进度通知。
 */
fun canNotify(ctx: Context): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) !=
        PackageManager.PERMISSION_GRANTED
    ) {
        return false
    }
    return runCatching {
        NotificationManagerCompat.from(ctx).areNotificationsEnabled()
    }.getOrDefault(false)
}
