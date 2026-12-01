package com.linnaspro.app

import android.content.Context
import com.linnaspro.app.data.AppDatabase
import com.linnaspro.app.data.PlaybackEntity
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

    /** 保存进度(毫秒)。 */
    fun save(ctx: Context, key: String, positionMs: Long, durationMs: Long) {
        if (!PlaybackProgressPolicy.shouldSave(key, positionMs, durationMs)) {
            clear(ctx, key)
            return
        }
        val e = PlaybackEntity(
            vpath = key,
            positionMs = positionMs,
            durationMs = durationMs,
            timestampMs = System.currentTimeMillis(),
        )
        runBlocking { dao(ctx).upsert(e) }
    }

    /** 读取进度(毫秒),没有或已看完返回 0。 */
    fun position(ctx: Context, key: String): Long {
        val e = runBlocking { dao(ctx).get(key) } ?: return 0
        return PlaybackProgressPolicy.resumePosition(e.positionMs, e.durationMs)
    }

    /** 剩余秒数(用于"继续观看 · 还剩 x 分钟")。 */
    fun remainingMin(ctx: Context, key: String): Int {
        val e = runBlocking { dao(ctx).get(key) } ?: return 0
        val duration = e.durationMs
        val position = PlaybackProgressPolicy.resumePosition(e.positionMs, duration)
        val remaining = duration - position
        return if (position <= 0 || remaining <= 0) 0 else ((remaining / 60000) + 1).toInt()
    }

    fun clear(ctx: Context, key: String) {
        runBlocking { dao(ctx).delete(key) }
    }
}
