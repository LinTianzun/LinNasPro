package com.linnaspro.app.ui.settings
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors

/**
 * 设置 →「安全」分区:生物识别、会话管理、修改密码、退出登录。
 *
 * 生物识别开关由 Activity 调 `BiometricGate.setEnabled`(与旧
 * `SettingsConnectionScreen` 的 `onBio` 同一实现);会话列表跳
 * [com.linnaspro.app.SessionsActivity];修改密码走
 * [ChangePasswordActivity](旧 `SettingsTabController.changePasswordFlow` 的 Compose 替代)。
 */
@Composable
fun SettingsSecurityScreen(
    bioEnabled: Boolean,
    bioAvailable: Boolean,
    onBio: (Boolean) -> Unit,
    onOpenSessions: () -> Unit,
    onChangePassword: () -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    Column(modifier = modifier.fillMaxWidth()) {
        SettingsSectionTitle(
            stringResource(R.string.me_group_security),
            Modifier.padding(top = 20.dp, bottom = 10.dp),
        )
        SettingsGroupCard {
            Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingsIconTile(R.drawable.ic_login_fingerprint)
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(stringResource(R.string.settings_biometric), fontSize = LinNasType.BODY.sp, color = colors.text)
                        Text(
                            stringResource(
                                if (bioAvailable) {
                                    R.string.settings_biometric_sub
                                } else {
                                    R.string.prefs_biometric_unavailable
                                },
                            ),
                            fontSize = LinNasType.CAPTION.sp,
                            color = colors.textDim,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    Switch(checked = bioEnabled, onCheckedChange = onBio, enabled = bioAvailable)
                }
            }
            SettingsRowDivider(inset = 16.dp)
            SettingsChevronRow(
                iconRes = R.drawable.ic_session,
                title = stringResource(R.string.settings_sessions),
                onClick = onOpenSessions,
            )
            SettingsRowDivider(inset = 16.dp)
            SettingsChevronRow(
                iconRes = R.drawable.ic_key,
                title = stringResource(R.string.me_item_password),
                onClick = onChangePassword,
            )
            SettingsRowDivider(inset = 16.dp)
            SettingsChevronRow(
                iconRes = R.drawable.ic_lock,
                title = stringResource(R.string.action_logout),
                onClick = onLogout,
            )
        }
    }
}
