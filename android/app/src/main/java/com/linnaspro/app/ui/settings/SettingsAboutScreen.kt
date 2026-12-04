package com.linnaspro.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.linnaspro.app.R
import com.linnaspro.app.ui.common.SubKV

/**
 * 设置 →「关于」分区:版本、服务器、账号、口令 + 更新检查 / 开源许可入口。
 *
 * 文案口径与 [SettingsLogic.sysInfoGroups] 的「应用」分节一致;版本检查与关于页
 * 分别跳 [com.linnaspro.app.VersionCheckActivity] 与 [com.linnaspro.app.AboutActivity]。
 */
@Composable
fun SettingsAboutScreen(
    appVersionLabel: String,
    serverVersionLabel: String,
    serverHost: String,
    accountLabel: String,
    tokenSet: Boolean,
    onOpenVersionCheck: () -> Unit,
    onOpenAbout: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        SettingsSectionTitle(
            stringResource(R.string.settings_about),
            Modifier.padding(top = 20.dp, bottom = 10.dp),
        )
        SettingsGroupCard {
            Column(Modifier.padding(start = 16.dp, top = 6.dp, end = 16.dp, bottom = 10.dp)) {
                SubKV(stringResource(R.string.settings_about_app_version), appVersionLabel)
                SubKV(stringResource(R.string.settings_about_server_version), serverVersionLabel)
                SubKV(stringResource(R.string.settings_about_address), serverHost)
                SubKV(stringResource(R.string.settings_about_account), accountLabel)
                SubKV(
                    stringResource(R.string.settings_about_token),
                    stringResource(
                        if (tokenSet) R.string.settings_about_token_set else R.string.settings_about_token_unset,
                    ),
                )
            }
        }

        SettingsSectionTitle(
            stringResource(R.string.me_group_about),
            Modifier.padding(top = 20.dp, bottom = 10.dp),
        )
        SettingsGroupCard {
            SettingsChevronRow(
                iconRes = R.drawable.ic_update,
                title = stringResource(R.string.settings_version_check),
                onClick = onOpenVersionCheck,
            )
            SettingsRowDivider()
            SettingsChevronRow(
                iconRes = R.drawable.ic_info,
                title = stringResource(R.string.settings_about),
                onClick = onOpenAbout,
            )
        }
    }
}
