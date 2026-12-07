package com.linnaspro.app.ui.connect
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubSection

/**
 * 发现到的一台服务器。
 *
 * [verified] 评审安全 #16:局域网广播 / 网段扫描得到的应答**可能来自伪装的设备**,
 * 连接前必须让用户确认。手动输入与历史记录视为已验证。
 */
data class ConnectServer(
    val name: String,
    val address: String,
    val version: String = "",
    val verified: Boolean = true,
)

@Stable
class ServerConnectState {
    var currentName by mutableStateOf("")
    var currentAddress by mutableStateOf("")
    var input by mutableStateOf("")
    var scanning by mutableStateOf(false)
    var connecting by mutableStateOf(false)
    var servers by mutableStateOf<List<ConnectServer>>(emptyList())

    /** 评审安全 #16:等待用户确认的「未验证」服务器;非空时页面弹确认框。 */
    var pendingUnverified by mutableStateOf<ConnectServer?>(null)
    var history by mutableStateOf<List<ConnectServer>>(emptyList())
    var message by mutableStateOf("")
    var error by mutableStateOf(false)
}

/**
 * 「连接服务器」独立页(v6):当前服务器 + 局域网发现 + 手动输入 + 最近连接。
 *
 * 视觉上以一张渐变 hero 卡定调,下面三张内容卡;所有按钮 44dp、可点区域完整,
 * 连接过程有进度反馈,失败会在按钮下方给红字说明。
 */
@Composable
fun ServerConnectScreen(
    state: ServerConnectState,
    onScan: () -> Unit,
    onQr: () -> Unit,
    onConnect: () -> Unit,
    onPick: (ConnectServer) -> Unit,
) {
    val c = LocalLinNasColors.current
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 当前服务器 hero
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(
                    Brush.linearGradient(
                        listOf(c.primary, c.ink.copy(alpha = 0.55f)),
                    ),
                )
                .padding(horizontal = 16.dp, vertical = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(46.dp).clip(RoundedCornerShape(14.dp))
                        .background(c.onPrimary.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_server),
                        contentDescription = null,
                        tint = c.onPrimary,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        state.currentName.ifBlank { stringResource(R.string.connect_not_set) },
                        fontSize = LinNasType.SUBTITLE.sp, fontWeight = FontWeight.Bold, color = c.onPrimary,
                    )
                    Text(
                        state.currentAddress.ifBlank { stringResource(R.string.connect_current_sub) },
                        fontSize = LinNasType.OVERLINE.sp, color = c.onPrimary.copy(alpha = 0.78f),
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
                Box(
                    Modifier.clip(RoundedCornerShape(999.dp)).background(c.onPrimary.copy(alpha = 0.16f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        stringResource(if (state.currentAddress.isBlank()) R.string.connect_not_set else R.string.connect_connected),
                        fontSize = LinNasType.OVERLINE.sp, fontWeight = FontWeight.SemiBold, color = c.onPrimary,
                    )
                }
            }
        }

        // 局域网扫描
        SubSection(stringResource(R.string.connect_found))
        SubCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.connect_scan),
                        fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.SemiBold, color = c.text,
                    )
                    Text(
                        stringResource(R.string.connect_scan_sub),
                        fontSize = LinNasType.CAPTION.sp, color = c.textDim, modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (state.scanning) {
                    CircularProgressIndicator(Modifier.size(18.dp), color = c.primary, strokeWidth = 2.dp)
                } else {
                    Box(
                        Modifier.clip(RoundedCornerShape(10.dp)).background(c.primary.copy(alpha = 0.12f))
                            .clickable { onScan() }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(stringResource(R.string.connect_scan), fontSize = LinNasType.CAPTION.sp, fontWeight = FontWeight.SemiBold, color = c.primary)
                    }
                }
            }
            if (state.servers.isEmpty() && !state.scanning) {
                Text(
                    stringResource(R.string.connect_scan_hint),
                    fontSize = LinNasType.CAPTION.sp, color = c.textDim, modifier = Modifier.padding(top = 10.dp),
                )
            }
            state.servers.forEach { server ->
                ServerRow(server = server, onClick = { onPick(server) })
            }
        }

        // 手动输入
        SubSection(stringResource(R.string.connect_manual))
        SubCard {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(c.surfaceHigh.copy(alpha = 0.7f))
                    .border(1.dp, c.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painterResource(R.drawable.ic_globe), contentDescription = null,
                    tint = c.textDim, modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(8.dp))
                BasicTextField(
                    value = state.input,
                    onValueChange = { state.input = it },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = LinNasType.BODY_SMALL.sp, color = c.text),
                    cursorBrush = SolidColor(c.primary),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        if (state.input.isEmpty()) {
                            Text(stringResource(R.string.connect_hint), fontSize = LinNasType.BODY_SMALL.sp, color = c.textDim.copy(alpha = 0.6f))
                        }
                        inner()
                    },
                )
            }
            Spacer(Modifier.height(10.dp))
            // 扫码连接:与「连接」按钮同高,描边样式;识别电脑端 /api/pair/qr 的配对码
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp))
                    .border(1.dp, c.primary.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                    .clickable(enabled = !state.connecting) { onQr() },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painterResource(R.drawable.ic_scan), contentDescription = null,
                    tint = c.primary, modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.connect_qr), fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.SemiBold, color = c.primary)
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp))
                    .background(c.primary).clickable(enabled = !state.connecting) { onConnect() },
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.connecting) {
                    CircularProgressIndicator(Modifier.size(16.dp), color = c.onPrimary, strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.connect_testing), fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.SemiBold, color = c.onPrimary)
                } else {
                    Text(stringResource(R.string.connect_action), fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.SemiBold, color = c.onPrimary)
                }
            }
            if (state.message.isNotBlank()) {
                Text(
                    state.message,
                    fontSize = LinNasType.CAPTION.sp,
                    color = if (state.error) c.danger else c.textDim,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }

        // 最近连接
        if (state.history.isNotEmpty()) {
            SubSection(stringResource(R.string.connect_recent))
            SubCard {
                state.history.forEach { server ->
                    ServerRow(server = server, onClick = { state.input = server.address; onConnect() })
                }
            }
        }
        Text(
            stringResource(R.string.connect_note),
            fontSize = LinNasType.CAPTION.sp, color = c.textDim, lineHeight = 15.sp,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun ServerRow(server: ConnectServer, onClick: () -> Unit) {
    val c = LocalLinNasColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(c.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_server), contentDescription = null, tint = c.primary, modifier = Modifier.size(16.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(server.name.ifBlank { "LinNasPro" }, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Medium, color = c.text)
            Text(
                if (server.version.isBlank()) server.address else server.address + " · v" + server.version,
                fontSize = LinNasType.CAPTION.sp, color = c.textDim,
                modifier = Modifier.padding(top = 1.dp),
            )
        }
        if (!server.verified) {
            Text(
                stringResource(R.string.connect_unverified_badge),
                fontSize = LinNasType.CAPTION.sp, color = c.textDim,
                modifier = Modifier.padding(end = 6.dp),
            )
        }
        Text(
            stringResource(R.string.connect_pick),
            fontSize = LinNasType.CAPTION.sp, fontWeight = FontWeight.SemiBold, color = c.primary,
        )
    }
}