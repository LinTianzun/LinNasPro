package com.linnaspro.app.ui.share
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubAction
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.SubEmpty
import com.linnaspro.app.ui.common.SubKV
import com.linnaspro.app.ui.common.SubLoading
import com.linnaspro.app.ui.common.SubRow
import com.linnaspro.app.ui.common.SubSection
import com.linnaspro.app.ui.compose.ScreenTopBar
import com.linnaspro.app.ui.transfers.RowText

/**
 * 分享接收页的「选择保存位置」子页(整页,替换接收页正文)。
 *
 * 两层结构:先列可写库,进库后逐级列文件夹(只显示目录),库根也可以直接使用。
 * IO 由 `ShareReceiverActivity` 驱动:本文件只渲染
 * [ShareReceiverState] 上的选择器字段并回调 [ShareReceiverActions]。
 */
@Composable
fun ShareTargetPickerScreen(
    state: ShareReceiverState,
    actions: ShareReceiverActions,
    modifier: Modifier = Modifier,
) {
    val c = LocalLinNasColors.current
    Column(modifier.fillMaxSize().background(c.ink)) {
        ScreenTopBar(
            title = stringResource(R.string.share_target_pick_title),
            onBack = actions.closeTargetPicker,
        )
        Box(Modifier.weight(1f)) {
            SubColumn {
                if (state.pickerAtLibs) {
                    LibrarySection(state, actions)
                } else {
                    FolderSection(state, actions)
                }
            }
        }
        // 库列表层还没有可保存的目录,只有进库后才能确认。
        if (!state.pickerAtLibs) {
            HorizontalDivider(color = c.outline)
            Box(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                SubAction(
                    text = stringResource(R.string.share_target_pick_use),
                    primary = true,
                    enabled = ShareTargetLogic.canUseDir(state.pickerPath),
                    onClick = actions.pickerConfirm,
                )
            }
        }
    }
}

/** 第一层:可写库列表。 */
@Composable
private fun LibrarySection(state: ShareReceiverState, actions: ShareReceiverActions) {
    val c = LocalLinNasColors.current
    SubSection(stringResource(R.string.share_target_pick_libs))
    when {
        state.pickerLoading -> SubLoading()
        state.pickerError != null -> ErrorCard(state.pickerError!!, actions.pickerRetry)
        state.pickerLibs.isEmpty() -> {
            SubEmpty(stringResource(R.string.share_target_pick_no_writable))
            SubCard {
                SubAction(
                    text = stringResource(R.string.vc_retry),
                    primary = false,
                    onClick = actions.pickerRetry,
                )
            }
        }
        else -> SubCard {
            state.pickerLibs.forEachIndexed { index, lib ->
                if (index > 0) HorizontalDivider(color = c.outline.copy(alpha = 0.5f))
                SubRow(
                    iconRes = R.drawable.ic_library,
                    title = lib.name,
                    subtitle = lib.path,
                    card = false,
                    onClick = { actions.pickerEnter(ShareTargetLogic.libraryPath(lib)) },
                )
            }
        }
    }
}

/** 第二层:当前目录的文件夹列表 + 上一级 + 当前路径。 */
@Composable
private fun FolderSection(state: ShareReceiverState, actions: ShareReceiverActions) {
    val c = LocalLinNasColors.current
    val libs = if (state.pickerLibs.isNotEmpty()) state.pickerLibs else state.libs
    val current = ShareTargetLogic.dirDisplay(state.pickerPath, libs)
    SubSection(stringResource(R.string.share_target_pick_save_to))
    SubCard {
        SubKV(
            label = stringResource(R.string.share_target_dir),
            value = current.ifEmpty { stringResource(R.string.files_root) },
        )
    }
    SubCard {
        val parent = ShareTargetLogic.parentVpath(state.pickerPath)
        SubRow(
            iconRes = R.drawable.ic_folder,
            title = stringResource(R.string.vault_up_level),
            subtitle = if (parent.isEmpty()) {
                stringResource(R.string.files_root)
            } else {
                ShareTargetLogic.dirDisplay(parent, libs)
            },
            card = false,
            onClick = actions.pickerUp,
        )
    }
    when {
        state.pickerLoading -> SubLoading()
        state.pickerError != null -> ErrorCard(state.pickerError!!, actions.pickerRetry)
        state.pickerFolders.isEmpty() -> SubEmpty(stringResource(R.string.dir_picker_empty), kind = EmptyKind.Files)
        else -> SubCard {
            state.pickerFolders.forEachIndexed { index, entry ->
                if (index > 0) HorizontalDivider(color = c.outline.copy(alpha = 0.5f))
                SubRow(
                    iconRes = R.drawable.ic_folder,
                    title = entry.name,
                    card = false,
                    onClick = {
                        actions.pickerEnter(ShareTargetLogic.joinVpath(state.pickerPath, entry.name))
                    },
                )
            }
        }
    }
}

/** 失败态:原因 + 重试(不静默吞异常)。 */
@Composable
private fun ErrorCard(message: RowText, onRetry: () -> Unit) {
    val c = LocalLinNasColors.current
    SubCard {
        Text(
            shareText(message),
            fontSize = LinNasType.CAPTION.sp,
            lineHeight = 17.sp,
            color = c.danger,
            modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
        )
        SubAction(
            text = stringResource(R.string.vc_retry),
            primary = false,
            onClick = onRetry,
        )
    }
}
