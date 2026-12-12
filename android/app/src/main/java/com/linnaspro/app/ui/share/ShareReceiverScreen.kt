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
enum class ShareTarget {
    SPACE,
    STORAGE,
}

/** 页面阶段:待发送 / 上传中 / 失败可重试。 */
enum class SharePhase {
    READY,
    WORKING,
    ERROR,
}

/** 文件类型语义:只用来挑图标,单测不关心具体资源。 */
enum class ShareFileKind {
    IMAGE,
    VIDEO,
    AUDIO,
    OTHER,
}

/** 列表里的一份待发送文件(展示模型,无回调、可比较)。 */
data class ShareFileUi(
    val uri: String,
    val name: String,
    val mime: String,
    val size: Long,
    val kind: ShareFileKind,
    /** 大小文案;-1(未知)走资源词条。 */
    val sizeText: RowText,
)

/** 分享接收页的纯规则:映射 / 文案 / 进度计算。 */
object ShareReceiverData {

    /** 与 [ShareIntake.UNKNOWN_SIZE] 一致:ContentResolver 拿不到大小。 */
    const val UNKNOWN_SIZE = ShareIntake.UNKNOWN_SIZE

    /** 按 MIME 主类型(图片 / 视频 / 音频 / 其他)选图标语义。 */
    fun kindOf(mime: String): ShareFileKind = when {
        mime.startsWith("image/") -> ShareFileKind.IMAGE
        mime.startsWith("video/") -> ShareFileKind.VIDEO
        mime.startsWith("audio/") -> ShareFileKind.AUDIO
        else -> ShareFileKind.OTHER
    }

    /** intent 解析出的文件 → 列表展示模型(保持原顺序)。 */
    fun fileRows(files: List<ShareFile>): List<ShareFileUi> = files.map { file ->
        ShareFileUi(
            uri = file.uri,
            name = file.name,
            mime = file.mime,
            size = file.size,
            kind = kindOf(file.mime),
            sizeText = sizeText(file.size),
        )
    }

    /** 单份文件的大小文案:未知大小(<=0)走资源词条,否则复用 [ShareIntake.humanSize]。 */
    fun sizeText(size: Long): RowText =
        if (size > 0) {
            RowText.Lit(ShareIntake.humanSize(size))
        } else {
            RowText.Res(R.string.share_size_unknown)
        }

    /** 已知大小之和;全未知时是 `大小未知`,部分未知时加一句提示。 */
    fun totalText(sizes: List<Long>): RowText {
        val total = ShareIntake.totalKnownSize(sizes)
        val hasUnknown = sizes.any { it <= 0 }
        return when {
            total <= 0 -> RowText.Res(R.string.share_size_unknown)
            hasUnknown -> RowText.Join(
                listOf(
                    RowText.Lit(ShareIntake.humanSize(total)),
                    RowText.Lit(" "),
                    RowText.Res(R.string.share_size_partial),
                ),
            )
            else -> RowText.Lit(ShareIntake.humanSize(total))
        }
    }

    /**
     * 概览文案:旧弹层副标题的等价物(`N 个文件 · 12.3 MB · 文字 hello…`)。
     *
     * 原来的 `ShareIntake.summary` 直接拼中文,这里改成资源词条 + 纯拼接,
     * 便于本地化与单测。
     */
    fun overview(count: Int, sizes: List<Long>, text: String): RowText {
        val parts = ArrayList<RowText>(4)
        if (count > 0) {
            parts += RowText.Join(
                listOf(
                    RowText.Res(R.string.share_overview_files, listOf<Any>(count)),
                    RowText.Lit(" \u00b7 "),
                    totalText(sizes),
                ),
            )
        }
        if (text.isNotBlank()) {
            if (parts.isNotEmpty()) parts += RowText.Lit(" \u00b7 ")
            parts += RowText.Res(R.string.ui_text)
            // 资源值结尾的空格会被 aapt 裁掉,分隔符必须在代码里补,否则会拼成「文字hello」
            parts += RowText.Lit(" " + ShareIntake.snippet(text, 30))
        }
        return when (parts.size) {
            0 -> RowText.Res(R.string.ui_nothing_to_share)
            1 -> parts[0]
            else -> RowText.Join(parts)
        }
    }

    /** 上传中的标题:`正在上传 2/3 · name.jpg`(index 从 1 开始)。 */
    fun progressLabel(index: Int, count: Int, name: String): RowText =
        RowText.Res(R.string.share_upload_progress, listOf<Any>(index, count, name))

    /** 已传字节文案;总量未知时返回 null(不显示)。 */
    fun bytesText(base: Long, current: Long, total: Long): RowText? {
        if (total <= 0) return null
        return RowText.Res(
            R.string.share_bytes_progress,
            listOf<Any>(ShareIntake.humanSize(base + current), ShareIntake.humanSize(total)),
        )
    }

    /** 进度条占比 0f..1f;总量未知返回 null(渲染成不确定进度)。 */
    fun fraction(base: Long, current: Long, total: Long): Float? {
        if (total <= 0) return null
        val done = (base + current).coerceIn(0L, total)
        return done.toFloat() / total.toFloat()
    }

    /** 有没有可发送的内容(移除全部文件、又没有文字时为 false)。 */
    fun canStart(files: Int, text: String): Boolean = files > 0 || text.isNotBlank()

    /** 底部主按钮文案:目标不同,动作名不同。 */
    fun ctaText(target: ShareTarget): RowText = when (target) {
        ShareTarget.SPACE -> RowText.Res(R.string.ui_send_to_space)
        ShareTarget.STORAGE -> RowText.Res(R.string.ui_upload_to_library)
    }

    /** 对话空间的副标题:纯文字 / 文件合并 / 文件带文字,沿用旧弹层三句。 */
    fun spaceHint(files: Int, text: String): RowText = when {
        files <= 0 -> RowText.Res(R.string.ui_send_to_the_space_of)
        text.isBlank() -> RowText.Res(R.string.ui_upload_files_and_merge_them)
        else -> RowText.Res(R.string.ui_upload_files_with_this_text)
    }

    /** 存储库的副标题:文件会进后台上传队列,文字不随文件保存。 */
    fun storageHint(text: String): RowText =
        if (text.isBlank()) {
            RowText.Res(R.string.ui_add_to_background_upload_queue)
        } else {
            RowText.Res(R.string.ui_upload_files_only_the_text)
        }
}

/**
 * 分享接收页的可渲染状态(快照状态,交给 Activity 单向写入)。
 *
 * 状态变化只通过方法进行,便于 Activity 在 IO 回调里直接调用。
 */
@Stable
class ShareReceiverState(
    initialFiles: List<ShareFileUi> = emptyList(),
    /** 一起分享进来的文字(可空),上传文件时随消息发送。 */
    val text: String = "",
    /**
     * 评审安全 #18:文字是否由**其他 App** 的 ACTION_SEND 带进来。
     * 恶意 App 可以预填一段诱导文案拉起本页,所以有文字时必须在页面上明示来源。
     */
    val textFromOtherApp: Boolean = false,
) {

    /** 待发送文件列表;可逐个移除。 */
    var files by mutableStateOf(initialFiles)

    /** 当前选中的目标;文件为空时只有对话空间可选,与旧弹层一致。 */
    var target by mutableStateOf(ShareTarget.SPACE)

    /** 页面阶段。 */
    var phase by mutableStateOf(SharePhase.READY)

    /** 上传中的标题文案。 */
    var label by mutableStateOf<RowText>(RowText.Res(R.string.ui_preparing))

    /** 上传中的进度占比;null = 不确定进度。 */
    var fraction by mutableStateOf<Float?>(null)

    /** 上传中的已传字节文案。 */
    var bytes by mutableStateOf<RowText?>(null)

    /** 存储库目标解析出的目录(空 = 还没解析出来)。 */
    var dir by mutableStateOf("")

    /** 是否正在解析目标目录。 */
    var dirLoading by mutableStateOf(false)

    /** 当次解析出的库列表:把 `/libId/...` 翻成「库名/子路径」时要用。 */
    var libs by mutableStateOf<List<Library>>(emptyList())

    /** 目标目录解析失败原因(展示在目标卡里,不静默吞掉)。 */
    var dirError by mutableStateOf<RowText?>(null)

    /** 是否展示「选择保存位置」子页。 */
    var pickerVisible by mutableStateOf(false)

    /** 选择器里的可写库。 */
    var pickerLibs by mutableStateOf<List<Library>>(emptyList())

    /** 选择器当前路径;空串表示停在库列表层。 */
    var pickerPath by mutableStateOf("")

    /** 选择器当前目录下的文件夹(只含目录)。 */
    var pickerFolders by mutableStateOf<List<Entry>>(emptyList())

    /** 选择器是否正在加载(库列表 / 目录)。 */
    var pickerLoading by mutableStateOf(false)

    /** 选择器失败原因;null = 没有错误。 */
    var pickerError by mutableStateOf<RowText?>(null)

    /** 失败原因(直接展示给用户)。 */
    var error by mutableStateOf("")

    /** 是否先要提示登录(与旧 `promptLogin` 一致:未连接时不进目标选择)。 */
    var loginRequired by mutableStateOf(false)

    /** 上传中按返回时先确认(避免误触把整次分享丢掉)。 */
    var confirmCancel by mutableStateOf(false)

    /** 概览:数量 + 总大小 + 文字摘要。 */
    val overview: RowText
        get() = ShareReceiverData.overview(files.size, files.map { it.size }, text)

    /** 是否还有可发送内容。 */
    val canStart: Boolean
        get() = ShareReceiverData.canStart(files.size, text)

    /** 选择器是否停在库列表层。 */
    val pickerAtLibs: Boolean
        get() = pickerPath.isBlank()

    /** 目标卡展示文案:空串表示还没解析出目录(此时显示「自动选择」)。 */
    fun dirLabel(): String = ShareTargetLogic.dirDisplay(dir, libs)

    /** 选中目标(上传中不受理)。 */
    fun selectTarget(value: ShareTarget) {
        if (phase == SharePhase.READY) target = value
    }

    /** 移除一份文件(按 uri,分享进来的 uri 唯一)。 */
    fun removeFile(uri: String) {
        if (phase != SharePhase.READY) return
        files = files.filterNot { it.uri == uri }
    }

    /** 进入「待登录」态。 */
    fun requireLogin() {
        loginRequired = true
    }

    /** 上传中请求退出:先弹确认,不直接丢掉进度。 */
    fun askCancel() {
        if (phase == SharePhase.WORKING) confirmCancel = true
    }

    /** 关掉取消确认(继续上传 / 点外部)。 */
    fun dismissCancel() {
        confirmCancel = false
    }

    /** 目录解析开始。 */
    fun markDirLoading() {
        dirLoading = true
    }

    /** 目录解析完成(失败时写空串,UI 显示「自动选择」)。 */
    fun applyDir(value: String) {
        dir = value
        dirLoading = false
    }

    /** 本次解析出的库列表(展示「库名/子路径」用)。 */
    fun applyLibs(value: List<Library>) {
        libs = value
    }

    /** 记录目标目录解析失败原因;成功时传 null 清掉。 */
    fun applyDirError(value: RowText?) {
        dirError = value
    }

    /** 打开「选择保存位置」子页。 */
    fun openPicker() {
        pickerVisible = true
    }

    /** 关闭选择器,丢弃这一轮的加载 / 失败态。 */
    fun closePicker() {
        pickerVisible = false
        pickerLoading = false
        pickerError = null
    }

    /** 选择器开始加载:path 为空表示拉「可写库列表」。 */
    fun beginPickerLoad(path: String) {
        pickerPath = ShareTargetLogic.normalizeVpath(path)
        pickerFolders = emptyList()
        pickerError = null
        pickerLoading = true
    }

    /** 库列表加载成功:停在库列表层。 */
    fun applyPickerLibs(value: List<Library>) {
        pickerLibs = value
        pickerPath = ""
        pickerFolders = emptyList()
        pickerError = null
        pickerLoading = false
    }

    /** 目录加载成功:只保留文件夹并按名称排序(数据源再脏也不会漏出文件行)。 */
    fun applyPickerFolders(value: List<Entry>) {
        pickerFolders = ShareTargetLogic.sortedFolders(value)
        pickerError = null
        pickerLoading = false
    }

    /** 加载失败:保留当前层级,展示原因并可重试。 */
    fun pickerFailed(message: RowText) {
        pickerError = message
        pickerLoading = false
    }

    /** 开始一次上传 / 发送。 */
    fun beginWorking(text: RowText = RowText.Res(R.string.ui_preparing)) {
        phase = SharePhase.WORKING
        label = text
        fraction = null
        bytes = null
        error = ""
    }

    /** 上传进度(可从任意线程调用,状态由 Activity 负责切主线程)。 */
    fun progress(text: RowText, fraction: Float?, bytes: RowText?) {
        if (phase != SharePhase.WORKING) return
        label = text
        this.fraction = fraction
        this.bytes = bytes
    }

    /** 失败:停在结果页,允许重试。 */
    fun fail(message: String) {
        phase = SharePhase.ERROR
        error = message
        fraction = null
        bytes = null
    }

    /** 取消 / 重试前回到待发送态。 */
    fun backToReady() {
        phase = SharePhase.READY
        label = RowText.Res(R.string.ui_preparing)
        fraction = null
        bytes = null
        error = ""
        confirmCancel = false
    }

    /** 仅保留还存在的文件所对应的原始数据(Activity 发请求时用)。 */
    fun shareFiles(): List<ShareFile> = files.map { ShareFile(it.uri, it.name, it.size, it.mime) }
}

/** 页面动作:Activity 注入真实实现,快照 / 预览用默认可渲染的空实现。 */
class ShareReceiverActions(
    /** 顶栏返回 / 关闭(未发送任何内容时直接结束页面)。 */
    val close: () -> Unit = {},
    /** 去登录(旧流程:打开登录页并结束分享页)。 */
    val openLogin: () -> Unit = {},
    /** 选择目标。 */
    val selectTarget: (ShareTarget) -> Unit = {},
    /** 打开「选择保存位置」子页。 */
    val openTargetPicker: () -> Unit = {},
    /** 关闭选择器回到接收页(不改变当前目录)。 */
    val closeTargetPicker: () -> Unit = {},
    /** 选择器:进入某个库 / 文件夹(完整虚拟路径)。 */
    val pickerEnter: (String) -> Unit = {},
    /** 选择器:回上一级;库根再上一级回到库列表。 */
    val pickerUp: () -> Unit = {},
    /** 选择器:当前层加载失败后重试。 */
    val pickerRetry: () -> Unit = {},
    /** 选择器:使用当前目录并返回接收页。 */
    val pickerConfirm: () -> Unit = {},
    /** 移除一份文件。 */
    val removeFile: (String) -> Unit = {},
    /** 底部主按钮:开始发送 / 加入上传队列。 */
    val start: () -> Unit = {},
    /** 上传中取消。 */
    val cancelWork: () -> Unit = {},
    /** 失败后重试。 */
    val retry: () -> Unit = {},
)

/** 整页渲染入口。 */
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