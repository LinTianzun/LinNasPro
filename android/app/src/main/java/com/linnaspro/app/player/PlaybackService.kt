package com.linnaspro.app.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.linnaspro.app.R

/**
 * 后台播放的控制面:由播放器页注册,前台服务通过它遥控播放。
 * 服务不持有播放器实例,避免把 ExoPlayer 的所有权从页面搬走。
 */
class BackgroundPlaybackControls(
    val title: () -> String,
    val isPlaying: () -> Boolean,
    val onToggle: () -> Unit,
    val onStop: () -> Unit,
)

/**
 * 后台音频播放的前台服务(mediaPlayback)。
 *
 * 只做两件事:
 * 1. 把播放页所在进程提升为前台,避免切后台/锁屏后被系统回收导致音频中断;
 * 2. 提供一条常驻通知,可直接暂停/继续或关闭后台播放。
 */
class PlaybackService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        ensureChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> {
                controls?.onToggle()
                refresh()
            }
            ACTION_STOP -> {
                controls?.onStop()
                stopSelf()
            }
            else -> startForeground(NOTIF_ID, buildNotification())
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    /** 播放状态变化后刷新通知(服务未运行时是空操作)。 */
    fun refresh() {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            nm.notify(NOTIF_ID, buildNotification())
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "后台播放", NotificationManager.IMPORTANCE_LOW).apply {
                description = "视频在后台继续播放时显示"
                setShowBadge(false)
            },
        )
    }

    private fun buildNotification(): Notification {
        val playing = controls?.isPlaying() == true
        val title = controls?.title()?.takeIf { it.isNotBlank() } ?: "正在播放"
        val open = PendingIntent.getActivity(
            this,
            0,
            packageManager.getLaunchIntentForPackage(packageName) ?: Intent(),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_player_background)
            .setContentTitle(title)
            .setContentText(if (playing) "正在后台播放 · 点击返回播放页" else "已暂停 · 点击返回播放页")
            .setContentIntent(open)
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, if (playing) "暂停" else "播放", action(ACTION_TOGGLE, 1))
            .addAction(0, "关闭", action(ACTION_STOP, 2))
            .build()
    }

    private fun action(action: String, code: Int): PendingIntent =
        PendingIntent.getService(
            this,
            code,
            Intent(this, PlaybackService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

    companion object {
        const val ACTION_START = "com.linnaspro.app.playback.START"
        const val ACTION_TOGGLE = "com.linnaspro.app.playback.TOGGLE"
        const val ACTION_STOP = "com.linnaspro.app.playback.STOP"
        private const val CHANNEL_ID = "playback"
        private const val NOTIF_ID = 4311

        /** 当前负责遥控的播放页;页面销毁时清空。 */
        @Volatile
        var controls: BackgroundPlaybackControls? = null

        @Volatile
        private var instance: PlaybackService? = null

        fun start(ctx: Context) {
            val intent = Intent(ctx, PlaybackService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(intent) else ctx.startService(intent)
        }

        fun stop(ctx: Context) {
            controls = null
            runCatching { ctx.stopService(Intent(ctx, PlaybackService::class.java)) }
            runCatching {
                androidx.core.app.NotificationManagerCompat.from(ctx).cancel(NOTIF_ID)
            }
        }

        /** 播放/暂停状态变了,刷新通知(服务未启动时什么都不做)。 */
        fun refresh(@Suppress("UNUSED_PARAMETER") ctx: Context) {
            instance?.refresh()
        }
    }
}
