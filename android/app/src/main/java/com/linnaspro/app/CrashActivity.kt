package com.linnaspro.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.crash.CrashScreen

/** 崩溃详情页:显示堆栈,可一键复制发给开发者。 */
class CrashActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        // 兜底再脱敏一次:调用方可能不是 LinNasProApp 的崩溃处理器。
        val trace = SecurityRedact.redact(
            intent.getStringExtra("trace") ?: getString(R.string.ui_no_stack_trace),
        )
        setContent {
            LinNasTheme {
                CrashScreen(trace = trace, onClose = { finish() })
            }
        }
    }
}
