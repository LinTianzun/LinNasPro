package com.linnaspro.app.ui.player

import android.content.SharedPreferences
import android.os.Handler

/** 睡眠定时的轮询间隔上限:剩余时间再长也每 15 秒检查一次,避免一次性 post 太远。 */
internal const val SLEEP_TICK_MS = 15_000L

/** 距离定时结束还剩多少毫秒(不小于 0),并按 [SLEEP_TICK_MS] 截断。 */
internal fun sleepDelayUntil(endsAt: Long, now: Long): Long =
    (endsAt - now).coerceAtLeast(0L).coerceAtMost(SLEEP_TICK_MS)

/**
 * 定时关闭(C③ 从 `PlayerController` 抽出,行为 1:1)。
 *
 * 三种状态:关闭 / N 分钟后自动暂停 / 播完本集暂停;状态持久化在
 * `linnas_ui` 的 `player_sleep`(-1 = 播完本集,0 = 关,>0 = 分钟)。
 * 真正的暂停与提示由宿主的回调完成,本类只负责计时与状态机。
 */
internal class PlayerSleepTimer(
    private val handler: Handler,
    private val prefs: SharedPreferences,
    private val now: () -> Long,
    private val onPause: () -> Unit,
    private val onToast: (String) -> Unit,
    private val onShowControls: () -> Unit,
    private val onStateChanged: () -> Unit,
) {
    /** 0 表示关闭;>0 表示分钟数。 */
    var minutes = 0
        private set

    /** true 表示「播完本集」暂停。 */
    var atEnd = false
        private set

    private var endsAt = 0L

    /** 「更多」面板的选中段(-1 表示「播完本集」,此时没有段被选中)。 */
    val segIndex: Int get() = sleepSegmentIndex(atEnd, minutes)

    private val tick = object : Runnable {
        override fun run() {
            if (endsAt <= 0L) return
            if (now() < endsAt) {
                // 剩余时间只在「更多」弹窗打开时由分段控件展示,这里只需继续轮询
                handler.postDelayed(this, sleepDelayUntil(endsAt, now()))
                return
            }
            endsAt = 0L
            minutes = 0
            // 计时结束即取消,不再持久化,避免下次进页面又莫名暂停
            persist(0)
            onPause()
            onToast("睡眠定时已到，已暂停")
            onShowControls()
            onStateChanged()
        }
    }

    /** 应用定时关闭(分钟;0=关闭,-1=播完本集)。状态写 linnas_ui,下次进页面沿用。 */
    fun apply(value: Int) {
        handler.removeCallbacks(tick)
        atEnd = value == -1
        minutes = if (value == -1) 0 else value
        endsAt = if (value > 0) now() + value * 60_000L else 0L
        persist(if (atEnd) -1 else minutes)
        when {
            minutes > 0 -> {
                handler.postDelayed(tick, sleepDelayUntil(endsAt, now()))
                onToast("$minutes 分钟后自动暂停")
            }
            atEnd -> onToast("本集播放完毕后暂停")
            else -> onToast("已关闭睡眠定时")
        }
        onStateChanged()
    }

    /** 进入页面时恢复上次选择:播完本集原样恢复,分钟数重新开始计时。 */
    fun restore(saved: Int) {
        if (saved == -1) {
            atEnd = true
            return
        }
        if (saved <= 0) return
        minutes = saved
        endsAt = now() + saved * 60_000L
        handler.postDelayed(tick, sleepDelayUntil(endsAt, now()))
    }

    /** 切换剧集后「播完本集」作废(与切集逻辑一致)。 */
    fun onEpisodeChanged() {
        atEnd = false
        persist(if (minutes > 0) minutes else 0)
    }

    /** 一集播完:若命中「播完本集」则复位并返回 true,由宿主暂停播放。 */
    fun fireAtEnd(): Boolean {
        if (!atEnd) return false
        atEnd = false
        persist(0)
        onStateChanged()
        return true
    }

    /** 页面 onStop/onDestroy:停止轮询(状态保留,供下次进入 restore)。 */
    fun cancel() {
        handler.removeCallbacks(tick)
    }

    /**
     * 页面 onStart 回到前台:把轮询重新挂上。
     * 评审 P1:以前 onStop 会 `cancel()` 摘掉 tick,而 onStart 什么都不做 →
     * 「设了 30 分钟定时 → 切后台 → 回来」之后定时器永久失效,再也不会自动暂停。
     * endsAt 一直保留着,所以重挂即可;剩余时间已经过去就直接由 tick 立即触发。
     */
    fun resumeTicking() {
        handler.removeCallbacks(tick)
        if (endsAt > 0L) handler.postDelayed(tick, sleepDelayUntil(endsAt, now()))
    }

    private fun persist(value: Int) {
        prefs.edit().putInt("player_sleep", value).apply()
    }
}
