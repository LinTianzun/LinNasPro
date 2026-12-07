package com.linnaspro.app.backup

import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.net.Uri
import android.provider.MediaStore
import com.linnaspro.app.R
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.linnaspro.app.LinNasProClient
import com.linnaspro.app.Prefs
import com.linnaspro.app.devices
import com.linnaspro.app.ServerConfig
import java.util.concurrent.TimeUnit
import com.linnaspro.app.upload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import com.linnaspro.app.backupCommand
import com.linnaspro.app.backupExists
import com.linnaspro.app.backupPrefs
import com.linnaspro.app.backupReport
import com.linnaspro.app.backupSave
import com.linnaspro.app.ls
import com.linnaspro.app.mkdir

/** 相册自动备份(M4)。配置存 SharedPreferences。 */
object BackupConfig {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("linnas_backup", Context.MODE_PRIVATE)

    fun enabled(ctx: Context) = sp(ctx).getBoolean("enabled", false)
    fun setEnabled(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("enabled", v).apply()

    /**
     * 本机在备份设置里的命名(首页「照片备份」只显示这一台,用它当设备名)。
     * 默认机型名,与服务端记录的默认 X-Device-Name 一致;用户改过则用本地命名。
     */
    fun deviceName(ctx: Context): String =
        resolveDeviceName(deviceAlias(ctx), sp(ctx).getString("device_name", null), defaultDeviceName())

    /**
     * 协议头 `X-Device-Name` 用的名字:**本地命名 > 机型名**,不含设备管理别名。
     *
     * 别名是给人看的展示名(中文 / emoji / 超长都合法),而 HTTP 头值必须是 ASCII,
     * OkHttp 遇到非 ASCII 头值会直接抛异常 —— 之前用 [deviceName] 拼头,用户在设备管理里
     * 给本机起中文名后整个 App 就「连不上服务器」。这里再做一次 ASCII 过滤兜底:
     * 非 ASCII 字符替换成 `-`,连续空白折叠,超长截断到 60 字符,结果为空回落机型名。
     */
    fun headerDeviceName(ctx: Context): String {
        val raw = sp(ctx).getString("device_name", null)?.trim().orEmpty()
        val cleaned = sanitizeHeaderName(raw)
        return cleaned.ifEmpty { sanitizeHeaderName(defaultDeviceName()).ifEmpty { "Android" } }
    }

    /** 把头值洗成 ASCII 安全串:非 ASCII → 空格,折叠空白,去首尾,限长 60。 */
    internal fun sanitizeHeaderName(raw: String): String {
        // 非 ASCII → 空格(而不是 '-'):「Xiaomi 14 客厅」→「Xiaomi 14」,不会粘成一个怪词。
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            sb.append(if (ch.code in 0x20..0x7e) ch else ' ')
        }
        return sb.toString()
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(60)
            .trim()
    }

    /** 设备管理里的本机别名(`/api/devices` 中本机 id 对应项的 alias);空串表示未在设备管理里命名。 */
    fun deviceAlias(ctx: Context): String = sp(ctx).getString("device_alias", "").orEmpty().trim()

    fun setDeviceAlias(ctx: Context, v: String) = sp(ctx).edit().putString("device_alias", v.trim()).apply()

    /**
     * 设备名取值的唯一口径:**设备管理里的本机别名 > 本页历史本地命名 > 机型名**。
     * 请求头 `X-Device-Name` 与备份设置展示都走它,避免两处不一致导致服务端把本机当成新设备。
     */
    /**
     * 服务端设备记录里「本机」的 id。
     *
     * 服务端 `devices.go` 的 deviceIdentity 对带 X-Device-Id 的请求算 key = `did:<本机 deviceId>`,
     * 再用 `sha256(key)` 前 6 字节转 hex 当展示 id;这里用同一算法复算,才能精确命中本机那条记录。
     * (此前直接拿 `Prefs.deviceId()` 去比 `Device.id` 永远不相等,所以别名一直读不到。)
     */
    internal fun expectedServerDeviceId(localDeviceId: String): String {
        val src = "did:" + localDeviceId.trim()
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(src.toByteArray(Charsets.UTF_8))
        return digest.take(6).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }

    internal fun resolveDeviceName(alias: String?, local: String?, fallback: String): String =
        alias?.trim()?.takeIf { it.isNotEmpty() }
            ?: local?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallback.trim().ifEmpty { "Android" }

    fun setDeviceName(ctx: Context, v: String) = sp(ctx).edit().putString("device_name", v.trim()).apply()

    /** 上报给服务端的默认设备名(与请求头 X-Device-Name 同源)。 */
    fun defaultDeviceName(): String = android.os.Build.MODEL?.trim().orEmpty().ifBlank { "Android" }

    fun targetDir(ctx: Context) = sp(ctx).getString("dir", "/lib1/手机备份") ?: "/lib1/手机备份"
    fun setTargetDir(ctx: Context, v: String) = sp(ctx).edit().putString("dir", v).apply()

    /** 统一目录写法(补前导斜杠、去重复/尾随斜杠),避免因多一个斜杠误判「目录变化」。 */
    fun normalizeDir(dir: String): String {
        val t = dir.trim().replace('\\', '/')
        if (t.isEmpty()) return "/lib1/手机备份"
        return "/" + t.trim('/').replace(Regex("/+"), "/")
    }

    fun wifiOnly(ctx: Context) = sp(ctx).getBoolean("wifi_only", true)
    fun setWifiOnly(ctx: Context, v: Boolean) = sp(ctx).edit().putBoolean("wifi_only", v).apply()

    /** 上次成功备份的媒体 DATE_ADDED(秒)。 */
    fun lastTs(ctx: Context) = sp(ctx).getLong("last_ts", 0L)
    fun setLastTs(ctx: Context, v: Long) = sp(ctx).edit().putLong("last_ts", v).apply()

    fun lastResult(ctx: Context) = sp(ctx).getString("last_result", "尚未备份") ?: "尚未备份"
    fun setLastResult(ctx: Context, v: String) = sp(ctx).edit().putString("last_result", v).apply()

    fun uploadedCount(ctx: Context) = sp(ctx).getInt("count", 0)
    fun addUploaded(ctx: Context, n: Int) =
        sp(ctx).edit().putInt("count", uploadedCount(ctx) + n).apply()

    // ---- v1.8.0 逐文件去重:记录已上传文件的指纹,避免重复备份 ----
    private const val K_UPLOADED = "uploaded_keys"
    private const val K_DIR_AT_LAST = "dir_at_last"

    /** 已备份文件指纹集合(名称|大小|创建时间)。 */
    fun uploadedKeys(ctx: Context): MutableSet<String> =
        HashSet(sp(ctx).getStringSet(K_UPLOADED, emptySet()) ?: emptySet())

    fun isUploaded(ctx: Context, key: String): Boolean = uploadedKeys(ctx).contains(key)

    fun markUploaded(ctx: Context, key: String) {
        val set = uploadedKeys(ctx)
        set.add(key)
        sp(ctx).edit().putStringSet(K_UPLOADED, set).apply()
    }

    /** 批量合并指纹(从服务端恢复时用,避免逐个写盘)。 */
    fun mergeUploaded(ctx: Context, keys: Collection<String>) {
        if (keys.isEmpty()) return
        val set = uploadedKeys(ctx)
        set.addAll(keys)
        sp(ctx).edit().putStringSet(K_UPLOADED, set).apply()
    }

    fun uploadedKeyCount(ctx: Context): Int = uploadedKeys(ctx).size

    fun uploadedNames(ctx: Context): List<String> =
        uploadedKeys(ctx).map { it.substringBefore('|') }.distinct().sorted()

    fun clearUploaded(ctx: Context) = sp(ctx).edit().remove(K_UPLOADED).apply()

    fun dirAtLast(ctx: Context) = sp(ctx).getString(K_DIR_AT_LAST, "") ?: ""
    fun setDirAtLast(ctx: Context, v: String) = sp(ctx).edit().putString(K_DIR_AT_LAST, v).apply()
}

/** 调度器。 */
object PhotoBackupScheduler {
    private const val WORK = "photo_backup_periodic"

    /**
     * 相册备份的约束。AND-P-02:补上「电量不低」——备份会把手机相册持续上传几个小时,
     * 原来只限制网络类型,低电量时也会启动,在低端机上很容易把电量耗到底。
     * 只在电量低时推迟,充电中或电量正常时照常执行;手动「立即备份」与前台备份不走这里。
     */
    private fun constraints(ctx: Context) = constraintsFor(BackupConfig.wifiOnly(ctx))

    /** 约束构造(抽成纯函数便于单测:`wifiOnly` 决定网络类型,电量低时一律推迟)。 */
    internal fun constraintsFor(wifiOnly: Boolean) = Constraints.Builder()
        .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
        .setRequiresBatteryNotLow(true)
        .build()

    fun schedule(ctx: Context) {
        val req = PeriodicWorkRequestBuilder<PhotoBackupWorker>(6, TimeUnit.HOURS)
            .setConstraints(constraints(ctx))
            .build()
        WorkManager.getInstance(ctx)
            .enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    fun cancel(ctx: Context) {
        WorkManager.getInstance(ctx).cancelUniqueWork(WORK)
    }

    fun runNow(ctx: Context) {
        val req = OneTimeWorkRequestBuilder<PhotoBackupWorker>()
            .setConstraints(constraints(ctx))
            .build()
        WorkManager.getInstance(ctx).enqueue(req)
    }
}

/**
 * 轻量命令检查 worker(15min 周期):后台无常驻长连接,靠它轮询服务端下发的
 * 远程控制指令,保证「Web 点暂停 / 重试」最坏 ≤15min 生效;前台打开 App 时由
 * 任务中心 SSE 即时触发,不必等这个周期。
 *  - paused  → 取消在跑的备份 unique work(下次 run 开始也会因 paused 跳过)
 *  - resume / retry → runNow() 立即续跑
 */
object BackupCommandScheduler {
    private const val WORK = "backup_command_periodic"
    private const val SP = "linnas_backup_cmd"
    private const val K_LAST_AT = "last_control_at"

    private fun sp(ctx: Context) = ctx.getSharedPreferences(SP, Context.MODE_PRIVATE)

    /** 上次已处理的指令时间,避免重复执行同一条粘滞指令。 */
    fun lastHandledAt(ctx: Context): Long = sp(ctx).getLong(K_LAST_AT, 0L)
    fun setLastHandledAt(ctx: Context, v: Long) = sp(ctx).edit().putLong(K_LAST_AT, v).apply()

    fun schedule(ctx: Context) {
        // B4:原来 CONNECTED 让蜂窝也会跑 + 无退避;改为仅在非计费网络、电量不低时跑,
        // 并给失败加指数退避,避免弱网下 15 分钟一次无谓唤醒与流量。
        val req = PeriodicWorkRequestBuilder<BackupCommandWorker>(15, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.UNMETERED)
                    .setRequiresBatteryNotLow(true)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(ctx)
            .enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.UPDATE, req)
    }

    fun cancel(ctx: Context) {
        WorkManager.getInstance(ctx).cancelUniqueWork(WORK)
    }
}

/** 周期拉取远程控制指令并执行(暂停 / 续跑)。 */
class BackupCommandWorker(appContext: Context, params: WorkerParameters) : Worker(appContext, params) {
    override fun doWork(): Result {
        val ctx = applicationContext
        Prefs.init(ctx)
        if (ServerConfig.baseUrl.isBlank()) return Result.success()

        val client = LinNasProClient()
        val cmd = runCatching { client.backupCommand() }.getOrNull() ?: return Result.success()
        // 已处理过这条指令(按 controlAt 去重),跳过。
        if (cmd.controlAt <= BackupCommandScheduler.lastHandledAt(ctx)) return Result.success()
        BackupCommandScheduler.setLastHandledAt(ctx, cmd.controlAt)

        when (cmd.control) {
            "paused" -> PhotoBackupScheduler.cancel(ctx)
            "resume", "retry" -> PhotoBackupScheduler.runNow(ctx)
        }
        return Result.success()
    }
}

/** 扫描 MediaStore 中新增的照片/视频并上传。 */
class PhotoBackupWorker(appContext: Context, params: WorkerParameters) : Worker(appContext, params) {

    private data class MediaItem(
        val uri: Uri,
        val displayName: String,
        val size: Long,
        val dateAdded: Long,
    ) {
        /** 去重指纹:同名同大小同创建时间视为同一张。 */
        val key: String get() = "$displayName|$size|$dateAdded"
    }

    override fun doWork(): Result {
        val ctx = applicationContext
        Prefs.init(ctx)
        if (!BackupConfig.enabled(ctx)) return Result.success()
        if (ServerConfig.baseUrl.isBlank()) {
            BackupConfig.setLastResult(ctx, "未连接服务器")
            return Result.success()
        }

        val client = LinNasProClient()

        // 设备名以「设备管理」里的本机命名为准(请求头 X-Device-Name 同源),避免本机被当成新设备。
        runCatching {
            val all = client.devices()
            val selfId = BackupConfig.expectedServerDeviceId(Prefs.deviceId())
            (all.firstOrNull { it.id == selfId }
                ?: all.firstOrNull { it.name == BackupConfig.defaultDeviceName() })?.alias.orEmpty()
        }.onSuccess { if (it.isNotBlank()) BackupConfig.setDeviceAlias(ctx, it) }

        // 先拉远程控制指令:被其他设备暂停时本次不跑(任务中心已投影为 paused),
        // 避免「Web 点暂停 → Android 仍整轮扫描上传」。
        val cmd = runCatching { client.backupCommand() }.getOrNull()
        if (cmd != null && cmd.control == "paused") {
            BackupConfig.setLastResult(ctx, "已暂停(其他设备控制)")
            return Result.success()
        }

        var dir = BackupConfig.normalizeDir(BackupConfig.targetDir(ctx))

        // 先从服务端恢复备份偏好:重装/清数据后目录不再退回默认,指纹也不会丢。
        val remote = runCatching { client.backupPrefs() }.getOrNull()
        if (remote != null) {
            if (remote.dir.isNotBlank()) dir = BackupConfig.normalizeDir(remote.dir)
            if (remote.keys.isNotEmpty()) BackupConfig.mergeUploaded(ctx, remote.keys)
            if (remote.lastTs > BackupConfig.lastTs(ctx)) BackupConfig.setLastTs(ctx, remote.lastTs)
        }
        BackupConfig.setTargetDir(ctx, dir)

        // 只有本机明确记录过旧目录且确实变化时才清空指纹;
        // 首次安装(dirAtLast 为空)时保留刚从服务端恢复的指纹。
        val lastDir = BackupConfig.dirAtLast(ctx)
        if (lastDir.isNotEmpty() && lastDir != dir) {
            BackupConfig.clearUploaded(ctx)
            runCatching { client.backupSave(dir = dir, clearKeys = true) }
        } else {
            runCatching { client.backupSave(dir = dir) }
        }
        BackupConfig.setDirAtLast(ctx, dir)

        // 确保目标目录存在(已存在会报错,忽略)
        try { client.mkdir(dir) } catch (_: Exception) { }

        val limit = 100
        var lastTs = BackupConfig.lastTs(ctx)
        val items = queryNewMedia(ctx, lastTs, limit)
        val queryError = lastQueryError
        if (items.isEmpty() && queryError != null) {
            BackupConfig.setLastResult(ctx, ctx.getString(R.string.backup_query_failed, queryError))
            reportBackup(ctx, client, dir, 0, 0, 0, state = "failed", total = 0)
            return Result.retry()
        }
        if (items.isEmpty()) {
            BackupConfig.setLastResult(ctx, "无新增照片/视频")
            reportBackup(ctx, client, dir, 0, 0, 0, state = "done", total = 0)
            return Result.success()
        }

        // 目标目录已有同名同大小文件 → 直接跳过。
        // 即使本机指纹因重装/清数据丢失,也不会把同一批照片再传一遍。
        val existing = runCatching {
            client.ls(dir).entries.filter { !it.isDir }.associate { it.name to it.size }
        }.getOrDefault(emptyMap())

        // 根层未命中时,再查服务端索引:备份目录任意子目录已有同名同大小文件也跳过。
        // 用户把照片整理进 backup/other/ 后,根层判断会失效,这里避免又备份一份。
        val deepExisting = HashSet<String>() // "名称|大小"
        val pending = items.filter { it.size > 0 && existing[it.displayName] != it.size }
        for (chunk in pending.chunked(200)) {
            val flags = runCatching {
                client.backupExists(dir, chunk.map { it.displayName to it.size })
            }.getOrDefault(emptyList())
            chunk.forEachIndexed { i, item ->
                if (flags.getOrElse(i) { false }) deepExisting.add("${item.displayName}|${item.size}")
            }
        }

        var uploaded = 0
        var skipped = 0
        var failed = 0
        val total = items.size
        val newKeys = mutableListOf<String>()
        var sinceCheck = 0
        var consecutiveFail = 0
        var pausedRemote = false
        // 评审 P1:以前单张失败也把 lastTs 推到这张之后 → 这张永远不会再被扫到。
        // 现在「出现第一张失败」就冻结水位线:失败之后的成功项靠 isUploaded 指纹避免重传,
        // 下次运行会从失败那张重新开始。
        var stalled = false
        for (item in items) {
            // 已备份过的直接跳过,不重复上传
            if (BackupConfig.isUploaded(ctx, item.key)) {
                if (!stalled) lastTs = maxOf(lastTs, item.dateAdded)
                continue
            }
            // 每 ~10 张拉一次远程控制指令:Web 点暂停后 ≤10 张内停(不删已传,续跑不重传)。
            if (++sinceCheck >= 10) {
                sinceCheck = 0
                val c = runCatching { client.backupCommand() }.getOrNull()
                if (c != null && c.control == "paused") {
                    pausedRemote = true
                    break
                }
                // 运行中增量进度上报(投影为 photo_backup 任务,Web 实时可见)。
                reportBackup(ctx, client, dir, uploaded, skipped, failed, state = "running", total = total)
            }
            try {
                // 有些 provider 的 SIZE 为空/0,用文件描述符补一个准确大小
                var size = item.size
                if (size <= 0) {
                    size = ctx.contentResolver.openAssetFileDescriptor(item.uri, "r")
                        ?.use { it.length } ?: -1L
                }
                if (size <= 0) {
                    // 读不到文件大小(云相册占位、provider 异常等):算「跳过」而不是「失败」。
                    // 计成失败会让首页一直挂着「有失败」,而且下次重跑还是同一张,永远好不了。
                    skipped++
                    if (!stalled) lastTs = maxOf(lastTs, item.dateAdded)
                    continue
                }
                if (existing[item.displayName] == size ||
                    deepExisting.contains("${item.displayName}|$size")
                ) {
                    BackupConfig.markUploaded(ctx, item.key)
                    newKeys += item.key
                    skipped++
                    if (!stalled) lastTs = maxOf(lastTs, item.dateAdded)
                    continue
                }
                val factory = {
                    ctx.contentResolver.openInputStream(item.uri)
                        ?: throw java.io.IOException("无法读取 ${item.displayName}")
                }
                // upload 为 suspend(限速用 delay 非阻塞):WorkManager 线程只做桥接,
                // 实际上传跑在 IO 线程,delay 让出的是 IO 线程而非工作线程。
                runBlocking { withContext(Dispatchers.IO) { client.upload(factory, size, item.displayName, dir, rateLimit = { com.linnaspro.app.upload.UploadService.limitBytesPerSec() }) } }
                BackupConfig.markUploaded(ctx, item.key)
                newKeys += item.key
                uploaded++
                consecutiveFail = 0
                if (!stalled) lastTs = maxOf(lastTs, item.dateAdded)
                BackupConfig.setLastTs(ctx, lastTs) // 逐条前移,避免失败重传
            } catch (e: LinNasProClient.UploadInterrupted) {
                // 任务中心远程暂停:已传的逐条前移保留,本次不计失败、下次续跑。
                BackupConfig.setLastTs(ctx, lastTs)
                runCatching { client.backupSave(addKeys = newKeys, lastTs = lastTs) }
                BackupConfig.setLastResult(
                    ctx,
                    "已暂停(其他设备控制),本次已上传 %d 张,跳过 %d 张".format(uploaded, skipped),
                )
                reportBackup(ctx, client, dir, uploaded, skipped, failed, state = "paused", total = total)
                return Result.success()
            } catch (e: Exception) {
                failed++
                // 不推进 lastTs:这一张下次还要重试(见上面 stalled 的说明)。
                stalled = true
                // 单张失败不整批停:继续后面的照片;连续 3 张都失败(多半是网络/服务端挂了)才停,
                // 下次从 lastTs 续跑。以前一张失败就 break,导致这一批永远停在同一个文件上。
                if (++consecutiveFail >= 3) break
                continue
            }
        }
        BackupConfig.setLastTs(ctx, lastTs)
        if (uploaded > 0) BackupConfig.addUploaded(ctx, uploaded)
        // 新指纹与游标回写服务端,重装 App 后可直接续跑。
        runCatching { client.backupSave(addKeys = newKeys, lastTs = lastTs) }
        if (pausedRemote) {
            // 循环内检测到远程暂停:已传的逐条前移保留,本次不计失败,置 paused 终态。
            BackupConfig.setLastResult(
                ctx,
                "已暂停(其他设备控制),本次已上传 %d 张,跳过 %d 张".format(uploaded, skipped),
            )
            reportBackup(ctx, client, dir, uploaded, skipped, failed, state = "paused", total = total)
            return Result.success()
        }
        BackupConfig.setLastResult(
            ctx,
            "本次上传 %d 张,跳过 %d 张,失败 %d 张,已记录 %d 个文件(%s)".format(
                uploaded, skipped, failed, BackupConfig.uploadedKeyCount(ctx),
                java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
                    .format(java.util.Date())
            )
        )
        reportBackup(ctx, client, dir, uploaded, skipped, failed, state = if (failed > 0) "failed" else "done", total = total)
        return if (failed > 0) Result.retry() else Result.success()
    }

    /** 把本次结果上报服务端,供 Web 设备页汇总多台设备的备份状态。失败不影响备份。 */
    private fun reportBackup(
        ctx: Context,
        client: LinNasProClient,
        dir: String,
        uploaded: Int,
        skipped: Int,
        failed: Int,
        state: String = "",
        total: Int = 0,
    ) {
        runCatching {
            client.backupReport(
                enabled = BackupConfig.enabled(ctx),
                wifiOnly = BackupConfig.wifiOnly(ctx),
                dir = dir,
                result = BackupConfig.lastResult(ctx),
                uploaded = uploaded,
                skipped = skipped,
                failed = failed,
                keys = BackupConfig.uploadedKeyCount(ctx),
                lastTs = BackupConfig.lastTs(ctx),
                state = state,
                total = total,
            )
        }
    }

    /** 上一次 [queryNewMedia] 的错误(为 null 表示正常)。查询失败必须让上层看见,否则会「一张没备份却报成功」。 */
    private var lastQueryError: String? = null

    private fun queryNewMedia(ctx: Context, sinceSec: Long, limit: Int): List<MediaItem> {
        lastQueryError = null
        val out = mutableListOf<MediaItem>()
        val collections = listOf(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
        )
        for (col in collections) {
            val projection = arrayOf(
                MediaStore.MediaColumns._ID,
                MediaStore.MediaColumns.DISPLAY_NAME,
                MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_ADDED,
            )
            // 评审 #23:不备份系统截图与下载目录(它们不是"照片",而且常含别人发来的敏感图)。
            // 评审 P1:RELATIVE_PATH 是 API 29 才有的列,minSdk 24 的 Android 7–9 上拿它查询会抛
            // IllegalArgumentException,被下面的 catch 吞掉 → 整机相册备份「静默成功」。所以按版本分支:
            // 29+ 用相对路径过滤;24–28 退回 DATA(绝对路径)过滤,老系统上 DATA 一定存在。
            val selection: String
            val args: Array<String>
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                selection = "${MediaStore.MediaColumns.DATE_ADDED} >= ?" +
                    " AND (" + MediaStore.MediaColumns.RELATIVE_PATH + " IS NULL" +
                    " OR (" + MediaStore.MediaColumns.RELATIVE_PATH + " NOT LIKE ?" +
                    " AND " + MediaStore.MediaColumns.RELATIVE_PATH + " NOT LIKE ?))"
                args = arrayOf(sinceSec.toString(), "Screenshots%", "Download%")
            } else {
                @Suppress("DEPRECATION")
                val data = MediaStore.MediaColumns.DATA
                selection = "${MediaStore.MediaColumns.DATE_ADDED} >= ?" +
                    " AND (" + data + " IS NULL" +
                    " OR (" + data + " NOT LIKE ?" +
                    " AND " + data + " NOT LIKE ?))"
                args = arrayOf(sinceSec.toString(), "%/Screenshots/%", "%/Download/%")
            }
            val sort = "${MediaStore.MediaColumns.DATE_ADDED} ASC"
            try {
                ctx.contentResolver.query(col, projection, selection, args, sort)?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getLong(0)
                        val name = c.getString(1) ?: "media_$id"
                        val size = c.getLong(2)
                        val ts = c.getLong(3)
                        out.add(MediaItem(ContentUris.withAppendedId(col, id), name, size, ts))
                    }
                }
            } catch (e: Exception) {
                // 权限缺失 / 列不存在 / provider 异常:记下来让上层报错重试,不再静默假装备份成功。
                lastQueryError = "${col.lastPathSegment}: ${e.javaClass.simpleName} ${e.message ?: ""}".trim()
                android.util.Log.w("PhotoBackup", "query media failed (API ${Build.VERSION.SDK_INT})", e)
            }
        }
        return out.sortedBy { it.dateAdded }.take(limit)
    }
}
