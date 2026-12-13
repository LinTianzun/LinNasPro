package com.linnaspro.app

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject

/**
 * 播放器首帧耗时统计（task-30）。
 *
 * `prepare → onRenderedFirstFrame` 的毫秒数，最近 20 条落 Prefs 的 `player_first_frame`。
 * 纯函数 [firstFrameBucket] 可单测；[appendSample] / [parseSamples] 负责裁剪与容错。
 * 日志里的 path 一律经 [SecurityRedact] 脱敏，不带 token / 查询串。
 */

/** 首帧耗时档位：<500 快 / 500..1500 中 / >1500 慢。 */
enum class FirstFrameBucket { FAST, OK, SLOW }

fun firstFrameBucket(ms: Long): FirstFrameBucket = when {
    ms < 500L -> FirstFrameBucket.FAST
    ms <= 1500L -> FirstFrameBucket.OK
    else -> FirstFrameBucket.SLOW
}

/** 一条首帧样本。[path] 已脱敏。 */
data class FirstFrameSample(
    val ts: Long,
    val ms: Long,
    val kind: String,
    val path: String,
)

/** 按 URL 粗分播放类型，纯字符串判断，方便单测与排查。 */
fun playbackKindOf(url: String): String = when {
    url.startsWith("file:") -> "local"
    url.contains("api/transcode") -> "transcode"
    url.contains("api/vault/") -> "vault"
    url.isBlank() -> "unknown"
    else -> "direct"
}

/** 追加一条样本并只保留最后 [max] 条。 */
fun appendSample(
    list: List<FirstFrameSample>,
    entry: FirstFrameSample,
    max: Int = 20,
): List<FirstFrameSample> {
    val cap = if (max <= 0) 0 else max
    return (list + entry).takeLast(cap)
}

/** 容错解析：空 / 非法一律空表；跳过毫秒为负的脏条目。 */
fun parseSamples(json: String?): List<FirstFrameSample> {
    if (json.isNullOrBlank()) return emptyList()
    return try {
        val arr = JSONArray(json)
        val out = ArrayList<FirstFrameSample>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val ms = o.optLong("ms", -1L)
            if (ms < 0L) continue
            out.add(
                FirstFrameSample(
                    ts = o.optLong("ts", 0L),
                    ms = ms,
                    kind = o.optString("kind", ""),
                    path = o.optString("path", ""),
                ),
            )
        }
        out
    } catch (_: Exception) {
        emptyList()
    }
}

fun samplesToJson(list: List<FirstFrameSample>): String {
    val arr = JSONArray()
    for (e in list) {
        arr.put(
            JSONObject()
                .put("ts", e.ts)
                .put("ms", e.ms)
                .put("kind", e.kind)
                .put("path", e.path),
        )
    }
    return arr.toString()
}

object PlaybackStats {
    private const val KEY = "player_first_frame"

    /** 记录一次首帧耗时：脱敏 path、裁剪到 20 条、落 Prefs 并打 ASCII 日志。 */
    fun record(context: Context, path: String, ms: Long, kind: String) {
        val entry = FirstFrameSample(
            ts = System.currentTimeMillis() / 1000,
            ms = ms,
            kind = kind,
            path = SecurityRedact.redact(path),
        )
        val list = appendSample(parseSamples(Prefs.get(KEY, "")), entry)
        Prefs.set(KEY, samplesToJson(list))
        Log.i("PlayerStats", "firstFrame=${ms}ms bucket=${firstFrameBucket(ms)} kind=$kind path=${entry.path}")
    }
}
