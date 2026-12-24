package com.linnaspro.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.feedback.FeedbackBody
import com.linnaspro.app.ui.feedback.FeedbackRules
import java.util.Locale

/** 「反馈与建议」:通过服务端代理向 GitHub Issues 提交反馈(任意登录角色可用)。 */
class FeedbackActivity : ComponentActivity() {

    private val client = LinNasProClient()

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        Prefs.init(applicationContext)
        val appVersion = Prefs.versionName()
        val diagnostics = FeedbackRules.diagnostics(
            clientVersion = appVersion,
            androidRelease = Build.VERSION.RELEASE.orEmpty(),
            manufacturer = Build.MANUFACTURER.orEmpty(),
            model = Build.MODEL.orEmpty(),
            locale = Locale.getDefault().toLanguageTag(),
        )
        setContent {
            LinNasTheme {
                FeedbackBody(
                    onBack = { finish() },
                    onOpenUrl = { url ->
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    },
                    loadStatus = { client.feedbackStatus() },
                    loadHistory = { client.feedbackHistory() },
                    submit = { category, title, content, contact, diag ->
                        client.submitFeedback(category, title, content, contact, appVersion, diag)
                    },
                    diagnostics = diagnostics,
                )
            }
        }
    }

    companion object {
        fun start(ctx: Context) {
            ctx.startActivity(Intent(ctx, FeedbackActivity::class.java))
        }
    }
}