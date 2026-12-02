package com.linnaspro.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors

/** 「连接与账号」二级页需要随连接/登录/指纹状态刷新的文案与开关。 */
@Stable
class SettingsConnectionState {
    var serverTitle by mutableStateOf("未连接")
    var serverSubtitle by mutableStateOf("")
    var tokenLabel by mutableStateOf("")
    var loginUserLabel by mutableStateOf("未登录(口令访问)")
    var loggedIn by mutableStateOf(false)
    var bioEnabled by mutableStateOf(false)
}

/**
 * 设置 →「连接与账号」二级页。
 *
 * Phase B③-2:从 `activity_main.xml` 的 `settingsPageConnection` 整段(连接 / 账号 / 服务器与安全 三张卡)
 * 搬成 Compose;尺寸沿用原样式(56dp 行、42dp 圆形图标底、16dp 圆角卡片、1dp 描边)。
 */
@Composable
fun SettingsConnectionScreen(
    state: SettingsConnectionState,
    onScan: () -> Unit,
    onManual: () -> Unit,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
    onChangeToken: () -> Unit,
    onBio: (Boolean) -> Unit,
    onSysInfo: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    Column(modifier = modifier.fillMaxWidth()) {
        SettingsSectionTitle("连接", Modifier.padding(top = 20.dp, bottom = 10.dp))
        SettingsGroupCard {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsIconTile(R.drawable.ic_server)
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text("当前服务器", fontSize = 12.sp, color = colors.textDim)
                    Text(
                        state.serverTitle,
                        fontSize = 16.sp,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                    if (state.serverSubtitle.isNotBlank()) {
                        Text(
                            state.serverSubtitle,
                            fontSize = 12.sp,
                            color = colors.textDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    if (state.tokenLabel.isNotBlank()) {
                        Text(
                            state.tokenLabel,
                            fontSize = 12.sp,
                            color = colors.textDim,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
            HorizontalDivider(color = colors.outline, thickness = 1.dp, modifier = Modifier.padding(start = 16.dp))
            SettingsChevronRow(R.drawable.ic_scan, "扫描局域网", onScan)
            HorizontalDivider(color = colors.outline, thickness = 1.dp, modifier = Modifier.padding(start = 72.dp))
            SettingsChevronRow(R.drawable.ic_manual, "手动输入地址", onManual)
        }

        SettingsSectionTitle("账号", Modifier.padding(top = 24.dp, bottom = 10.dp))
        SettingsGroupCard {
            Row(
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp)
                    .padding(start = 16.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsIconTile(R.drawable.ic_user)
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text("登录状态", fontSize = 15.sp, color = colors.text)
                    Text(
                        state.loginUserLabel,
                        fontSize = 12.sp,
                        color = colors.textDim,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (state.loggedIn) {
                    SettingsChipButton("退出", colors.textDim, onLogout)
                } else {
                    SettingsChipButton("登录", colors.primary, onLogin)
                }
            }
        }

        SettingsSectionTitle("服务器与安全", Modifier.padding(top = 24.dp, bottom = 10.dp))
        SettingsGroupCard {
            SettingsChevronRow(R.drawable.ic_key, "改访问口令", onChangeToken)
            HorizontalDivider(color = colors.outline, thickness = 1.dp, modifier = Modifier.padding(start = 72.dp))
            Row(
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp)
                    .clickable { onBio(!state.bioEnabled) }
                    .padding(start = 16.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsIconTile(R.drawable.ic_login_fingerprint)
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text("生物识别", fontSize = 15.sp, color = colors.text)
                    Text(
                        "指纹登录与保险箱解锁",
                        fontSize = 12.sp,
                        color = colors.textDim,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Switch(checked = state.bioEnabled, onCheckedChange = onBio)
            }
            HorizontalDivider(color = colors.outline, thickness = 1.dp, modifier = Modifier.padding(start = 72.dp))
            SettingsChevronRow(R.drawable.ic_info, "系统信息", onSysInfo)
        }
    }
}

@Composable
internal fun SettingsSectionTitle(text: String, modifier: Modifier = Modifier) {
    val colors = LocalLinNasColors.current
    Text(text = text, fontSize = 14.sp, color = colors.text, modifier = modifier)
}

@Composable
internal fun SettingsGroupCard(content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalLinNasColors.current
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surface)
            .border(1.dp, colors.outline, shape),
        content = content,
    )
}

@Composable
internal fun SettingsIconTile(iconRes: Int) {
    val colors = LocalLinNasColors.current
    Box(
        modifier = Modifier.size(42.dp).clip(CircleShape).background(colors.surfaceHigh),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.fillMaxSize().padding(9.dp),
        )
    }
}

@Composable
private fun SettingsChevronRow(iconRes: Int, title: String, onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp)
            .clickable(onClick = onClick)
            .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SettingsIconTile(iconRes)
        Text(
            title,
            fontSize = 15.sp,
            color = colors.text,
            modifier = Modifier.weight(1f).padding(start = 14.dp),
        )
        Icon(
            painter = painterResource(R.drawable.ic_chevron),
            contentDescription = "进入",
            tint = colors.textDim,
            modifier = Modifier.padding(start = 8.dp).size(18.dp),
        )
    }
}

@Composable
private fun SettingsChipButton(label: String, color: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(36.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 13.sp, color = color)
    }
}

/** 供单元测试断言的不可变快照(避免测试里直接摸 Compose 状态)。 */
internal fun SettingsConnectionState.snapshot(): List<String> =
    listOf(serverTitle, serverSubtitle, tokenLabel, loginUserLabel, if (loggedIn) "logged" else "guest")

/** 行内容固定,顺序与 XML 版一致:扫描 → 手动 → 改口令 → 生物识别 → 系统信息。 */
internal val SETTINGS_CONNECTION_ROWS = listOf(
    "扫描局域网",
    "手动输入地址",
    "改访问口令",
    "生物识别",
    "系统信息",
)

@Suppress("unused")
private val previewSpacing = Arrangement.Center
