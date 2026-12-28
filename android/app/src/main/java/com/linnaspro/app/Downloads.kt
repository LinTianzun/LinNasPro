package com.linnaspro.app

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment

/** 下载:用系统 DownloadManager(带进度通知),并记录任务供「传输」页展示进度。 */
object Downloads {
    private const val PREF = "linnas_dl"

    data class DTask(val id: Long, val name: String, val done: Long, val total: Long, val status: Int)

    fun enqueue(ctx: Context, url: String, fileName: String, subDir: String = ""): Long {
        val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val safe = fileName.replace('/', '_').replace('\\', '_')
        // dirType 必须是 Environment.DIRECTORY_* 之一；子目录只能放在 subPath 里，
        // 之前把 "Download/..." 整体当 dirType 传入，部分 ROM 会直接拒绝入队。
        val subPath = if (subDir.isBlank()) safe
        else subDir.replace('/', '_').replace('\\', '_') + "/" + safe
        val req = DownloadManager.Request(Uri.parse(url))
            // 系统下载器默认没有设备身份,补齐后不会在设备管理里多出一条。
            .addRequestHeader("X-Device-Id", Prefs.deviceId())
            .addRequestHeader("X-Device-Name", deviceHeaders()["X-Device-Name"] ?: Build.MODEL.ifBlank { "Android" })
            .addRequestHeader(
                "User-Agent",
                DeviceUserAgent.build(Prefs.versionName(), Build.MODEL, Build.VERSION.RELEASE),
            )
            // B7:系统下载器拿不到 OkHttp 拦截器,令牌只能显式加在请求头上。
            .addRequestHeader("X-Token", ServerConfig.sessionToken.ifBlank { ServerConfig.token })
            .setTitle(safe)
            .setMimeType(DownloadMime.of(safe))
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(ctx, Environment.DIRECTORY_DOWNLOADS, subPath)
        val id = dm.enqueue(req)
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val set = sp.getStringSet("ids", HashSet())?.toMutableSet() ?: mutableSetOf()
        set.add("$id|$safe")
        sp.edit().putStringSet("ids", set).apply()
        return id
    }

    fun tasks(ctx: Context): List<DTask> {
        val dm = ctx.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        val raw = sp.getStringSet("ids", HashSet())?.toList() ?: emptyList()
        val out = mutableListOf<DTask>()
        for (item in raw) {
            val parts = item.split('|', limit = 2)
            val id = parts.getOrNull(0)?.toLongOrNull() ?: continue
            val name = parts.getOrNull(1) ?: "file"
            try {
                val cur = dm.query(DownloadManager.Query().setFilterById(id))
                cur?.use { c ->
                    if (c.moveToFirst()) {
                        val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                        val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                        val st = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                        out.add(DTask(id, name, done, total, st))
                    }
                }
            } catch (_: Exception) { }
        }
        return out
    }

    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
