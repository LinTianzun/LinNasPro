package com.linnaspro.app

import android.content.Context
import com.linnaspro.app.data.AppDatabase
import com.linnaspro.app.data.TransferEntity
import kotlinx.coroutines.runBlocking

/**
 * 统一传输中心:记录「下载 / 打包下载」任务的进度与结果。
 * 与离线缓存(OfflineStore)、上传(UploadService)一起构成传输页三个区。
 * 数据存 Room(transfer 表),每条任务一个主键(任务 id)。
 *
 * Phase C2:存储从 SharedPreferences("linnas_transfer")迁到 Room。
 */
object TransferStore {
    const val ST_QUEUED = "queued"
    const val ST_RUNNING = "running"
    const val ST_PAUSED = "paused"
    const val ST_DONE = "done"
    const val ST_FAILED = "failed"
    const val ST_CANCELLED = "cancelled"

    const val KIND_DOWNLOAD = "download"
    const val KIND_ZIP = "zip"

    data class Item(
        val id: String,
        val title: String,
        val url: String = "",
        val fileName: String = "",
        val kind: String = KIND_DOWNLOAD,
        /** 目标 SAF 目录(空 = 存到应用私有下载目录)。 */
        val treeUri: String = "",
        val total: Long = 0,
        val done: Long = 0,
        val state: String = ST_QUEUED,
        val error: String = "",
        /** 完成后可打开的位置:content:// (SAF) 或 file:// (应用私有)。 */
        val localUri: String = "",
        val mime: String = "",
        val createdAt: Long = System.currentTimeMillis(),
        /** v1.8.1 瞬时速度(B/s),0 = 无数据。 */
        val speedBps: Long = 0,
        /** v1.8.1 最近一次进度更新时间戳(毫秒)。 */
        val updatedAt: Long = 0,
    ) {
        val percent: Int
            get() = when {
                state == ST_DONE -> 100
                total > 0 -> ((done.toDouble() / total) * 100).toInt().coerceIn(0, 100)
                else -> 0
            }
    }

    private val lock = Any()

    private fun dao(ctx: Context) = AppDatabase.get(ctx).transferDao()

    private fun toEntity(i: Item) = TransferEntity(
        id = i.id, title = i.title, url = i.url, fileName = i.fileName, kind = i.kind,
        treeUri = i.treeUri, total = i.total, done = i.done, state = i.state, error = i.error,
        localUri = i.localUri, mime = i.mime, createdAt = i.createdAt,
        speedBps = i.speedBps, updatedAt = i.updatedAt,
    )

    private fun toItem(e: TransferEntity) = Item(
        id = e.id, title = e.title, url = e.url, fileName = e.fileName, kind = e.kind,
        treeUri = e.treeUri, total = e.total, done = e.done, state = e.state, error = e.error,
        localUri = e.localUri, mime = e.mime, createdAt = e.createdAt,
        speedBps = e.speedBps, updatedAt = e.updatedAt,
    )

    fun put(ctx: Context, item: Item) {
        synchronized(lock) { runBlocking { dao(ctx).upsert(toEntity(item)) } }
    }

    fun get(ctx: Context, id: String): Item? =
        synchronized(lock) { runBlocking { dao(ctx).get(id) }?.let(::toItem) }

    fun remove(ctx: Context, id: String) {
        synchronized(lock) { runBlocking { dao(ctx).delete(id) } }
    }

    fun all(ctx: Context): List<Item> =
        runBlocking { dao(ctx).all() }.map(::toItem).sortedByDescending { it.createdAt }

    /** 清掉已完成 / 已取消 / 已失败 的记录。 */
    fun clearFinished(ctx: Context) {
        synchronized(lock) { runBlocking { dao(ctx).clearFinished() } }
    }
}
