package com.linnaspro.app.ui.connect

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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubSection

/** 发现到的一台服务器。 */
data class ConnectServer(val name: String, val address: String)

@Stable
class ServerConnectState {
    var current by mutableStateOf("")
    var input by mutableStateOf("")
    var scanning by mutableStateOf(false)
    var servers by mutableStateOf<List<ConnectServer>>(emptyList())
    var message by mutableStateOf("")
}

/** 「连接服务器」独立页:当前地址 + 手动输入 + mDNS 局域网发现 + 连接。 */
@Composable
fun ServerConnectScreen(
    state: ServerConnectState,
    onScan: () -> Unit,
    onConnect: () -> Unit,
) {
    val c = LocalLinNasColors.current
    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SubSection(stringResource(R.string.connect_current))
        SubCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(c.primary.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("NAS", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = c.primary)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        state.current.ifBlank { stringResource(R.string.connect_not_set) },
                        fontSize = 13.sp, fontWeight = FontWeight.Medium, color = c.text,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(stringResource(R.string.connect_current_sub), fontSize = 10.5.sp, color = c.textDim)
                }
            }
        }
        SubSection(stringResource(R.string.connect_manual))
        SubCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(
                    value = state.input,
                    onValueChange = { state.input = it },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 13.sp, color = c.text),
                    cursorBrush = SolidColor(c.primary),
                    modifier = Modifier.weight(1f),
                    decorationBox = { inner ->
                        if (state.input.isEmpty()) {
                            Text(
                                stringResource(R.string.connect_hint),
                                fontSize = 13.sp, color = c.textDim.copy(alpha = 0.6f),
                            )
                        }
                        inner()
                    },
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(
                    text = stringResource(R.string.connect_scan),
                    primary = false,
                    onClick = onScan,
                    modifier = Modifier.weight(1f),
                )
                PillButton(
                    text = stringResource(R.string.connect_action),
                    primary = true,
                    onClick = onConnect,
                    modifier = Modifier.weight(1f),
                )
            }
            if (state.message.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(state.message, fontSize = 10.5.sp, color = c.danger)
            }
        }
        if (state.servers.isNotEmpty()) {
            SubSection(stringResource(R.string.connect_found))
            SubCard {
                state.servers.forEach { s ->
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                state.input = "http://" + s.address
                                state.message = ""
                            }
                            .padding(vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(s.name, fontSize = 12.5.sp, color = c.text)
                            Text(s.address, fontSize = 10.5.sp, color = c.textDim)
                        }
                        Text(stringResource(R.string.connect_pick), fontSize = 10.5.sp, color = c.primary)
                    }
                }
            }
        } else if (state.scanning) {
            Text(stringResource(R.string.connect_scanning), fontSize = 11.sp, color = c.textDim)
        }
    }
}

@Composable
private fun PillButton(text: String, primary: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = LocalLinNasColors.current
    Box(
        modifier
            .height(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (primary) c.primary else c.surfaceHigh)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.Medium,
            color = if (primary) c.onPrimary else c.text,
        )
    }
}
