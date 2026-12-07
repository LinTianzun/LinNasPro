package com.linnaspro.app

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Bundle
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.android.material.snackbar.Snackbar
import java.lang.ref.WeakReference

/**
 * 应用内统一的轻提示（T1 第二批：Toast → Snackbar）。
 *
 * 为什么不直接用 `Toast`：
 * - Toast 是系统级浮层，位置固定在屏幕底部，会盖住底部导航栏，且在深色主题下是系统灰底，与 App 的
 *   卡片语言完全不是一套；28 处调用各写各的 `Toast.makeText(...)` 也没法统一改。
 * - Snackbar 挂在当前 Activity 的内容视图里，能跟随主题取色（`lSurfaceHigh` 底 + `lText` 字 +
 *   12dp 圆角 + 1dp 描边），有动画、有可访问性播报，还能带一个动作按钮。
 *
 * 用法：
 * - 普通提示：`Snack.show(msg)`（自动找当前可见的 Activity）
 * - 带动作：`Snack.show(msg, actionLabel = "重试") { retry() }`
 * - 拿不到 Activity（后台服务、Activity 正在结束）时自动退回系统 Toast，保证提示不丢。
 */
object Snack {

    private var resumed: WeakReference<Activity>? = null

    /** 在 `LinNasProApp.onCreate` 里调一次，跟踪当前可见的 Activity。 */
    fun attach(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                resumed = WeakReference(activity)
            }

            override fun onActivityPaused(activity: Activity) {
                if (resumed?.get() === activity) resumed = null
            }

            override fun onActivityDestroyed(activity: Activity) {
                if (resumed?.get() === activity) resumed = null
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        })
    }

    fun show(message: CharSequence, actionLabel: String? = null, onAction: (() -> Unit)? = null) {
        show(resumed?.get(), message, actionLabel, onAction)
    }

    fun show(
        context: Context?,
        message: CharSequence,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
    ) {
        val activity = findViewByIdActivity(context) ?: resumed?.get()
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            // 没有可用的窗口（后台任务 / Activity 已结束）：退回系统 Toast，保证提示不丢。
            Toast.makeText(context ?: return, message, Toast.LENGTH_SHORT).show()
            return
        }
        val bar = Snackbar.make(
            activity.findViewById(android.R.id.content),
            message,
            if (actionLabel == null) Snackbar.LENGTH_SHORT else Snackbar.LENGTH_LONG,
        )
        style(activity, bar)
        if (actionLabel != null) {
            bar.setAction(actionLabel) { onAction?.invoke() }
        }
        bar.show()
    }

    private fun style(activity: Activity, bar: Snackbar) {
        val d = activity.resources.displayMetrics.density
        val shape = ShapeAppearanceModel.builder()
            .setAllCornerSizes(12f * d)
            .build()
        bar.view.background = MaterialShapeDrawable(shape).apply {
            fillColor = ColorStateList.valueOf(ThemeColors.color(activity, R.attr.lSurfaceHigh))
            strokeColor = ColorStateList.valueOf(ThemeColors.color(activity, R.attr.lOutline))
            strokeWidth = 1f * d
            elevation = 8f * d
            setPadding(
                (16f * d).toInt(), (14f * d).toInt(), (16f * d).toInt(), (14f * d).toInt(),
            )
        }
        (bar.view.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            lp.setMargins((16f * d).toInt(), 0, (16f * d).toInt(), (16f * d).toInt())
            bar.view.layoutParams = lp
        }
        (bar.view as? ViewGroup)?.let { root ->
            for (i in 0 until root.childCount) {
                val tv = root.getChildAt(i) as? TextView ?: continue
                tv.setTextColor(ThemeColors.color(activity, R.attr.lText))
                tv.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            }
        }
        bar.setActionTextColor(ThemeColors.color(activity, R.attr.lPrimary))
        bar.setTextColor(ThemeColors.color(activity, R.attr.lText))
    }

    private fun findViewByIdActivity(context: Context?): Activity? {
        var c = context
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }
}
