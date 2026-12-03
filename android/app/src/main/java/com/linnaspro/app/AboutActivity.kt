package com.linnaspro.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.about.AboutScreen

/** 「关于 LinNasPro」:版本信息、技术栈、仓库链接。 */
class AboutActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        Prefs.init(applicationContext)
        val pkg = packageManager.getPackageInfo(packageName, 0)
        val appVersion = pkg.versionName.orEmpty()
        val appCode = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(pkg)
        setContent {
            LinNasTheme {
                AboutScreen(
                    appVersion = appVersion,
                    appCode = appCode,
                    serverVersion = Prefs.get("server_version", ""),
                    onOpenLink = { url ->
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    },
                )
            }
        }
    }

    companion object {
        fun start(ctx: android.content.Context) {
            ctx.startActivity(Intent(ctx, AboutActivity::class.java))
        }
    }
}
