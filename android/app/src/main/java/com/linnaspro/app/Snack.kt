package com.linnaspro.app

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.ShapeAppearanceModel
import com.google.android.material.snackbar.Snackbar
import java.lang.ref.WeakReference
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * 应用内统一的轻提示（Toast → Snackbar）。
 *
 * 为什么不用 `Toast`：系统级浮层、位置固定、盖住底部导航、深色主题下是系统灰底，跟 App 的卡片语言不是一套。
 *
 * 配色与可读性（这一版重点修「颜色丑 / 字看不清」）：
 * - 底色统一取当前主题的 `lSurfaceHigh`，圆角 14dp、1dp `lOutline` 描边，跟卡片同一套语言；
 * - 文字颜色不写死，而是**按底色算对比度**：主题的 `lText` 够清楚就用它，不够（个别主题的
 *   surface 与 text 太接近，或系统强制对比度/反色时）就按底色明暗退回纯黑/纯白，保证任何主题下都能读；
 * - 动作按钮同理按底色选 `lPrimary`，对比不足时退回高对比色；
 * - 文字逐层递归上色（Material 的 SnackbarLayout 把消息 TextView 包在内层 LinearLayout 里，
 *   只遍历直接子节点会漏掉它，字就还是默认的反色，这正是之前"看不清"的根因）。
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
        val surface = ThemeColors.color(activity, R.attr.lSurfaceHigh)
        val primary = ThemeColors.color(activity, R.attr.lPrimary)
        val outline = ThemeColors.color(activity, R.attr.lOutline)
        // 跟着主题走:底色是当前主题的 surfaceHigh 掺一点主色(6%),描边也取主色,不再是"一块灰"。
        val fill = blend(surface, primary, 0.06f)
        val stroke = blend(outline, primary, 0.45f)
        val textColor = readableOn(fill, ThemeColors.color(activity, R.attr.lText), 4.5)
        val actionColor = readableOn(fill, primary, 4.5)

        val shape = ShapeAppearanceModel.builder()
            .setAllCornerSizes(16f * d)
            .build()
        bar.view.background = MaterialShapeDrawable(shape).apply {
            fillColor = ColorStateList.valueOf(fill)
            strokeColor = ColorStateList.valueOf(stroke)
            strokeWidth = 1.2f * d
            elevation = 10f * d
        }
        // 内边距设在 View 上，而不是塞进 drawable，避免文字被二次挤压。
        bar.view.setPadding(dp(activity, 18f), dp(activity, 14f), dp(activity, 12f), dp(activity, 14f))
        (bar.view.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
            lp.setMargins(dp(activity, 16f), 0, dp(activity, 16f), dp(activity, 16f))
            bar.view.layoutParams = lp
        }

        colorTextViews(bar.view, textColor)
        bar.setTextColor(textColor)
        bar.setActionTextColor(actionColor)
    }

    /** Material 的 SnackbarLayout 把消息 TextView 包在里层，必须递归上色。 */
    private fun colorTextViews(view: View?, color: Int) {
        when (view) {
            is TextView -> {
                view.setTextColor(color)
                if (view !is Button) {
                    view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    view.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                    view.setLineSpacing(0f, 1.15f)
                    view.includeFontPadding = false
                }
            }
            is ViewGroup -> for (i in 0 until view.childCount) colorTextViews(view.getChildAt(i), color)
        }
    }

    private fun dp(context: Context, value: Float): Int =
        (value * context.resources.displayMetrics.density).toInt()

    /** 首选色与底色的对比度够就用首选色，否则按底色明暗退回纯黑/纯白。 */
    private fun readableOn(fill: Int, preferred: Int, minRatio: Double = 3.0): Int {
        if (contrastRatio(fill, preferred) >= minRatio) return preferred
        return if (relativeLuminance(fill) > 0.45) Color.BLACK else Color.WHITE
    }

    /** 把 [accent] 按 [ratio] 混进 [base]（保持主题色相，只调浓淡）。 */
    private fun blend(base: Int, accent: Int, ratio: Float): Int {
        val r = ratio.coerceIn(0f, 1f)
        fun mix(a: Int, b: Int) = (a * (1 - r) + b * r).toInt().coerceIn(0, 255)
        return Color.rgb(
            mix(Color.red(base), Color.red(accent)),
            mix(Color.green(base), Color.green(accent)),
            mix(Color.blue(base), Color.blue(accent)),
        )
    }

    private fun contrastRatio(a: Int, b: Int): Double {
        val la = relativeLuminance(a)
        val lb = relativeLuminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    private fun relativeLuminance(color: Int): Double {
        fun channel(v: Int): Double {
            val c = v / 255.0
            return if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(Color.red(color)) + 0.7152 * channel(Color.green(color)) + 0.0722 * channel(Color.blue(color))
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
