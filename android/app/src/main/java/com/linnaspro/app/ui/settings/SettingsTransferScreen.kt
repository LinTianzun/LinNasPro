package com.linnaspro.app.ui.settings
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors

/**
 * 设置 →「传输」分区(旧 XML 设置页的习惯项 + 新 Compose 分区)。
 *
 * 上传限速:写 `UploadService.PREF_LIMIT_ON / PREF_LIMIT_KBPS`,校验规则在 [SettingsLogic](纯函数可单测)。
 * 下载保存位置:系统 SAF 选目录(`OpenDocumentTree`),由 Activity 处理,这里只发事件。
 * 备份入口:跳到 [com.linnaspro.app.ui.backup.BackupActivity](旧 `SettingsTabController.setupBackup` 的等价页)。
 */
@Composable
fun SettingsTransferScreen(
    limitOn: Boolean,
    limitText: String,
    downloadName: String,
    onLimitToggle: (Boolean) -> Unit,
    onLimitText: (String) -> Unit,
    onSaveLimit: () -> Unit,
    onPickDownloadDir: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenBackupDevices: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    Column(modifier = modifier.fillMaxWidth()) {
        SettingsSectionTitle(
            stringResource(R.string.me_group_transfer),
            Modifier.padding(top = 20.dp, bottom = 10.dp),
        )
        SettingsGroupCard {
            Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SettingsIconTile(R.drawable.ic_upload)
                    Column(Modifier.weight(1f).padding(start = 14.dp)) {
                        Text(stringResource(R.string.settings_upload_limit), fontSize = LinNasType.BODY.sp, color = colors.text)
                        Text(
                            stringResource(SettingsLogic.uploadLimitHintRes(limitOn)),
                            fontSize = LinNasType.CAPTION.sp,
                            color = colors.textDim,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    Switch(checked = limitOn, onCheckedChange = onLimitToggle)
                }
                if (limitOn) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = limitText,
                            onValueChange = onLimitText,
                            singleLine = true,
                            label = { Text(stringResource(R.string.settings_upload_limit_value), fontSize = LinNasType.CAPTION.sp) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onSaveLimit, modifier = Modifier.padding(start = 8.dp)) {
                            Text(stringResource(R.string.settings_save), fontSize = LinNasType.BODY_SMALL.sp, color = colors.primary)
                        }
                    }
                }
            }
        }

        SettingsSectionTitle(
            stringResource(R.string.me_item_download_dir),
            Modifier.padding(top = 20.dp, bottom = 10.dp),
        )
        SettingsGroupCard {
            SettingsChevronRow(
                iconRes = R.drawable.ic_folder,
                title = stringResource(R.string.me_item_download_dir),
                onClick = onPickDownloadDir,
            ) {
                Text(
                    downloadName.ifBlank { stringResource(R.string.download_dir_default) },
                    fontSize = LinNasType.CAPTION.sp,
                    color = colors.textDim,
                )
            }
        }

        SettingsSectionTitle(
            stringResource(R.string.me_item_backup),
            Modifier.padding(top = 20.dp, bottom = 10.dp),
        )
        SettingsGroupCard {
            SettingsChevronRow(
                iconRes = R.drawable.ic_cloud,
                title = stringResource(R.string.me_item_backup),
                onClick = onOpenBackup,
            )
            SettingsRowDivider()
            SettingsChevronRow(
                iconRes = R.drawable.ic_devices,
                title = stringResource(R.string.me_item_backup_devices),
                onClick = onOpenBackupDevices,
            )
        }
    }
}
