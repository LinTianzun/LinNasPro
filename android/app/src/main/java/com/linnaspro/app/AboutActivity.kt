package com.linnaspro.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.about.AboutScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 「关于 LinNasPro」:版本信息、技术栈、仓库链接。 */
class AboutActivity : ComponentActivity() {

    private val client = LinNasProClient()

    /**
     * 服务端版本:先用上一次成功取到的缓存值(Prefs `server_version`),再向服务端查询刷新。
     * 取不到时保持空串,AboutScreen 会显示「未知」。
     * 初值必须在 [Prefs.init] 之后读取(Prefs 的 SharedPreferences 是 lateinit),
     * 否则进程被杀后恢复本页会崩,所以这里以空串起手、在 onCreate 里再填缓存。
     */
    private var serverVersion by mutableStateOf("")

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        Prefs.init(applicationContext)
        serverVersion = Prefs.get("server_version", "")
        val pkg = packageManager.getPackageInfo(packageName, 0)
        val appVersion = pkg.versionName.orEmpty()
        val appCode = androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(pkg)
        setContent {
            LinNasTheme {
                AboutScreen(
                    appVersion = appVersion,
                    appCode = appCode,
                    serverVersion = serverVersion,
                    onOpenLink = { url ->
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    },
                )
            }
        }
        // GET /api/health 的 version 字段(带 X-Token,失败静默降级为「未知」)。
        lifecycleScope.launch {
            val v = withContext(Dispatchers.IO) { runCatching { client.version() }.getOrDefault("") }
            if (v.isNotBlank()) {
                serverVersion = v
                Prefs.set("server_version", v)
            }
        }
    }

    companion object {
        fun start(ctx: android.content.Context) {
            ctx.startActivity(Intent(ctx, AboutActivity::class.java))
        }
    }
}
