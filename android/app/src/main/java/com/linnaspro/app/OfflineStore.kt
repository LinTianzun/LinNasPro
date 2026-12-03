package com.linnaspro.app

import android.content.Context
import com.linnaspro.app.data.AppDatabase
import com.linnaspro.app.data.OfflineEntity
import kotlinx.coroutines.runBlocking
import java.io.File
import java.security.MessageDigest

/**
 * 离线缓存登记表:把服务器上的文件下载到本机,按 vpath 记录进度与状态。
 * 数据存 Room(offline 表),文件存 getExternalFilesDir("offline")。
 *
 * Phase C2:存储从 SharedPreferences("linnas_offline")迁到 Room;文件逻辑(dir/localFile/
 * fileFor/partFor/fileName/stableId)不变。
 *
 * C2 起这张表同时充当下载队列:status + [Item.addedAt] 排序即队列顺序,
 * [Item.lastAccess] 供容量超限时按「最久未访问」清理。
 */
object OfflineStore {
    private val lock = Any()

    const val ST_QUEUED = "queued"
    const val ST_DOWNLOADING = "downloading"
    const val ST_PAUSED = "paused"
    const val ST_DONE = "done"
    const val ST_FAILED = "failed"

    data class Item(
        val vpath: String,
        val name: String,
        val size: Long,
        val bytes: Long,
        val status: String,
        val msg: String = "",
        val taskId: String = "",
        /** v1.8.1 瞬时速度(B/s)。 */
        val speedBps: Long = 0,
        /** v1.8.1 缓存文件另存到用户下载目录后的 content:// 地址(空 = 只在应用内)。 */
        val savedUri: String = "",
        /** C2:入队时间(毫秒),队列按它先进先出。 */
        val addedAt: Long = 0L,
        /** C2:最近一次访问时间(毫秒),超出容量上限时按它从旧到新清理。 */
        val lastAccess: Long = 0L,
    ) {
        val percent: Int
            get() = if (size > 0) ((bytes.toDouble() / size) * 100).toInt().coerceIn(0, 100) else 0
    }

    fun dir(ctx: Context): File {
        val parent = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        return File(parent, "offline").apply {
            if (!exists() && !mkdirs()) throw IllegalStateException(ctx.getString(R.string.ui_couldn_t_create_the_offline))
            if (!isDirectory) throw IllegalStateException(ctx.getString(R.string.ui_the_offline_cache_path_isn))
        }
    }

    /** 已下载完成的本地文件(未完成返回 null)。[touch] 为 true 时刷新最近访问时间(离线播放)。 */
    fun localFile(ctx: Context, vpath: String?, touch: Boolean = false): File? {
        if (vpath.isNullOrBlank()) return null
        val it = get(ctx, vpath) ?: return null
        if (it.status != ST_DONE) return null
        val f = fileFor(ctx, vpath)
        val hit = if (f.isFile && f.length() == it.size) f else null
        if (hit != null && touch) touch(ctx, vpath)
        return hit
    }

    /**
     * 批量取已下载完成的本地文件(图片列表等一次性映射用),只查一次表。
     * 返回 vpath → 文件;未命中、状态不是 DONE 或文件已被删的 vpath 不出现在结果里。
     */
    fun localFiles(ctx: Context, vpaths: List<String>): Map<String, File> {
        if (vpaths.isEmpty()) return emptyMap()
        val wanted = vpaths.filter { it.isNotBlank() }.toHashSet()
        if (wanted.isEmpty()) return emptyMap()
        val result = HashMap<String, File>(wanted.size)
        try {
            for (e in runBlocking { dao(ctx).allOrdered() }) {
                if (e.status != ST_DONE || e.vpath !in wanted) continue
                val f = fileFor(ctx, e.vpath)
                if (f.isFile && f.length() == e.size) result[e.vpath] = f
            }
        } catch (_: Exception) {
            return emptyMap()
        }
        return result
    }

    /** 刷新最近访问时间(离线播放 / 打开缓存文件),供容量超限时的 LRU 清理使用。 */
    fun touch(ctx: Context, vpath: String?) {
        if (vpath.isNullOrBlank()) return
        synchronized(lock) { runBlocking { dao(ctx).touch(vpath, System.currentTimeMillis()) } }
    }

    fun fileFor(ctx: Context, vpath: String): File = File(dir(ctx), fileName(vpath))

    fun partFor(ctx: Context, vpath: String): File = File(dir(ctx), fileName(vpath) + ".part")

    private fun fileName(vpath: String): String {
        val base = vpath.substringAfterLast('/').replace(Regex("[^\\w.\\-]"), "_")
            .ifBlank { "file" }.take(120)
        return stableId(vpath) + "_" + base
    }

    internal fun stableId(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun dao(ctx: Context) = AppDatabase.get(ctx).offlineDao()

    private fun toEntity(item: Item) = OfflineEntity(
        vpath = item.vpath, name = item.name, size = item.size, bytes = item.bytes,
        status = item.status, msg = item.msg, taskId = item.taskId,
        speedBps = item.speedBps, savedUri = item.savedUri,
        addedAt = item.addedAt, lastAccess = item.lastAccess,
    )

    private fun toItem(e: OfflineEntity) = Item(
        vpath = e.vpath, name = e.name, size = e.size, bytes = e.bytes,
        status = e.status, msg = e.msg, taskId = e.taskId,
        speedBps = e.speedBps, savedUri = e.savedUri,
        addedAt = e.addedAt, lastAccess = e.lastAccess,
    )

    /** 补齐时间戳:更新进度时沿用旧记录的 addedAt/lastAccess,新记录取当前时间。 */
    private fun stamp(item: Item, current: OfflineEntity?): Item {
        val now = System.currentTimeMillis()
        val addedAt = item.addedAt.takeIf { it > 0L } ?: current?.addedAt?.takeIf { it > 0L } ?: now
        val lastAccess = item.lastAccess.takeIf { it > 0L } ?: current?.lastAccess?.takeIf { it > 0L } ?: now
        return item.copy(addedAt = addedAt, lastAccess = lastAccess)
    }

    fun put(ctx: Context, item: Item) {
        synchronized(lock) {
            runBlocking {
                val current = dao(ctx).get(item.vpath)
                dao(ctx).upsert(toEntity(stamp(item, current)))
            }
        }
    }

    fun putDurable(ctx: Context, item: Item): Boolean =
        synchronized(lock) {
            // Room 写入本身即同步落盘(事务提交即持久),无需 commit 区分。
            runBlocking {
                val current = dao(ctx).get(item.vpath)
                dao(ctx).upsert(toEntity(stamp(item, current)))
            }
            true
        }

    fun updateIfStatus(
        ctx: Context,
        item: Item,
        expectedStatus: String,
        expectedTaskId: String? = null,
    ): Boolean =
        synchronized(lock) {
            val current = runBlocking { dao(ctx).get(item.vpath) } ?: return@synchronized false
            if (current.status != expectedStatus) return@synchronized false
            if (expectedTaskId != null && current.taskId != expectedTaskId) return@synchronized false
            runBlocking { dao(ctx).upsert(toEntity(stamp(item, current))) }
            true
        }

    fun isStatus(ctx: Context, vpath: String, status: String): Boolean =
        synchronized(lock) { runBlocking { dao(ctx).get(vpath) }?.status == status }

    fun get(ctx: Context, vpath: String): Item? =
        synchronized(lock) { runBlocking { dao(ctx).get(vpath) }?.let(::toItem) }

    /** 全部缓存记录,按入队时间排序(下载队列顺序)。 */
    fun all(ctx: Context): List<Item> =
        runBlocking { dao(ctx).allOrdered() }.map(::toItem)

    /** 删除记录与文件。 */
    fun remove(ctx: Context, vpath: String) {
        synchronized(lock) {
            runBlocking { dao(ctx).delete(vpath) }
            fileFor(ctx, vpath).delete()
            partFor(ctx, vpath).delete()
        }
    }

    /** 清理所有记录(不动已下载文件之外的其它数据)。 */
    fun clearAll(ctx: Context) = synchronized(lock) { runBlocking { dao(ctx).clearAll() } }

    fun totalBytes(ctx: Context): Long = runBlocking { dao(ctx).totalBytes() }

    /** 已占用的离线缓存容量(完成项按最终大小,未完成项按已下载字节)。 */
    fun usedBytes(ctx: Context): Long = runBlocking { dao(ctx).usedBytes() }

    /**
     * 容量超限清理:按最近访问时间从旧到新删除已完成的缓存,
     * 直到占用降到上限的 90% 以下。返回删除的条目数;未超限返回 0。
     */
    fun trimTo(ctx: Context, limitBytes: Long): Int {
        if (limitBytes <= 0L) return 0
        synchronized(lock) {
            var used = runBlocking { dao(ctx).usedBytes() }
            if (used <= limitBytes) return 0
            // 低于 90%:留出余量,避免每下一点就触发一次清理。
            val target = limitBytes - limitBytes / 10
            var removed = 0
            for (e in runBlocking { dao(ctx).doneByLastAccess() }) {
                if (used <= target) break
                runCatching { fileFor(ctx, e.vpath).delete() }
                runBlocking { dao(ctx).delete(e.vpath) }
                used -= e.size.coerceAtLeast(0L)
                removed++
            }
            return removed
        }
    }
}
