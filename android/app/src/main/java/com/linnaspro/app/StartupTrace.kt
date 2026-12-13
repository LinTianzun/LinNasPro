package com.linnaspro.app

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.ViewTreeObserver
import org.json.JSONArray
import org.json.JSONObject

/**
 * 启动耗时观测（task-30）。
 *
 * 只管两件事，其余不掺杂：
 *  1. 纯函数：判定 ok/warn、追加并裁剪到最近 N 条、容错解析 JSON —— 全部可单测；
 *  2. 轻埋点：进程启动点取 [Process.getStartUptimeMillis]，「首帧」取首个 Activity 的
 *     `OnPreDraw`（绘制前最后一刻），差值即冷启动毫秒，落 SharedPreferences 的 `startup_traces`。
 *
 * 注意：为了不改动 MainActivity（并行任务占用），首帧监听通过 Application 的
 * ActivityLifecycleCallbacks 挂到 decorView，不侵入任何 Activity 的源码。
 * 日志与落盘都不含路径 / token 等敏感值。
 */

/** 一条启动耗时样本。[ts] 为秒级时间戳，[cold] 区分冷启动/热启动。 */
data class StartupTraceEntry(
    val ts: Long,
    val ms: Long,
    val cold: Boolean,
)

/** 启动判定结果。 */
enum class StartupVerdict { OK, WARN }

const val STARTUP_COLD_OK_MS = 1200L
const val STARTUP_WARM_OK_MS = 700L
const val STARTUP_TRACE_MAX = 20

/** 冷启动阈值 1200ms、热启动阈值 700ms；达到阈值即 warn（等于阈值算 warn）。 */
fun startupVerdict(ms: Long, cold: Boolean): StartupVerdict {
    val limit = if (cold) STARTUP_COLD_OK_MS else STARTUP_WARM_OK_MS
    return if (ms < limit) StartupVerdict.OK else StartupVerdict.WARN
}

/** 追加一条样本并只保留最后 [max] 条（保留时间顺序，最新在尾部）。 */
fun appendTrace(
    list: List<StartupTraceEntry>,
    entry: StartupTraceEntry,
    max: Int = STARTUP_TRACE_MAX,
): List<StartupTraceEntry> {
    val cap = if (max <= 0) 0 else max
    return (list + entry).takeLast(cap)
}

/** 容错解析：空 / 非法 JSON / 非数组一律返回空表；跳过缺字段或毫秒为负的脏条目。 */
fun parseTraces(json: String?): List<StartupTraceEntry> {
    if (json.isNullOrBlank()) return emptyList()
    return try {
        val arr = JSONArray(json)
        val out = ArrayList<StartupTraceEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val ms = o.optLong("ms", -1L)
            if (ms < 0L) continue
            out.add(
                StartupTraceEntry(
                    ts = o.optLong("ts", 0L),
                    ms = ms,
                    cold = o.optBoolean("cold", true),
                ),
            )
        }
        out
    } catch (_: Exception) {
        emptyList()
    }
}

/** 序列化样本表；无敏感字段。 */
fun tracesToJson(list: List<StartupTraceEntry>): String {
    val arr = JSONArray()
    for (e in list) {
        arr.put(JSONObject().put("ts", e.ts).put("ms", e.ms).put("cold", e.cold))
    }
    return arr.toString()
}

/** 启动埋点的运行时外壳：读取进程起点、挂首帧监听、读写 SharedPreferences。 */
object StartupTrace {
    private const val PREFS = "linnas"
    private const val KEY = "startup_traces"

    /** 进程启动 uptime（毫秒）；Application.onCreate 时读取一次。 */
    private var processStartUptime = 0L

    /** 本进程内第一个 Activity 视为冷启动，之后视为热启动。 */
    private var coldPending = true

    /** 在 Application.onCreate 里最先调用：记录起点并注册生命周期观察者。 */
    fun onCreate(app: Application) {
        processStartUptime = Process.getStartUptimeMillis()
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                // 只观测启动入口 MainActivity，避免打开任意二级页都记一笔。
                if (activity !is MainActivity) return
                val cold = coldPending
                coldPending = false
                val startUptime = if (cold) processStartUptime else SystemClock.uptimeMillis()
                val decor = activity.window?.decorView ?: return
                val vto = decor.viewTreeObserver ?: return
                vto.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                    private var done = false
                    override fun onPreDraw(): Boolean {
                        if (done) return true
                        done = true
                        if (vto.isAlive) vto.removeOnPreDrawListener(this)
                        val ms = (SystemClock.uptimeMillis() - startUptime).coerceAtLeast(0L)
                        record(activity.applicationContext, ms, cold)
                        return true
                    }
                })
            }

            override fun onActivityStarted(activity: Activity) {}
            override fun onActivityResumed(activity: Activity) {}
            override fun onActivityPaused(activity: Activity) {}
            override fun onActivityStopped(activity: Activity) {}
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
            override fun onActivityDestroyed(activity: Activity) {}
        })
    }

    /** 记录一条样本：追加到最近 N 条并落盘，同时打一条 ASCII 日志（不含敏感值）。 */
    fun record(context: Context, ms: Long, cold: Boolean) {
        val entry = StartupTraceEntry(
            ts = System.currentTimeMillis() / 1000,
            ms = ms,
            cold = cold,
        )
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val list = appendTrace(parseTraces(prefs.getString(KEY, null)), entry)
        prefs.edit().putString(KEY, tracesToJson(list)).apply()
        Log.i("StartupTrace", "startup ms=$ms cold=$cold verdict=${startupVerdict(ms, cold)}")
    }

    /** 最近一次冷启动毫秒数；没有样本时返回 null。 */
    fun latestColdMs(context: Context): Long? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return parseTraces(prefs.getString(KEY, null)).lastOrNull { it.cold }?.ms
    }

    /** 清空已存样本（诊断行点按触发）。 */
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
    }
}
