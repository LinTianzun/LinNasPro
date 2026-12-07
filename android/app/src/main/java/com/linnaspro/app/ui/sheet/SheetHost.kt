package com.linnaspro.app.ui.sheet

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import com.linnaspro.app.compose.LinNasTheme

/**
 * 给「View 版页面」(Activity / Fragment 里的普通 View 布局)挂一个 Compose 弹层宿主。
 *
 * 用法:`private val sheets = SheetHost(this)`,需要弹层时 `sheets.show { ConfirmSheet(...) { sheets.dismiss() } }`,
 * 弹层内部关闭时调 `sheets.dismiss()`。
 *
 * 实现要点:宿主 View 只有 1dp,不会挡住页面上的点击;真正的弹层由 Compose 的 `Dialog` 自己在独立窗口里画,
 * 所以 1dp 的宿主足够。ComposeView 叠加在 `android.R.id.content` 最上层,首次 `show()` 时才创建。
 */
class SheetHost(private val activity: ComponentActivity) {

    private val content = mutableStateOf<(@Composable () -> Unit)?>(null)
    private var attached = false

    private fun ensureAttached() {
        if (attached) return
        val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val view = ComposeView(activity)
        view.setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        view.layoutParams = ViewGroup.LayoutParams(1, 1)
        root.addView(view)
        view.setContent {
            LinNasTheme {
                content.value?.invoke()
            }
        }
        attached = true
    }

    /** 显示一个 Compose 弹层;真正是否「弹出」由内容里是否用了 `Dialog` 决定。 */
    fun show(block: @Composable () -> Unit) {
        ensureAttached()
        content.value = block
    }

    /** 收起当前弹层(内容为 `Dialog` 时会立刻消失)。 */
    fun dismiss() {
        content.value = null
    }
}
