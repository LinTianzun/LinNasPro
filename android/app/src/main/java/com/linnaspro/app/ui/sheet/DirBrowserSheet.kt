package com.linnaspro.app.ui.sheet

import androidx.compose.runtime.mutableIntStateOf

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.linnaspro.app.Haptics
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasRadius
import com.linnaspro.app.compose.LinNasSpace
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors

/**
 * 目录选择器里的一行。
 *
 * - 普通目录:点击进入下一层;`longPick` 为真时长按把整个目录加入多选。
 * - 文件:`pickOnClick` 为真,点击即勾选。
 * - 「当前文件夹」「根目录」这类动作行也是 `DirEntry`,只是 `pickOnClick` 决定点击行为。
 */
data class DirEntry(
    val label: String,
    val path: String,
    val isDir: Boolean = true,
    /** 多选模式:点击即勾选(文件、以及「导入当前文件夹」这种整体项)。 */
    val pickOnClick: Boolean = false,
    /** 多选模式:长按把整个目录加入选择(旧 Sheet 版行为)。 */
    val longPick: Boolean = false,
)

/**
 * 目录选择器的完整描述:文案、数据来源与主动作。
 *
 * 导航状态(当前路径、已勾选项)由 [DirBrowserSheet] 内部持有,调用方只在
 * `onPrimary` 里拿到最终结果;`onPrimary` 返回非空字符串表示就地报错、弹层不关。
 */
class DirBrowserState(
    val title: String,
    val primaryLabel: String,
    val cancelLabel: String,
    /** 面包屑文案,参数是当前路径。 */
    val crumbText: (path: String) -> String,
    /** 读一层的条目;失败请返回空列表(弹层不崩)。 */
    val loader: suspend (path: String) -> List<DirEntry>,
    /** 主动作:返回非空文案 = 显示在面板里并停在弹层中。 */
    val onPrimary: (path: String, picked: List<String>) -> String?,
    val subtitle: String? = null,
    /** 多选模式(导入文件):点文件勾选、长按目录整体加入。 */
    val multiSelect: Boolean = false,
    /** 固定置顶的动作行,例如保险箱的「根目录」。 */
    val rootEntry: DirEntry? = null,
    /** 置顶「存储库」快捷区:每个库一行,点击即定位到 `lib:<id>` 根(跨存储库移动/复制)。 */
    val quickEntries: List<DirEntry> = emptyList(),
    /** 按当前路径算出的「上一级」行;返回 null 表示已在顶层。 */
    val upEntry: ((path: String) -> DirEntry?)? = null,
    /** 多选模式下的「导入当前文件夹」行。 */
    val currentFolderEntry: ((path: String) -> DirEntry?)? = null,
    /** 多选为空时的提示文案。 */
    val pickedNoneHint: String? = null,
    /** 多选计数文案,参数是已选数量。 */
    val pickedCountText: ((Int) -> String)? = null,
    /** 可选:在当前目录下新建子目录。返回非空文案 = 报错并停在弹层;成功返回 null 后自动刷新列表。 */
    val onCreateFolder: (suspend (parent: String, name: String) -> String?)? = null,
    /** 新建子目录按钮文案(仅 [onCreateFolder] 非空时显示)。 */
    val newFolderLabel: String? = null,
    /** 新建子目录输入框占位文案。 */
    val newFolderHint: String? = null,
)

/**
 * A-18 第六批:Compose 版目录选择器。
 *
 * 替代 View 版 `ScreenScaffold.Sheet` + 手工 `LinearLayout`/`NestedScrollView` 的
 * 保险箱目录选择与存储库选择(含多选、长按加选、当前目录一键选中)。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DirBrowserSheet(state: DirBrowserState, onDismiss: () -> Unit) {
    val drag = rememberSheetDragState(onDismiss)
    val lin = LocalLinNasColors.current
    val view = LocalView.current
    val maxListHeight = (LocalConfiguration.current.screenHeightDp * 0.58f).dp

    var path by rememberSaveable { mutableStateOf("") }
    var rows by remember { mutableStateOf<List<DirEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    val picked = remember { mutableStateListOf<String>() }
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var newName by remember { mutableStateOf("") }
    var creating by remember { mutableStateOf(false) }

    LaunchedEffect(path, reload) {
        loading = true
        rows = try {
            state.loader(path)
        } catch (_: Exception) {
            emptyList()
        }
        loading = false
    }

    val actionRows = buildList {
        // 存储库快捷区放最上面,方便跨库选择目标。
        addAll(state.quickEntries)
        state.rootEntry?.let { add(it) }
        state.upEntry?.invoke(path)?.let { add(it) }
        state.currentFolderEntry?.invoke(path)?.let { add(it) }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            PanelColumn(drag = drag) {
                SheetDragHandle(drag, Modifier.align(Alignment.CenterHorizontally))
                Text(state.title, color = lin.text, fontWeight = FontWeight.Bold, fontSize = LinNasType.SUBTITLE.sp)
                state.subtitle?.let { Text(it, color = lin.textDim, fontSize = LinNasType.CAPTION.sp) }
                Text(
                    text = state.crumbText(path),
                    color = lin.textDim,
                    fontSize = LinNasType.CAPTION.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (state.multiSelect) {
                    val hint = if (picked.isEmpty()) {
                        state.pickedNoneHint
                    } else {
                        state.pickedCountText?.invoke(picked.size)
                    }
                    if (!hint.isNullOrBlank()) {
                        Text(hint, color = lin.textDim, fontSize = LinNasType.CAPTION.sp)
                    }
                }
                LazyColumn(
                    modifier = Modifier.heightIn(max = maxListHeight),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(actionRows + rows, key = { it.path + "|" + it.label + "|" + it.isDir }) { entry ->
                        val on = entry.path in picked
                        val rowShape = RoundedCornerShape(LinNasRadius.ROW.dp)
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(rowShape)
                                .background(if (on) lin.surfaceHigh else lin.surfaceHigh.copy(alpha = 0.4f))
                                .combinedClickable(
                                    onClick = {
                                        Haptics.tap(view)
                                        if (entry.pickOnClick) {
                                            if (!picked.remove(entry.path)) picked.add(entry.path)
                                        } else if (entry.isDir) {
                                            error = null
                                            path = entry.path
                                        }
                                    },
                                    onLongClick = if (entry.longPick) {
                                        {
                                            Haptics.tap(view)
                                            if (!picked.remove(entry.path)) picked.add(entry.path)
                                        }
                                    } else {
                                        null
                                    },
                                )
                                .padding(horizontal = LinNasSpace.rowInner, vertical = LinNasSpace.rowVertical),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                painter = painterResource(if (entry.isDir) R.drawable.ic_folder else R.drawable.ic_file),
                                contentDescription = null,
                                tint = if (entry.isDir) lin.primary else lin.textDim,
                                modifier = Modifier.size(20.dp),
                            )
                            Text(
                                text = (if (on) "\u2713 " else "") + entry.label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (on) lin.primary else lin.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    if (loading) {
                        item { Text("\u2026", color = lin.textDim, fontSize = LinNasType.BODY_SMALL.sp) }
                    }
                }
                val create = state.onCreateFolder
                if (create != null) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = newName,
                            onValueChange = { newName = it },
                            modifier = Modifier.weight(1f),
                            singleLine = true,
                            placeholder = {
                                Text(state.newFolderHint.orEmpty(), fontSize = LinNasType.BODY_SMALL.sp)
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = lin.primary,
                                unfocusedBorderColor = lin.outline,
                                focusedTextColor = lin.text,
                                unfocusedTextColor = lin.text,
                                cursorColor = lin.primary,
                                focusedPlaceholderColor = lin.textDim,
                                unfocusedPlaceholderColor = lin.textDim,
                            ),
                        )
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (newName.isNotBlank() && !creating) lin.primary else lin.primary.copy(alpha = 0.5f))
                                .clickable(enabled = newName.isNotBlank() && !creating) {
                                    val name = newName.trim()
                                    if (name.isEmpty()) return@clickable
                                    creating = true
                                    error = null
                                    scope.launch {
                                        val msg = create(path, name)
                                        creating = false
                                        if (!msg.isNullOrBlank()) {
                                            error = msg
                                        } else {
                                            newName = ""
                                            reload++
                                        }
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                state.newFolderLabel ?: "+",
                                color = lin.onPrimary,
                                fontSize = LinNasType.CAPTION.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                        }
                    }
                }
                val shownError = error
                if (!shownError.isNullOrBlank()) {
                    Text(shownError, color = lin.danger, fontSize = LinNasType.CAPTION.sp)
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(lin.primary)
                        .clickable {
                            error = null
                            val msg = state.onPrimary(path, picked.toList())
                            if (!msg.isNullOrBlank()) error = msg
                        }
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(state.primaryLabel, color = lin.onPrimary, fontSize = LinNasType.BODY.sp, fontWeight = FontWeight.SemiBold)
                }
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, lin.outline, RoundedCornerShape(12.dp))
                        .clickable { onDismiss() }
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(state.cancelLabel, color = lin.text, fontSize = LinNasType.BODY.sp)
                }
            }
        }
    }
}

/** 目录选择器的独立面板(便于预览渲染,不套 Dialog 外壳)。 */
@Composable
fun DirBrowserPanel(state: DirBrowserState, onDismiss: () -> Unit) {
    DirBrowserSheet(state, onDismiss)
}