package com.linnaspro.app

import android.app.Application
import android.content.Intent
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import dagger.hilt.android.HiltAndroidApp
import java.io.PrintWriter
import java.io.StringWriter

/** 全局崩溃捕获:把堆栈写到 crash.txt 并弹出可复制的错误页,方便定位闪退。 */
@HiltAndroidApp
class LinNasProApp : Application(), ImageLoaderFactory {
    companion object {
        var instance: LinNasProApp? = null
            private set
    }

    /** 全 App 共用的 Coil 图片加载器:磁盘缓存固定 64MiB,内存缓存保持 Coil 默认策略。 */
    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            // 缩略图请求也携带设备身份,避免服务端把它当成一台新设备。
            // 用共享客户端的 newBuilder 派生:连接池与 Dispatcher 与主客户端共用(AND-P-03)。
            .okHttpClient(
                SharedHttp.client.newBuilder()
                    .addInterceptor(deviceIdentityInterceptor())
                    .build(),
            )
            .diskCache(
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(64L * 1024 * 1024)
                    .build()
            )
            .build()

    override fun onCreate() {
        instance = this
        super.onCreate()
        Prefs.init(applicationContext)

        // App 升级后保险箱需要重新解锁一次(用户明确要求升级算「重新开始」);
        // 升级不改设备标识与登录会话,所以只清内存里的保险箱会话。
        val code = runCatching {
            val info = packageManager.getPackageInfo(packageName, 0)
            if (android.os.Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt() else @Suppress("DEPRECATION") info.versionCode
        }.getOrDefault(0)
        val seen = Prefs.get("vault_last_version_code", "").toIntOrNull() ?: 0
        if (seen != 0 && code != 0 && seen != code) {
            VaultSession.lock()
        }
        if (code != 0) Prefs.set("vault_last_version_code", code.toString())

        // 恢复上次未完成的上传任务(显示为「已暂停」,可在传输页继续续传)。
        com.linnaspro.app.upload.UploadService.restore()

        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                val trace = sw.toString()
                val dir = getExternalFilesDir(null) ?: filesDir
                java.io.File(dir, "crash.txt").writeText("${System.currentTimeMillis()}\n$trace")
                startActivity(Intent(this, CrashActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    putExtra("trace", trace.take(12000))
                })
            } catch (_: Throwable) { }
            prev?.uncaughtException(t, e)
        }
    }
}
