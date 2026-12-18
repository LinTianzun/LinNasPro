package com.linnaspro.app

import android.content.Context
import com.linnaspro.app.data.AppDatabase
import com.linnaspro.app.data.PlaybackEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * 续播记忆:记录每个视频(按 vpath 键)上次播放位置,存在手机本地。
 * 位置 > 10 秒且距结尾 > 30 秒才记为"可续播"。
 *
 * Phase C2:存储从 SharedPreferences("linnas_playback")迁到 Room([PlaybackEntity] / playback 表)。
 * 公开 API 不变(save/position/remainingMin/clear),内部改走 Room 单例。
 */
object PlaybackStore {
    private fun dao(ctx: Context) = AppDatabase.get(ctx).playbackDao()

    /**
     * 异步写入用的作用域。
     *
     * `limitedParallelism(1)` 把并发度压到 1,写入按提交顺序 FIFO 执行——
     * 否则同一视频「先提交旧位置、后提交新位置」的两个协程可能乱序落库,
     * 把进度盖回旧的。用 IO 调度器保证不占用主线程。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val writeScope =
        CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))

    /**
     * 异步保存进度:调用方(主线程的 5 秒节拍器)只投递任务,不等磁盘。
     *
     * 播放器里每 5 秒一次的进度保存原来走 [save] → `runBlocking` 写 Room,
     * 等于主线程周期性地阻塞在 SQLite 上,正好压在进度条动画与手势响应上。
     */
    fun saveAsync(ctx: Context, key: String, positionMs: Long, durationMs: Long) {
        val app = ctx.applicationContext
        writeScope.launch { save(app, key, positionMs, durationMs) }
    }

    /** 异步清除进度(与 [saveAsync] 同一串行队列,顺序不会乱)。 */
    fun clearAsync(ctx: Context, key: String) {
        val app = ctx.applicationContext
        writeScope.launch { clear(app, key) }
    }

    /** 保存进度(毫秒)。 */
    // ---------- B5:主线程只读的内存续播缓存 ----------

    /** vpath → 可续播位置(毫秒)。启动时后台预热,写入 / 清除时增量维护。 */
    @Volatile
    private var resumeCache: Map<String, Long> = emptyMap()

    /** 后台整表预热续播位置(必须在非主线程调用)。 */
    fun primeCache(ctx: Context) {
        val next = HashMap<String, Long>()
        runBlocking {
            for (e in dao(ctx).all()) {
                // N-A-3:resumeCache 键带作用域,隔离不同 server+user 的同名视频续播位置。
                val p = PlaybackProgressPolicy.resumePosition(e.positionMs, e.durationMs)
                if (p > 0) next[e.vpath] = p
            }
        }
        resumeCache = next
    }

    /**
     * 主线程安全:只从内存缓存取续播位置,不查 Room。
     * B5 起主线程不允许查库,播放器的续播读取都走这里;
     * 缓存未命中(未预热或没有记录)返回 0,此时按「从头播」处理并由服务端进度补齐。
     */
    fun positionCached(key: String): Long = resumeCache[scopedVpath(key)] ?: 0L

    fun save(ctx: Context, key: String, positionMs: Long, durationMs: Long) {
        if (!PlaybackProgressPolicy.shouldSave(key, positionMs, durationMs)) {
            clear(ctx, key)
            return
        }
        val e = PlaybackEntity(
            // N-A-3:Room 主键存带作用域键,隔离不同 server+user 的续播位置。
            vpath = scopedVpath(key),
            positionMs = positionMs,
            durationMs = durationMs,
            timestampMs = System.currentTimeMillis(),
        )
        runBlocking { dao(ctx).upsert(e) }
        val p = PlaybackProgressPolicy.resumePosition(e.positionMs, e.durationMs)
        val skey = scopedVpath(key)
        resumeCache = if (p > 0) resumeCache + (skey to p) else resumeCache - skey
    }

    /** 读取进度(毫秒),没有或已看完返回 0。 */
    fun position(ctx: Context, key: String): Long {
        val e = runBlocking { dao(ctx).get(scopedVpath(key)) } ?: return 0
        return PlaybackProgressPolicy.resumePosition(e.positionMs, e.durationMs)
    }

    /** 剩余秒数(用于"继续观看 · 还剩 x 分钟")。 */
    fun remainingMin(ctx: Context, key: String): Int {
        val e = runBlocking { dao(ctx).get(scopedVpath(key)) } ?: return 0
        return remainingMinutesOf(e)
    }

    /**
     * 批量读取剩余分钟数(AND-P-04)。
     *
     * 文件列表每绑定一行都调 [remainingMin] 会变成「一行一次阻塞式查库」,
     * 滚动时主线程逐行 IO。改为进入目录时用本方法一次取回,适配器只读内存 map。
     * [keys] 为空返回空 map;调用方须在后台线程调用(Room 不允许主线程查询)。
     */
    fun remainingMinutes(ctx: Context, keys: List<String>): Map<String, Int> {
        if (keys.isEmpty()) return emptyMap()
        val out = HashMap<String, Int>(keys.size * 2)
        // SQLite 的绑定变量上限是 999,按 500 分块避免长目录触发上限。
        var start = 0
        while (start < keys.size) {
            val end = if (start + 500 < keys.size) start + 500 else keys.size
            val chunk: List<String> = keys.subList(start, end).map { scopedVpath(it) }
            for (e in dao(ctx).getMany(chunk)) {
                val min = remainingMinutesOf(e)
                if (min > 0) out[unscopedVpathOf(e.vpath)] = min
            }
            start = end
        }
        return out
    }

    /** 单条记录 → 剩余分钟数(纯函数,便于单测)。0 表示不可续播。 */
    internal fun remainingMinutesOf(e: PlaybackEntity): Int {
        val duration = e.durationMs
        val position = PlaybackProgressPolicy.resumePosition(e.positionMs, duration)
        val remaining = duration - position
        return if (position <= 0 || remaining <= 0) 0 else ((remaining / 60000) + 1).toInt()
    }

    fun clear(ctx: Context, key: String) {
        val skey = scopedVpath(key)
        runBlocking { dao(ctx).delete(skey) }
        resumeCache = resumeCache - skey
    }
}
