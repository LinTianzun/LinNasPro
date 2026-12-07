package com.linnaspro.app.ui.compose

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.window.Dialog
import com.linnaspro.app.compose.LinNasTheme

/**
 * 从 View 体系的页面弹 Compose 对话框。
 *
 * 背景:B8 起所有二级弹窗统一用 Compose(Material3 `AlertDialog`),但它需要组合环境;
 * 少数仍是 View 渲染的页面(MainActivity / PreferencesActivity)不能直接调 `@Composable`。
 * 这里在 Activity 的 content 根节点挂一个透明 `ComposeView`,`Dialog` 自己开窗口,
 * 关闭时把 ComposeView 移除,不留任何残留 View。
 */
object ComposeDialogs {

    fun show(
        activity: ComponentActivity,
        onDismiss: () -> Unit = {},
        content: @Composable (dismiss: () -> Unit) -> Unit,
    ) {
        val root = activity.findViewById<ViewGroup>(android.R.id.content) ?: return
        val view = ComposeView(activity).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        }
        var closed = false
        fun close() {
            if (closed) return
            closed = true
            root.removeView(view)
        }
        view.setContent {
            LinNasTheme {
                var shown by remember { mutableStateOf(true) }
                if (shown) {
                    Dialog(onDismissRequest = {
                        shown = false
                        close()
                        onDismiss()
                    }) {
                        content {
                            shown = false
                            close()
                            onDismiss()
                        }
                    }
                }
            }
        }
        root.addView(
            view,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }
}
