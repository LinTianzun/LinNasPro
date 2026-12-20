package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.compose.ConfirmDialog
import com.linnaspro.app.ui.connect.ConnectServer
import com.linnaspro.app.ui.connect.ServerConnectScreen
import com.linnaspro.app.ui.connect.ServerConnectState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** 「连接服务器」独立页:查看当前地址、手动输入、mDNS 发现、最近连接。 */
class ServerConnectActivity : AppCompatActivity() {

    private val state = ServerConnectState()

    private val qrLauncher = registerForActivityResult(
        com.journeyapps.barcodescanner.ScanContract(),
    ) { result ->
        handleQr(result.contents)
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        Prefs.init(applicationContext)
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        state.currentName = ServerConfig.displayLabel().ifBlank { "" }
        state.currentAddress = ServerConfig.baseUrl
        state.input = ServerConfig.baseUrl
        state.history = loadHistory()
        val view = ComposeView(this)
        view.setContent {
            LinNasTheme {
                Column(Modifier.fillMaxSize()) {
                    ConnectTopBar(onBack = { finish() })
                    ServerConnectScreen(
                        state = state,
                        onScan = { scan() },
                        onQr = { startQrScan() },
                        onConnect = { connect() },
                        onPick = { server ->
                            // 评审安全 #16:广播发现的设备先确认,避免被伪装的 NAS 钓鱼。
                            if (server.verified) {
                                state.input = server.address
                                connect()
                            } else {
                                state.pendingUnverified = server
                            }
                        },
                    )
                }
                state.pendingUnverified?.let { pending ->
                    ConfirmDialog(
                        title = getString(R.string.connect_unverified_title),
                        text = getString(R.string.connect_unverified_msg),
                        confirmText = getString(R.string.connect_unverified_ok),
                        onDismiss = { state.pendingUnverified = null },
                        onConfirm = {
                            state.pendingUnverified = null
                            state.input = pending.address
                            connect()
                        },
                    )
                }
            }
        }
        setContentView(view)
    }

    @Composable
    private fun ConnectTopBar(onBack: () -> Unit) {
        val c = LocalLinNasColors.current
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 10.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                // 返回按钮点击区补到 40dp
                Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).clickable { onBack() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_back), contentDescription = stringResource(R.string.action_back),
                    tint = c.text, modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.connect_title),
                    fontSize = 20.sp, fontWeight = FontWeight.Bold, color = c.text,
                )
                Text(
                    stringResource(R.string.connect_title_sub),
                    fontSize = 12.sp, color = c.textDim, modifier = Modifier.padding(top = 1.dp),
                )
            }
        }
    }

    /** 打开扫码;识别 linnas://pair、http(s) 或裸 ip:port(与 MainActivity 同一解析器)。 */
    private fun startQrScan() {
        val opts = com.journeyapps.barcodescanner.ScanOptions().apply {
            setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.QR_CODE)
            setPrompt(getString(R.string.ui_aim_at_the_qr_code))
            setBeepEnabled(false)
            setOrientationLocked(true)
        }
        try {
            qrLauncher.launch(opts)
        } catch (e: Exception) {
            state.message = getString(R.string.connect_qr_open_failed, ErrorText.reason(applicationContext, e))
            state.error = true
        }
    }

    private fun handleQr(contents: String?) {
        if (contents.isNullOrBlank()) return
        val s = Discovery.parsePair(contents)
        if (s == null) {
            state.message = getString(R.string.ui_couldn_t_recognize_the_qr)
            state.error = true
            return
        }
        ServerConfig.baseUrl = s.baseUrl
        state.input = s.baseUrl
        connect()
    }

    private fun scan() {
        if (state.scanning) return
        state.scanning = true
        state.message = ""
        state.error = false
        lifecycleScope.launch {
            val found = withContext(Dispatchers.IO) {
                runCatching { MdnsDiscovery.discover(timeoutMs = 2500) }.getOrDefault(emptyList())
            }.map {
                ConnectServer(
                    name = it.name.ifBlank { "LinNasPro" },
                    address = it.ip + ":" + it.port,
                    version = it.version,
                    verified = false,
                )
            }
            state.servers = found
            state.scanning = false
            if (found.isEmpty()) {
                state.message = getString(R.string.connect_none_found)
                state.error = false
            }
        }
    }

    private fun connect() {
        if (state.connecting) return
        var addr = state.input.trim()
        if (addr.isEmpty()) {
            state.message = getString(R.string.connect_empty)
            state.error = true
            return
        }
        if (!addr.startsWith("http://") && !addr.startsWith("https://")) addr = "http://$addr"
        val oldBase = ServerConfig.baseUrl
        val oldToken = ServerConfig.token
        val oldSessionToken = ServerConfig.sessionToken
        // N2-A-3:探测新服务器前先清掉旧服务器凭据,否则 serverTokenInterceptor 会把
        // X-Token 发给刚切换的新主机。失败时在下面一并恢复。
        ServerConfig.token = ""
        ServerConfig.sessionToken = ""
        state.connecting = true
        state.message = ""
        state.error = false
        lifecycleScope.launch {
            // TLS(B6):服务端开了 HTTPS 就自动升级地址并完成首次指纹固定;
            // 没开 / 握手失败都保留用户给的 http 地址。
            val finalAddr = withContext(Dispatchers.IO) { runCatching { TlsBootstrap.preferred(addr) }.getOrDefault(addr) }
            val pinBefore = TlsTrust.pinned()
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    ServerConfig.baseUrl = finalAddr
                    val client = LinNasProClient()
                    val name = client.serverName()
                    val version = client.version()
                    Triple(client.health(), name, version)
                }.getOrDefault(Triple(false, "", ""))
            }
            state.connecting = false
            if (!ok.first) {
                // 连不上就恢复原来的地址,避免把 App 留在坏地址上。
                ServerConfig.baseUrl = oldBase
                ServerConfig.token = oldToken
                ServerConfig.sessionToken = oldSessionToken
                state.message = getString(R.string.connect_failed, addr)
                state.error = true
                return@launch
            }
            ServerConfig.baseUrl = finalAddr
            // 首次固定指纹时提示一次,让用户知道连接已加密、指纹已记录。
            if (finalAddr.startsWith("https://", ignoreCase = true) &&
                pinBefore == null && TlsTrust.pinned() != null
            ) {
                toast(getString(R.string.connect_tls_pinned, TlsTrust.colonForm(TlsTrust.pinned().orEmpty())))
            }
            ServerConfig.token = ""
            ServerConfig.sessionToken = ""
            saveHistory(ConnectServer(ok.second.ifBlank { "LinNasPro" }, addr, ok.third))
            toast(getString(R.string.connect_saved))
            startActivity(
                Intent(this@ServerConnectActivity, LoginActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                },
            )
            finish()
        }
    }

    private fun loadHistory(): List<ConnectServer> {
        val raw = Prefs.get(HISTORY_KEY, "")
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                arr.optJSONObject(i)?.let {
                    ConnectServer(it.optString("name"), it.optString("address"), it.optString("version"))
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun saveHistory(server: ConnectServer) {
        val next = (listOf(server) + loadHistory().filter { it.address != server.address }).take(5)
        val arr = JSONArray()
        next.forEach {
            arr.put(
                JSONObject().put("name", it.name).put("address", it.address).put("version", it.version),
            )
        }
        Prefs.set(HISTORY_KEY, arr.toString())
        state.history = next
    }

    private fun toast(msg: String) = Snack.show(msg)

    companion object {
        private const val HISTORY_KEY = "connect_history"

        fun start(ctx: android.content.Context) {
            ctx.startActivity(Intent(ctx, ServerConnectActivity::class.java))
        }
    }
}
