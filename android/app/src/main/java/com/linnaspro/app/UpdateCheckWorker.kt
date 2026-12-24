package com.linnaspro.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.linnaspro.app.ui.version.UpdateCheckConfig
import com.linnaspro.app.ui.version.UpdateSettingsStore
import com.linnaspro.app.ui.version.isRemoteNewer
import com.linnaspro.app.ui.version.parseServerVersion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * 后台定时检查更新:每 12 小时通过服务端 `/api/app/version?refresh=1` 查一次,
 * 发现比本机新的版本就发一条低优先级通知(同一版本只提醒一次,打开检查更新页即清除)。
 */
class UpdateCheckWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    companion object {
        private const val WORK = "app_update_periodic"
        private const val CHANNEL_ID = "app_update"
        private const val NOTIFICATION_ID = 4310
        private const val KEY_NOTIFIED = "update_notified_version"

        /** 调度后台周期任务（按用户设置：开关 / 频率 / 仅 Wi-Fi）；已存在时 KEEP，避免每次启动都重置计时。 */
        fun schedule(ctx: Context) {
            runCatching {
                val cfg = UpdateSettingsStore.load()
                val wm = WorkManager.getInstance(ctx)
                if (!cfg.enabled) {
                    wm.cancelUniqueWork(WORK)
                    return@runCatching
                }
                val req = PeriodicWorkRequestBuilder<UpdateCheckWorker>(cfg.intervalHours.toLong(), TimeUnit.HOURS)
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(if (cfg.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
                            .build(),
                    )
                    .build()
                wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
            }
        }

        /** 用户改了设置：取消旧任务并按新频率/网络条件重新排期。 */
        fun reschedule(ctx: Context) {
            runCatching { WorkManager.getInstance(ctx).cancelUniqueWork(WORK) }
            schedule(ctx)
        }

        /** 纯逻辑：设置变化后周期任务是否应重建（供单测）。 */
        internal fun shouldReschedule(old: UpdateCheckConfig, new: UpdateCheckConfig): Boolean =
            old.enabled != new.enabled || old.intervalHours != new.intervalHours || old.wifiOnly != new.wifiOnly

        /** 关闭更新通知并允许下次发现同一版本时再次提醒(进入检查更新页时调用)。 */
        fun dismiss(ctx: Context) {
            runCatching { NotificationManagerCompat.from(ctx).cancel(NOTIFICATION_ID) }
            Prefs.set(KEY_NOTIFIED, "")
        }

        /** 纯逻辑:远端是否比本机新(供 worker 与单测共用)。 */
        fun shouldNotify(localName: String, localCode: Long, remoteCode: Long, remoteName: String): Boolean =
            remoteCode > 0 && isRemoteNewer(
                localName,
                localCode,
                com.linnaspro.app.ui.version.ServerVer(code = remoteCode, name = remoteName, url = "", notes = ""),
            )
    }

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        Prefs.init(ctx)
        val cfg = UpdateSettingsStore.load()
        if (!cfg.enabled) return Result.success()
        val meta = Prefs.sessionMeta()
        val base = (meta?.get(3) ?: Prefs.get("base_url", "")).trimEnd('/')
        val token = meta?.get(0)?.takeIf { it.isNotBlank() } ?: Prefs.get("token", "")
        if (base.isBlank()) return Result.success()
        val url = (if (base.startsWith("http")) base else "http://$base") + "/api/app/version?refresh=1"
        val req = Request.Builder().url(url).get().apply {
            if (token.isNotBlank()) header("X-Token", token)
        }.build()
        val body = withContext(Dispatchers.IO) {
            runCatching { SharedHttp.client.newCall(req).execute().use { if (it.isSuccessful) it.body?.string() else null } }.getOrNull()
        } ?: return Result.success()
        val ver = runCatching { parseServerVersion(body) }.getOrNull() ?: return Result.success()
        if (ver.code <= 0) return Result.success()
        val local = localVersion()
        if (!shouldNotify(local.first, local.second, ver.code, ver.name)) {
            if (ver.code <= local.second) Prefs.set(KEY_NOTIFIED, "")
            return Result.success()
        }
        if (Prefs.get(KEY_NOTIFIED, "") == ver.code.toString()) return Result.success()
        if (!cfg.notify) return Result.success()
        notifyUpdate(ctx, ver.name, ver.code, ver.notes)
        Prefs.set(KEY_NOTIFIED, ver.code.toString())
        return Result.success()
    }

    private fun localVersion(): Pair<String, Long> = try {
        val info = applicationContext.packageManager.getPackageInfo(applicationContext.packageName, 0)
        val name = info.versionName ?: ""
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
        name to code
    } catch (_: Exception) {
        "" to 0L
    }

    private fun notifyUpdate(ctx: Context, name: String, code: Long, notes: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    ctx.getString(R.string.notify_update_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }
        val open = Intent(ctx, VersionCheckActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val contentIntent = PendingIntent.getActivity(
            ctx,
            0,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val body = notes.lineSequence().map { it.trim().trimStart('-', '·').trim() }
            .firstOrNull { it.isNotBlank() } ?: ctx.getString(R.string.notify_update_body)
        val notification = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(com.linnaspro.app.R.drawable.ic_download)
            .setContentTitle(ctx.getString(R.string.notify_update_title, name))
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(ctx).notify(NOTIFICATION_ID, notification)
    }
}