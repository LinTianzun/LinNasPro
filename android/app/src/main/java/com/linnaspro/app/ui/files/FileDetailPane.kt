package com.linnaspro.app.ui.files
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.ui.loadThumb

import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.load
import com.linnaspro.app.Entry
import com.linnaspro.app.FileFormat
import com.linnaspro.app.FileKinds
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors

/**
 * D1:平板/大屏文件页右栏的「文件详情」。
 *
 * 与左栏列表同处文件页容器(不新建 Activity):左栏选中某个文件 → 这里显示
 * 名称 / 类型 / 大小 / 路径 / 修改时间 / 缩略图,并提供「预览」「下载」两个动作;
 * 未选中时显示「选择文件查看详情」。小屏不渲染此栏(容器 GONE)。
 */
@Stable
class FileDetailPaneState {
    // 用私有状态 + 只读访问器暴露:Compose 读到的仍是 Compose 状态,外部无法绕过 show/clear 改状态。
    private var currentEntry: Entry? by mutableStateOf(null)
    private var currentVpath: String by mutableStateOf("")

    /** 当前选中的文件;目录不会进详情栏(点目录仍是进入下一级)。 */
    val entry: Entry? get() = currentEntry

    /** 选中文件的完整虚拟路径(目录列表里的 Entry.vpath 为空,由列表侧拼好传入)。 */
    val vpath: String get() = currentVpath

    /** 左栏高亮用(与列表行的 key 同源)。 */
    val selectedKey: String? get() = if (currentEntry == null) null else currentVpath.ifEmpty { null }

    fun show(e: Entry, vp: String) {
        currentEntry = e
        currentVpath = vp
    }

    fun clear() {
        currentEntry = null
        currentVpath = ""
    }
}

@Composable
fun FileDetailPane(
    state: FileDetailPaneState,
    thumbUrlOf: (String) -> String,
    onOpen: (Entry, String) -> Unit,
    onDownload: (Entry, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    val entry = state.entry
    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (entry == null) {
            EmptyDetail()
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
            ) {
                PreviewBox(entry = entry, vpath = state.vpath, thumbUrlOf = thumbUrlOf)
                Text(
                    text = entry.name,
                    color = colors.text,
                    fontSize = LinNasType.SUBTITLE.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 14.dp),
                )
                Text(
                    text = kindLabel(entry),
                    color = colors.textDim,
                    fontSize = LinNasType.CAPTION.sp,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Spacer(Modifier.height(14.dp))
                InfoRow(stringResource(R.string.label_type), kindLabel(entry))
                InfoRow(stringResource(R.string.label_size), if (entry.isDir) "-" else FileFormat.size(entry.size))
                InfoRow(
                    stringResource(R.string.label_modified),
                    if (entry.modTime > 0) FileFormat.date(entry.modTime) else "-",
                )
                InfoRow(stringResource(R.string.label_path), state.vpath.ifEmpty { entry.name })
                Spacer(Modifier.height(18.dp))
                Row(modifier = Modifier.fillMaxWidth()) {
                    DetailActionButton(
                        text = stringResource(R.string.detail_open),
                        filled = true,
                        onClick = { onOpen(entry, state.vpath) },
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(10.dp))
                    DetailActionButton(
                        text = stringResource(R.string.detail_download),
                        filled = false,
                        onClick = { onDownload(entry, state.vpath) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/** 未选中文件时的空态(文案进 res,便于多语言)。 */
@Composable
private fun EmptyDetail() {
    val colors = LocalLinNasColors.current
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .background(colors.surfaceHigh.copy(alpha = 0.6f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_file),
                contentDescription = null,
                tint = colors.textDim,
                modifier = Modifier.size(26.dp),
            )
        }
        Text(
            text = stringResource(R.string.detail_empty_hint),
            color = colors.textDim,
            fontSize = LinNasType.BODY_SMALL.sp,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

/** 缩略图区域:视频 / 图片走 Coil(与列表同一套 URL),其余显示类型图标。 */
@Composable
private fun PreviewBox(entry: Entry, vpath: String, thumbUrlOf: (String) -> String) {
    val colors = LocalLinNasColors.current
    val ext = entry.name.substringAfterLast('.', "").lowercase()
    val url = if (!entry.isDir && vpath.isNotEmpty() && (ext in FileKinds.VIDEO || ext in FileKinds.IMAGE)) {
        thumbUrlOf(vpath)
    } else {
        null
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surfaceHigh)
            .border(1.dp, colors.outline.copy(alpha = 0.6f), RoundedCornerShape(14.dp)),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                },
                update = { view ->
                    view.loadThumb(url) {
                        crossfade(true)
                        placeholder(R.drawable.ic_image)
                        error(R.drawable.ic_image)
                    }
                },
            )
        } else {
            Icon(
                painter = painterResource(iconOf(entry)),
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(44.dp),
            )
        }
    }
}

/** 类型图标(与列表行同一映射,详情栏单独一份避免耦合 ListRow)。 */
private fun iconOf(e: Entry): Int {
    if (e.isDir) return R.drawable.ic_folder
    val ext = e.name.substringAfterLast('.', "").lowercase()
    return when (ext) {
        in FileKinds.VIDEO -> R.drawable.ic_video
        in FileKinds.IMAGE -> R.drawable.ic_image
        in FileKinds.AUDIO -> R.drawable.ic_music
        else -> R.drawable.ic_file
    }
}

/** 类型文案:目录 / 视频 / 图片 / 音频复用既有资源,其它显示大写扩展名。 */
@Composable
private fun kindLabel(e: Entry): String {
    if (e.isDir) return stringResource(R.string.detail_folder)
    val ext = e.name.substringAfterLast('.', "").lowercase()
    return when {
        ext in FileKinds.VIDEO -> stringResource(R.string.media_video)
        ext in FileKinds.IMAGE -> stringResource(R.string.media_image)
        ext in FileKinds.AUDIO -> stringResource(R.string.media_music)
        ext.isEmpty() -> stringResource(R.string.detail_file)
        else -> ext.uppercase()
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    val colors = LocalLinNasColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            color = colors.textDim,
            fontSize = LinNasType.CAPTION.sp,
            modifier = Modifier.width(76.dp),
        )
        Text(
            text = value,
            color = colors.text,
            fontSize = LinNasType.BODY_SMALL.sp,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 详情栏动作按钮:主操作实心、次操作描边(与仓库 Compose 风格一致,不引入 M3 Button)。 */
@Composable
private fun DetailActionButton(
    text: String,
    filled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    Box(
        modifier = modifier
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (filled) colors.primary else colors.surfaceHigh)
            .then(
                if (filled) {
                    Modifier
                } else {
                    Modifier.border(1.dp, colors.outline, RoundedCornerShape(14.dp))
                },
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (filled) colors.onPrimary else colors.text,
            fontSize = LinNasType.BODY.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}