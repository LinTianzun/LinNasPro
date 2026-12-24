package com.linnaspro.app

import android.app.Application
import android.content.Intent
import android.os.StrictMode
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import dagger.hilt.android.HiltAndroidApp
import java.io.PrintWriter
import java.io.StringWriter
import kotlin.concurrent.thread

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
            // 内存缓存显式设上限(此前用 Coil 默认值,大屏上容易把可用内存吃满):
            // 取可用内存的 25%,与 Glide/Coil 社区惯例一致。
            .memoryCache(
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            )
            .build()

    override fun onCreate() {
        instance = this
        super.onCreate()

        // task-30:进程起点 + 首帧埋点。放在最前面，越早拿到 Process.getStartUptimeMillis 越接近真实冷启动。
        StartupTrace.onCreate(this)

        // TLS(B6):服务端开启 HTTPS 后,证书是自签的,靠固定指纹(TOFU)验身。
        // 播放器已改走 OkHttp(见 PlayerHttp),由 TlsTrust.configure 给它装信任,
        // 这里再在进程启动时改默认 SSLSocketFactory,兜住其余零散的 HttpsURLConnection 调用;
        // 系统 DownloadManager 是独立进程,下载统一走 TransferService,不受影响。
        runCatching { TlsTrust.applyProcessDefaults() }

        // T1:轻提示统一走 Snackbar(主题取色、不盖底栏);这里注册 Activity 生命周期跟踪,
        // 让业务代码只写 Snack.show(msg) 就能找到当前可见的 Activity。
        Snack.attach(this)

        // B0 度量:只在 debug 构建里把「主线程磁盘 / 网络」违规打进 logcat(带完整堆栈),
        // 给 B4 / B5(启动 IO、Room 主线程查询)提供证据;release 包零开销、不改变行为。
        if (BuildConfig.DEBUG) {
            StrictMode.setThreadPolicy(
                StrictMode.ThreadPolicy.Builder()
                    .detectDiskReads()
                    .detectDiskWrites()
                    .detectNetwork()
                    .penaltyLog()
                    .build(),
            )
            StrictMode.setVmPolicy(
                StrictMode.VmPolicy.Builder()
                    .detectLeakedClosableObjects()
                    .penaltyLog()
                    .build(),
            )
        }
        Prefs.init(applicationContext)

        // 后台定时检查更新（频率 / 仅 Wi-Fi / 通知由用户设置决定）:发现新版本发通知,点击进入检查更新页。
        UpdateCheckWorker.schedule(applicationContext)

        // 评审安全 #6:把旧密钥加密的密文升级到"设备已解锁才能使用"的新密钥。
        // 放后台线程,失败也只是继续用旧密文,不影响启动。
        thread(name = "bio-key-migrate", isDaemon = true) { BiometricGate.migrate(applicationContext) }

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

        // P1-9:进程被杀 / 重启后重建下载队列 —— 内存队列随进程丢失,DB 里 ST_RUNNING / ST_QUEUED
        // 的下载还留在原状态。放后台线程扫一遍重新入队(不能占主线程,TransferStore 走 Room)。
        thread(name = "transfer-restore", isDaemon = true) {
            runCatching {
                kotlinx.coroutines.runBlocking {
                    com.linnaspro.app.transfer.TransferService.restore(applicationContext)
                }
            }
        }

        // B5:离线缓存索引在后台线程预热;主线程(播放 / 打开缓存 / 离线相册)只读索引。
        Thread({
            runCatching { OfflineStore.primeIndex(applicationContext) }
            runCatching { PlaybackStore.primeCache(applicationContext) }
        }, "linnas-offline-index").start()

        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                // 堆栈里的 URL 可能带 ?token= / ?vt=,落盘与展示前先脱敏;
                // 落盘位置也从外部存储改成 filesDir(Android 7-9 上外部私有目录可被其他 App 读)。
                val trace = SecurityRedact.redact(sw.toString())
                java.io.File(filesDir, "crash.txt").writeText("${System.currentTimeMillis()}\n$trace")
                startActivity(Intent(this, CrashActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    putExtra("trace", trace.take(12000))
                })
            } catch (_: Throwable) { }
            prev?.uncaughtException(t, e)
        }
    }
}
