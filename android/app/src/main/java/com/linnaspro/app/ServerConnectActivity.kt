package com.linnaspro.app

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.connect.ConnectServer
import com.linnaspro.app.ui.connect.ServerConnectScreen
import com.linnaspro.app.ui.connect.ServerConnectState
import kotlinx.coroutines.launch

/** 「连接服务器」独立页:查看当前地址、手动输入或 mDNS 发现新服务器。 */
class ServerConnectActivity : AppCompatActivity() {

    private val state = ServerConnectState()

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        Prefs.init(applicationContext)
        state.current = ServerConfig.displayLabel().ifBlank { ServerConfig.baseUrl }
        state.input = ServerConfig.baseUrl
        val view = ComposeView(this)
        view.setContent {
            LinNasTheme {
                ServerConnectScreen(
                    state = state,
                    onScan = { scan() },
                    onConnect = { connect() },
                )
            }
        }
        setContentView(view)
    }

    private fun scan() {
        if (state.scanning) return
        state.scanning = true
        state.message = ""
        lifecycleScope.launch {
            val found = MdnsDiscovery.discover(timeoutMs = 2500).map { ConnectServer(it.name.ifBlank { "LinNasPro" }, it.ip + ":" + it.port) }
            state.servers = found
            state.scanning = false
            if (found.isEmpty()) state.message = getString(R.string.connect_none_found)
        }
    }

    private fun connect() {
        var addr = state.input.trim()
        if (addr.isEmpty()) {
            state.message = getString(R.string.connect_empty)
            return
        }
        if (!addr.startsWith("http://") && !addr.startsWith("https://")) addr = "http://$addr"
        ServerConfig.baseUrl = addr
        toast(getString(R.string.connect_saved))
        startActivity(
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            },
        )
        finish()
    }

    private fun toast(msg: String) = android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()

    companion object {
        fun start(ctx: android.content.Context) {
            ctx.startActivity(Intent(ctx, ServerConnectActivity::class.java))
        }
    }
}
