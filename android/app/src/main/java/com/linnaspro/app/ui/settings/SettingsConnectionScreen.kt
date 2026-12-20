package com.linnaspro.app.ui.settings
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import androidx.compose.ui.res.stringResource

/** 「连接与账号」二级页需要随连接/登录/指纹状态刷新的文案与开关。 */
@Stable
class SettingsConnectionState {
    var serverTitle by mutableStateOf("")
    var serverSubtitle by mutableStateOf("")
    var tokenLabel by mutableStateOf("")
    var loginUserLabel by mutableStateOf("")
    var loggedIn by mutableStateOf(false)
    var bioEnabled by mutableStateOf(false)
    /** TLS(B6):当前连接是否加密、以及固定下来的证书指纹(冒号形态,仅展示用)。 */
    var tlsEnabled by mutableStateOf(false)
    var tlsFingerprint by mutableStateOf("")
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
    /** TLS(B6):清除已记录的指纹,下次连接重新「首次信任」。 */
    onRetrust: () -> Unit = {},
    /** 旧「发现服务器」弹层里的「扫码配对」;为 null 时不显示该行(保持旧测试/帧不变)。 */
    onQrPair: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    Column(modifier = modifier.fillMaxWidth()) {
        SettingsSectionTitle(stringResource(R.string.settings_section_connect), Modifier.padding(top = 20.dp, bottom = 10.dp))
        SettingsGroupCard {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsIconTile(R.drawable.ic_server)
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(stringResource(R.string.settings_current_server), fontSize = LinNasType.CAPTION.sp, color = colors.textDim)
                    Text(
                        state.serverTitle.ifBlank { stringResource(R.string.settings_status_disconnected) },
                        fontSize = LinNasType.SUBTITLE.sp,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                    if (state.serverSubtitle.isNotBlank()) {
                        Text(
                            state.serverSubtitle,
                            fontSize = LinNasType.CAPTION.sp,
                            color = colors.textDim,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    if (state.tokenLabel.isNotBlank()) {
                        Text(
                            state.tokenLabel,
                            fontSize = LinNasType.CAPTION.sp,
                            color = colors.textDim,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
            HorizontalDivider(color = colors.outline, thickness = 1.dp, modifier = Modifier.padding(start = 16.dp))
            SettingsChevronRow(R.drawable.ic_scan, stringResource(R.string.settings_scan_lan), onScan)
            HorizontalDivider(color = colors.outline, thickness = 1.dp, modifier = Modifier.padding(start = 72.dp))
            SettingsChevronRow(R.drawable.ic_manual, stringResource(R.string.settings_manual_address), onManual)
            if (onQrPair != null) {
                HorizontalDivider(color = colors.outline, thickness = 1.dp, modifier = Modifier.padding(start = 72.dp))
                SettingsChevronRow(R.drawable.ic_grid, stringResource(R.string.settings_qr_pair), onQrPair)
            }
        }

        // P2-8：HTTP 明文连接风险提示（tlsEnabled=false 时展示，引导用户改用 https://）。
        if (!state.tlsEnabled && state.serverTitle.isNotBlank()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(colors.danger.copy(alpha = 0.10f))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.Top,
            ) {
                SettingsIconTile(R.drawable.ic_shield)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(
                        stringResource(R.string.settings_cleartext_warn_title),
                        fontSize = LinNasType.BODY_SMALL.sp,
                        color = colors.danger,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        stringResource(R.string.settings_cleartext_warn_body),
                        fontSize = LinNasType.CAPTION.sp,
                        color = colors.textDim,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
        }

        SettingsSectionTitle(stringResource(R.string.settings_section_account), Modifier.padding(top = 24.dp, bottom = 10.dp))
        SettingsGroupCard {
            Row(
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp)
                    .padding(start = 16.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsIconTile(R.drawable.ic_user)
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(stringResource(R.string.settings_login_status), fontSize = LinNasType.BODY.sp, color = colors.text)
                    Text(
                        state.loginUserLabel.ifBlank { stringResource(R.string.settings_status_guest) },
                        fontSize = LinNasType.CAPTION.sp,
                        color = colors.textDim,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (state.loggedIn) {
                    SettingsChipButton(stringResource(R.string.action_logout), colors.textDim, onLogout)
                } else {
                    SettingsChipButton(stringResource(R.string.action_login), colors.primary, onLogin)
                }
            }
        }

        SettingsSectionTitle(stringResource(R.string.settings_section_server_security), Modifier.padding(top = 24.dp, bottom = 10.dp))
        SettingsGroupCard {
            SettingsChevronRow(R.drawable.ic_key, stringResource(R.string.settings_change_token), onChangeToken)
            if (state.tlsEnabled) {
                HorizontalDivider(color = colors.outline, thickness = 1.dp, modifier = Modifier.padding(start = 72.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp)
                        .clickable { onRetrust() }
                        .padding(start = 16.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SettingsIconTile(R.drawable.ic_key)
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(stringResource(R.string.settings_tls_on), fontSize = LinNasType.BODY.sp, color = colors.text)
                        Text(
                            if (state.tlsFingerprint.isBlank()) stringResource(R.string.settings_tls_no_fingerprint)
                            else stringResource(R.string.settings_tls_fingerprint, state.tlsFingerprint),
                            fontSize = LinNasType.OVERLINE.sp,
                            color = colors.textDim,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
            HorizontalDivider(color = colors.outline, thickness = 1.dp, modifier = Modifier.padding(start = 72.dp))
            Row(
                modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 56.dp)
                    .clickable { onBio(!state.bioEnabled) }
                    .padding(start = 16.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SettingsIconTile(R.drawable.ic_login_fingerprint)
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(stringResource(R.string.settings_biometric), fontSize = LinNasType.BODY.sp, color = colors.text)
                    Text(
                        stringResource(R.string.settings_biometric_sub),
                        fontSize = LinNasType.CAPTION.sp,
                        color = colors.textDim,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Switch(checked = state.bioEnabled, onCheckedChange = onBio)
            }
            HorizontalDivider(color = colors.outline, thickness = 1.dp, modifier = Modifier.padding(start = 72.dp))
            SettingsChevronRow(R.drawable.ic_info, stringResource(R.string.settings_sysinfo), onSysInfo)
        }
    }
}

@Composable
internal fun SettingsSectionTitle(text: String, modifier: Modifier = Modifier) {
    val colors = LocalLinNasColors.current
    Text(text = text, fontSize = LinNasType.BODY.sp, color = colors.text, modifier = modifier)
}

@Composable
internal fun SettingsGroupCard(content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalLinNasColors.current
    val shape = RoundedCornerShape(18.dp)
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
internal fun SettingsChevronRow(
    iconRes: Int,
    title: String,
    onClick: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
) {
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
            fontSize = LinNasType.BODY.sp,
            color = colors.text,
            modifier = Modifier.weight(1f).padding(start = 14.dp),
        )
        trailing?.invoke()
        Icon(
            painter = painterResource(R.drawable.ic_chevron),
            contentDescription = stringResource(R.string.action_enter),
            tint = colors.textDim,
            modifier = Modifier.padding(start = 8.dp).size(18.dp),
        )
    }
}

@Composable
private fun SettingsChipButton(label: String, color: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            // 触控命中区 ≥48dp(视觉胶囊不变,靠上下 padding 撑大)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = LinNasType.BODY_SMALL.sp, color = color)
    }
}

/** 供单元测试断言的不可变快照(避免测试里直接摸 Compose 状态)。 */
internal fun SettingsConnectionState.snapshot(): List<String> =
    listOf(serverTitle, serverSubtitle, tokenLabel, loginUserLabel, if (loggedIn) "logged" else "guest")

/** 行内容固定,顺序与 XML 版一致:扫描 → 手动 → 改口令 → 生物识别 → 系统信息。 */
internal val SETTINGS_CONNECTION_ROWS = listOf(
    R.string.settings_scan_lan,
    R.string.settings_manual_address,
    R.string.settings_change_token,
    R.string.settings_biometric,
    R.string.settings_sysinfo,
)
