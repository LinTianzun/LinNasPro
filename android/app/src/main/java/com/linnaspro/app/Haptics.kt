package com.linnaspro.app

import android.content.Context
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * AND-UX-01：统一的触觉反馈。
 *
 * 之前全 App 没有任何触觉反馈（`grep performHapticFeedback|HapticFeedback|vibrate` 为空），
 * 交互只靠视觉；这里集中三处高频、且「用户不看屏幕也能感知」的节点。
 *
 * 注意：`View.performHapticFeedback` 会**遵守系统触觉开关**（设置 → 声音与振动）以及
 * View 是否可交互，所以我们不覆写全局设置，只在合适时机请求一次。
 */
object Haptics {

    /** 长按：进入多选 / 呼出操作菜单 / 开始拖动。对应系统的「长按」档位。 */
    fun longPress(v: View) = v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)

    /** 选择态变化：勾选、取消勾选、切换开关。用轻的「滴答」档，不打断连续操作。 */
    fun selection(v: View) = v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)

    /** 轻点：仅用于没有系统提示音的关键确认（如拖放落点）。 */
    fun tap(v: View) = v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)

    /**
     * 切换 Tab：Compose 里拿不到 View，用 root View 的 hapticFeedback 常量即可。
     * 只在「切到新 Tab」时触发，重复点当前 Tab 不震，避免连续点击时一路嗡嗡响。
     */
    fun tabSwitch(view: View) = view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
}

/**
 * AND-UX-02：尊重系统的「减少动态效果」。
 *
 * Android 没有公开的「减少动态效果」开关，等效约定是把开发者选项 / 无障碍设置里的
 * 动画缩放调成「关闭」，即 `ANIMATOR_DURATION_SCALE == 0`。此时所有过渡动画应当直接
 * 跳到终态，而不是播放。
 */
object UiMotion {

    /** false 表示用户要求减少动态效果（动画缩放为 0）。 */
    fun enabled(ctx: Context): Boolean {
        val scale = runCatching {
            Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }.getOrDefault(1f)
        return enabledForScale(scale)
    }

    /** 纯判定：动画缩放 > 0 才播放过渡。抽出来便于单测（不需要 Context）。 */
    fun enabledForScale(scale: Float): Boolean = scale > 0f

    /** 动画时长：关闭动态效果时为 0，便于直接套到 `setDuration()` 上。 */
    fun duration(ctx: Context, ms: Long): Long = if (enabled(ctx)) ms else 0L
}