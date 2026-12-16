package com.linnaspro.app.ui.share
import com.linnaspro.app.ui.compose.LinAlertDialog
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.Entry
import com.linnaspro.app.Library
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.share.ShareFile
import com.linnaspro.app.share.ShareIntake
import com.linnaspro.app.ui.common.SubAction
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.SubEmpty
import com.linnaspro.app.ui.common.SubNote
import com.linnaspro.app.ui.common.SubRow
import com.linnaspro.app.ui.common.SubSection
import com.linnaspro.app.ui.compose.ScreenTopBar
import com.linnaspro.app.ui.transfers.RowText

/**
 * 分享接收页(整页 Compose)。
 *
 * 历史:系统分享进来时 [com.linnaspro.app.ShareReceiverActivity] 原本是透明窗口 +
 * `Sheet` 底部弹层 + `AlertDialog` 进度,页面本身由代码拼 View 构建(没有 XML 布局)。
 * 迁到 Compose 后同一批 IO 逻辑留在 Activity,这里只负责渲染:
 *
 * - 待发送:概览卡(数量 + 总大小)→ 文字预览 → 目标选择(对话空间 / 存储库)→
 *   文件列表(可逐个移除)→ 说明 → 底部主按钮;
 * - 上传中:当前文件 + 已传字节 + 进度条 + 取消;
 * - 失败:错误原因 + 重试 / 关闭;
 * - 未连接:先弹登录提示,与旧流程一致。
 *
 * 纯规则在 [ShareReceiverData](可 JVM 单测),状态在 [ShareReceiverState],
 * 回调在 [ShareReceiverActions]。
 */

/** 分享目标:对话空间(上传后合并成一条消息)或存储库(加入后台上传队列)。 */

@Composable
fun ShareReceiverScreen(
    state: ShareReceiverState,
    actions: ShareReceiverActions,
    modifier: Modifier = Modifier,
) {
    val c = LocalLinNasColors.current
    Column(modifier.fillMaxSize().background(c.ink)) {
        if (state.pickerVisible) {
            ShareTargetPickerScreen(state = state, actions = actions, modifier = Modifier.weight(1f))
        } else {
            ScreenTopBar(
                title = stringResource(R.string.share_receiver_title),
                onBack = actions.close,
            )
            when (state.phase) {
                SharePhase.READY -> ReadyBody(state, actions, Modifier.weight(1f))
                SharePhase.WORKING -> WorkingBody(state, actions, Modifier.weight(1f))
                SharePhase.ERROR -> ErrorBody(state, actions, Modifier.weight(1f))
            }
        }
    }
    if (!state.pickerVisible && state.loginRequired) LoginRequiredDialog(actions)
    if (!state.pickerVisible && state.confirmCancel) CancelUploadDialog(state, actions)
}

// ------------------------------------------------------------------ 待发送

@Composable
private fun ReadyBody(state: ShareReceiverState, actions: ShareReceiverActions, modifier: Modifier) {
    val c = LocalLinNasColors.current
    Column(modifier) {
        Box(Modifier.weight(1f)) {
            SubColumn {
                // 概览:图标 + 「分享到 LinNasPro」+ 数量/总大小/文字摘要(旧弹层标题 + 副标题)。
                SubCard {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Brick(leadIconOf(state), c.primary, 40.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.ui_share_to_linnaspro),
                                fontSize = LinNasType.BODY.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = c.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                shareText(state.overview),
                                fontSize = LinNasType.CAPTION.sp,
                                color = c.textDim,
                                modifier = Modifier.padding(top = 2.dp),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                if (!state.canStart) {
                    SubEmpty(
                        stringResource(R.string.ui_nothing_to_share),
                        stringResource(R.string.share_empty_hint),
                    )
                } else {
                    // 文字预览:旧弹层里文字单独一行,这里放在独立卡片里。
                    if (state.text.isNotBlank()) {
                        SubSection(stringResource(R.string.ui_text).trim())
                        SubCard {
                            SubNote(ShareIntake.snippet(state.text, 120))
                            if (state.textFromOtherApp) {
                                Text(
                                    stringResource(R.string.share_text_external_hint),
                                    fontSize = LinNasType.CAPTION.sp,
                                    lineHeight = 17.sp,
                                    color = LocalLinNasColors.current.danger,
                                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                                )
                            }
                        }
                    }

                    SubSection(stringResource(R.string.share_target_title))
                    SubCard {
                        TargetRow(
                            iconRes = R.drawable.ic_chat,
                            title = stringResource(R.string.ui_send_to_space),
                            subtitle = shareText(ShareReceiverData.spaceHint(state.files.size, state.text)),
                            selected = state.target == ShareTarget.SPACE,
                            onClick = { actions.selectTarget(ShareTarget.SPACE) },
                        )
                        // 只有文字时旧弹层不提供「上传到存储库」,这里保持一致。
                        if (state.files.isNotEmpty()) {
                            HorizontalDivider(color = c.outline.copy(alpha = 0.5f))
                            TargetRow(
                                iconRes = R.drawable.ic_upload,
                                title = stringResource(R.string.ui_upload_to_library),
                                subtitle = shareText(ShareReceiverData.storageHint(state.text)),
                                selected = state.target == ShareTarget.STORAGE,
                                onClick = { actions.selectTarget(ShareTarget.STORAGE) },
                            )
                            if (state.target == ShareTarget.STORAGE) {
                                HorizontalDivider(color = c.outline.copy(alpha = 0.5f))
                                // 目标位置可点:进「选择保存位置」子页,右上角提示「更换」。
                                SubRow(
                                    iconRes = R.drawable.ic_folder,
                                    title = stringResource(R.string.share_target_dir),
                                    subtitle = when {
                                        state.dirLoading -> stringResource(R.string.ui_preparing)
                                        state.dir.isNotBlank() -> state.dirLabel()
                                        else -> stringResource(R.string.share_target_dir_auto)
                                    },
                                    trailing = stringResource(R.string.share_target_change),
                                    card = false,
                                    onClick = actions.openTargetPicker,
                                )
                                val dirError = state.dirError
                                if (dirError != null) {
                                    Text(
                                        shareText(dirError),
                                        fontSize = LinNasType.CAPTION.sp,
                                        lineHeight = 16.sp,
                                        color = c.danger,
                                        modifier = Modifier.padding(bottom = 8.dp),
                                    )
                                }
                            }
                        }
                    }

                    if (state.files.isNotEmpty()) {
                        SubSection(
                            shareText(
                                RowText.Res(
                                    R.string.share_overview_files,
                                    listOf<Any>(state.files.size),
                                ),
                            ),
                        )
                        SubCard {
                            state.files.forEachIndexed { index, file ->
                                if (index > 0) HorizontalDivider(color = c.outline.copy(alpha = 0.5f))
                                FileRow(file) { actions.removeFile(file.uri) }
                            }
                        }
                    }

                    SubCard {
                        SubNote(stringResource(R.string.share_note))
                    }
                }
            }
        }
        ReadyFooter(state, actions)
    }
}

@Composable
private fun ReadyFooter(state: ShareReceiverState, actions: ShareReceiverActions) {
    val c = LocalLinNasColors.current
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(color = c.outline)
        Box(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            SubAction(
                text = shareText(ShareReceiverData.ctaText(state.target)),
                primary = true,
                enabled = state.canStart,
                onClick = actions.start,
            )
        }
    }
}

/** 目标单选行:图标砖 + 标题 + 副标题 + 右侧单选圆点。 */
@Composable
private fun TargetRow(
    iconRes: Int,
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val c = LocalLinNasColors.current
    val accent = if (selected) c.primary else c.textDim
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Brick(iconRes, accent)
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.Medium,
                color = if (selected) c.text else c.text.copy(alpha = 0.86f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle,
                fontSize = LinNasType.CAPTION.sp,
                color = c.textDim,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .border(1.5.dp, accent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(c.primary))
            }
        }
    }
}

/** 文件行:类型图标 + 名称 + 大小 + 移除。 */
@Composable
private fun FileRow(file: ShareFileUi, onRemove: () -> Unit) {
    val c = LocalLinNasColors.current
    Row(
        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Brick(drawableOf(file.kind), c.primary)
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text(
                file.name,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.Medium,
                color = c.text,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                shareText(file.sizeText),
                fontSize = LinNasType.CAPTION.sp,
                color = c.textDim,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(6.dp))
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.ft_remove_word),
                tint = c.textDim,
                modifier = Modifier.size(15.dp),
            )
        }
    }
}

// ------------------------------------------------------------------ 上传中

@Composable
private fun WorkingBody(state: ShareReceiverState, actions: ShareReceiverActions, modifier: Modifier) {
    val c = LocalLinNasColors.current
    Column(modifier) {
        Box(Modifier.weight(1f)) {
            SubColumn {
                SubCard {
                    Column(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
                        Text(
                            shareText(state.label),
                            fontSize = LinNasType.BODY.sp,
                            fontWeight = FontWeight.Medium,
                            color = c.text,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val bytes = state.bytes
                        if (bytes != null) {
                            Text(
                                shareText(bytes),
                                fontSize = LinNasType.CAPTION.sp,
                                color = c.textDim,
                                modifier = Modifier.padding(top = 4.dp),
                                maxLines = 1,
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        ProgressTrack(state.fraction)
                    }
                }
                SubCard {
                    SubAction(
                        text = stringResource(R.string.share_cancel_upload),
                        primary = false,
                        onClick = actions.cancelWork,
                    )
                }
                SubCard {
                    SubNote(stringResource(R.string.share_working_note))
                }
            }
        }
    }
}

/** 进度条:有占比时确定进度,否则显示一条窄的「进行中」条。 */
@Composable
private fun ProgressTrack(fraction: Float?) {
    val c = LocalLinNasColors.current
    Box(
        Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(c.primary.copy(alpha = 0.16f)),
    ) {
        if (fraction == null) {
            Box(
                Modifier
                    .fillMaxWidth(0.28f)
                    .height(6.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(c.primary.copy(alpha = 0.7f)),
            )
        } else {
            Box(
                Modifier
                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .height(6.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(
                        Brush.horizontalGradient(
                            listOf(c.primary.copy(alpha = 0.85f), c.primary),
                        ),
                    ),
            )
        }
    }
}

// ------------------------------------------------------------------ 失败

@Composable
private fun ErrorBody(state: ShareReceiverState, actions: ShareReceiverActions, modifier: Modifier) {
    val c = LocalLinNasColors.current
    Column(modifier) {
        Box(Modifier.weight(1f)) {
            SubColumn {
                SubCard {
                    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                        Text(
                            stringResource(R.string.ui_sharing_failed),
                            fontSize = LinNasType.BODY.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = c.danger,
                        )
                        Text(
                            state.error,
                            fontSize = LinNasType.CAPTION.sp,
                            lineHeight = 17.sp,
                            color = c.textDim,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
                SubCard {
                    SubAction(
                        text = stringResource(R.string.vc_retry),
                        primary = true,
                        onClick = actions.retry,
                    )
                    SubAction(
                        text = stringResource(R.string.action_close),
                        primary = false,
                        onClick = actions.close,
                    )
                }
                SubCard {
                    // 结果页也让用户看到「将要重试的是什么」
                    SubNote(shareText(state.overview))
                }
                SubCard {
                    SubNote(stringResource(R.string.share_error_note))
                }
            }
        }
    }
}

// ------------------------------------------------------------------ 取消确认

/** 上传中按返回的确认框:继续上传 / 取消本次分享。 */
@Composable
private fun CancelUploadDialog(state: ShareReceiverState, actions: ShareReceiverActions) {
    val c = LocalLinNasColors.current
    LinAlertDialog(
        onDismissRequest = { state.dismissCancel() },
        title = {
            Text(
                stringResource(R.string.share_cancel_confirm_title),
                fontSize = LinNasType.SUBTITLE.sp,
                fontWeight = FontWeight.SemiBold,
                color = c.text,
            )
        },
        text = {
            Text(
                stringResource(R.string.share_cancel_confirm_body),
                fontSize = LinNasType.BODY_SMALL.sp,
                lineHeight = 19.sp,
                color = c.textDim,
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    state.dismissCancel()
                    actions.cancelWork()
                },
            ) {
                Text(stringResource(R.string.share_cancel_upload), color = c.danger)
            }
        },
        dismissButton = {
            TextButton(onClick = { state.dismissCancel() }) {
                Text(stringResource(R.string.share_keep_uploading), color = c.primary)
            }
        },
        containerColor = c.surfaceHigh,
    )
}

// ------------------------------------------------------------------ 未连接

/** 未连接 / 未登录:与旧 `promptLogin()` 的两按钮语义一致(去登录 / 取消)。 */
@Composable
private fun LoginRequiredDialog(actions: ShareReceiverActions) {
    LinAlertDialog(
        onDismissRequest = actions.close,
        title = { Text(stringResource(R.string.ui_sign_in_and_connect_to)) },
        text = { Text(stringResource(R.string.ui_sharing_to_linnaspro_requires_connecting)) },
        confirmButton = {
            TextButton(onClick = actions.openLogin) {
                Text(stringResource(R.string.ui_open_sign_in))
            }
        },
        dismissButton = {
            TextButton(onClick = actions.close) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

// ------------------------------------------------------------------ 小件

/** 34dp(或指定尺寸)的 12% 主色图标砖,与 [SubCard] 内的行保持同一视觉口径。 */
@Composable
private fun Brick(iconRes: Int, accent: Color, size: Dp = 34.dp) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(10.dp))
            .background(
                Brush.verticalGradient(
                    listOf(accent.copy(alpha = 0.20f), accent.copy(alpha = 0.10f)),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(size * 0.52f),
        )
    }
}

/** 概览卡图标:有文件取第一份的类型图标,纯文字用对话图标。 */
private fun leadIconOf(state: ShareReceiverState): Int =
    state.files.firstOrNull()?.let { drawableOf(it.kind) } ?: R.drawable.ic_chat

/** 文件类型 → 图标资源。 */
private fun drawableOf(kind: ShareFileKind): Int = when (kind) {
    ShareFileKind.IMAGE -> R.drawable.ic_image
    ShareFileKind.VIDEO -> R.drawable.ic_video
    ShareFileKind.AUDIO -> R.drawable.ic_music
    ShareFileKind.OTHER -> R.drawable.ic_file
}

/** 文案解析:资源词条走 stringResource,嵌套参数递归解析(与传输页同一套做法)。 */
@Composable
internal fun shareText(text: RowText): String = when (text) {
    is RowText.Lit -> text.text
    is RowText.Join -> {
        val sb = StringBuilder()
        for (part in text.parts) sb.append(shareText(part))
        sb.toString()
    }
    is RowText.Res -> {
        val args = ArrayList<Any>(text.args.size)
        for (arg in text.args) args += if (arg is RowText) shareText(arg) else arg
        stringResource(text.id, *args.toTypedArray())
    }
}
