// media3 的 @UnstableApi 是 Java 的 @RequiresOptIn:编译期由下面的 @file:OptIn 约束,
// 而 lint 的 UnsafeOptInUsageError 只认 Java 注解,故在同一文件显式抑制,避免假错误。
@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")

package com.linnaspro.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.share.ShareIntake
import com.linnaspro.app.ui.detail.DetailAction
import com.linnaspro.app.ui.detail.FileDetailScreen
import com.linnaspro.app.ui.detail.FileDetailState
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.InputSheet
import com.linnaspro.app.ui.sheet.InputSheetState
import com.linnaspro.app.ui.sheet.ListSheet
import com.linnaspro.app.ui.sheet.ListSheetRow
import com.linnaspro.app.ui.sheet.ListSheetState
import com.linnaspro.app.ui.sheet.SheetHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * V6 文件详情页(设计稿第 9 屏):大图标 + 名称 + 元信息 + 8 操作宫格 + 信息卡。
 *
 * 入口:文件页行内「⋯ → 详情」。数据来自 GET /api/info(媒体含 ffprobe 尺寸/时长/编码),
 * 破坏性操作(删除)走回收站并要求二次确认;只读库隐藏可写操作。
 */
class FileDetailActivity : ComponentActivity() {

    private val client = LinNasProClient()
    private val state = FileDetailState()
    private var libs: List<Library> = emptyList()
    private val sheets = SheetHost(this)

    private val vpath: String get() = intent.getStringExtra(EXTRA_VPATH).orEmpty()
    private var fileSize: Long = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        Prefs.init(applicationContext)
        state.vpath = vpath
        state.name = intent.getStringExtra(EXTRA_NAME).orEmpty().ifEmpty { vpath.substringAfterLast('/') }
        fileSize = intent.getLongExtra(EXTRA_SIZE, 0L)
        setContent {
            LinNasTheme {
                FileDetailScreen(state = state, onBack = { finish() }, onAction = ::perform)
            }
        }
        load()
    }

    private fun load() {
        lifecycleScope.launch {
            if (libs.isEmpty()) {
                libs = runCatching { withContext(Dispatchers.IO) { client.libs() } }.getOrDefault(emptyList())
            }
            state.libName = libDisplayName()
            state.readOnly = libs.firstOrNull { it.id == libIdOf(vpath) }?.readOnly == true
            state.favorite = runCatching { ServerFavorites.isFavorite(this@FileDetailActivity, client, vpath) }
                .getOrDefault(FavoritesStore.isFavorite(this@FileDetailActivity, vpath))
            val info = runCatching { withContext(Dispatchers.IO) { client.info(vpath) } }.getOrNull()
            if (info != null) {
                state.name = info.name.ifEmpty { state.name }
                fileSize = info.size.takeIf { it > 0 } ?: fileSize
                val ext = info.ext.ifEmpty { info.name.substringAfterLast('.', "") }.lowercase()
                state.playable = !info.isDir && (ext in FileKinds.VIDEO || ext in FileKinds.AUDIO)
                state.image = !info.isDir && ext in FileKinds.IMAGE
                state.kindLine = kindLine(ext, info)
                val lines = mutableListOf<String>()
                if (state.kindLine.isNotEmpty()) lines += state.kindLine
                if (info.width > 0 && info.height > 0) {
                    val dur = if (info.duration > 0) " · " + getString(com.linnaspro.app.R.string.detail_minutes, (info.duration / 60).toInt()) else ""
                    lines += "${info.width}×${info.height}$dur"
                }
                info.modTime.takeIf { it > 0 }?.let { ms ->
                    lines += "${stamp(ms)} ${getString(com.linnaspro.app.R.string.detail_modified)}"
                }
                // 图片 EXIF(服务端仅在图片上填充,缺失则整行跳过)
                if (info.shotTime > 0) lines += getString(com.linnaspro.app.R.string.exif_shot) + " · " + stamp(info.shotTime * 1000L)
                val exifBits = buildList {
                    if (info.camera.isNotEmpty()) add(getString(com.linnaspro.app.R.string.exif_camera) + " " + info.camera)
                    if (info.lens.isNotEmpty()) add(getString(com.linnaspro.app.R.string.exif_lens) + " " + info.lens)
                    if (info.focalLength.isNotEmpty()) add(getString(com.linnaspro.app.R.string.exif_focal) + " " + info.focalLength)
                    if (info.fNumber.isNotEmpty()) add(getString(com.linnaspro.app.R.string.exif_aperture) + " " + info.fNumber)
                    if (info.exposure.isNotEmpty()) add(getString(com.linnaspro.app.R.string.exif_shutter) + " " + info.exposure)
                    if (info.iso > 0) add("ISO " + info.iso)
                }
                if (exifBits.isNotEmpty()) lines += exifBits.joinToString(" · ")
                state.metaLines = lines
            } else {
                state.kindLine = getString(com.linnaspro.app.R.string.detail_unknown_kind)
                state.metaLines = listOf(state.kindLine)
            }
            state.loading = false
        }
    }

    private fun kindLine(ext: String, info: FileInfo): String {
        if (info.isDir) return getString(com.linnaspro.app.R.string.detail_folder)
        val human = ShareIntake.humanSize(if (info.size > 0) info.size else fileSize)
        val label = if (ext.isBlank()) getString(com.linnaspro.app.R.string.detail_file)
        else ext.uppercase(Locale.US) + " " + getString(com.linnaspro.app.R.string.detail_file)
        return "$label · $human"
    }

    private fun libDisplayName(): String {
        val id = libIdOf(vpath)
        return libs.firstOrNull { it.id == id }?.name ?: id.ifEmpty { "—" }
    }

    /** 虚拟路径形如 /libH/视频/x.mp4 → 取 libH 匹配 Library.id;无匹配时原样返回首段。 */
    private fun libIdOf(vp: String): String = vp.trimStart('/').substringBefore('/')

    private fun stamp(ms: Long): String = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(ms))

    private fun perform(action: DetailAction) {
        when (action) {
            DetailAction.Open -> openFile()
            DetailAction.Download -> download()
            DetailAction.Share -> shareSheet()
            DetailAction.Favorite -> toggleFavorite()
            DetailAction.Rename -> renameSheet()
            DetailAction.Move -> moveSheet()
            DetailAction.CopyPath -> copyPath()
            DetailAction.Delete -> deleteSheet()
        }
    }

    private fun openFile() {
        if (state.playable) {
            startActivity(Intent(this, PlayerActivity::class.java).apply {
                putExtra(PlayerActivity.EXTRA_URL, client.streamUrl(vpath))
                putExtra(PlayerActivity.EXTRA_TITLE, state.name)
                putExtra(PlayerActivity.EXTRA_VPATH, vpath)
            })
        } else if (state.image) {
            ImageActivity.start(this, arrayListOf(vpath), arrayListOf(state.name), arrayListOf(client.rawUrl(vpath)), 0)
        } else {
            toast(getString(com.linnaspro.app.R.string.detail_no_preview))
        }
    }

    private fun download() {
        lifecycleScope.launch {
            val ok = OfflineDownloader.start(this@FileDetailActivity, vpath, state.name, fileSize)
            toast(if (ok) getString(com.linnaspro.app.R.string.detail_download_queued) else getString(com.linnaspro.app.R.string.detail_failed))
        }
    }

    private fun shareSheet() {
        sheets.show {
            ActionSheet(
                state = ActionSheetState(
                    title = getString(com.linnaspro.app.R.string.detail_share),
                    subtitle = state.name,
                    items = listOf(
                        ActionItem(
                            getString(com.linnaspro.app.R.string.detail_share_link),
                            iconRes = R.drawable.ic_iv_share,
                        ) {
                            startActivity(Intent(this@FileDetailActivity, SharesActivity::class.java).apply {
                                putExtra(SharesActivity.EXTRA_INITIAL_VPATH, vpath)
                            })
                        },
                        ActionItem(
                            getString(com.linnaspro.app.R.string.detail_copy_link),
                            iconRes = R.drawable.ic_link,
                        ) { copyDownloadLink() },
                        ActionItem(getString(com.linnaspro.app.R.string.action_cancel)) { sheets.dismiss() },
                    ),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun toggleFavorite() {
        lifecycleScope.launch {
            val added = ServerFavorites.toggle(this@FileDetailActivity, client, FavoritesStore.Ref(vpath, state.name))
            if (added == null) {
                toast(getString(com.linnaspro.app.R.string.detail_failed))
                return@launch
            }
            state.favorite = added
            toast(
                getString(
                    if (added) com.linnaspro.app.R.string.detail_favorited
                    else com.linnaspro.app.R.string.detail_unfavorited
                )
            )
        }
    }

    private fun renameSheet() {
        sheets.show {
            InputSheet(
                state = InputSheetState(
                    title = getString(com.linnaspro.app.R.string.detail_rename),
                    subtitle = state.name,
                    hint = getString(com.linnaspro.app.R.string.detail_new_name),
                    initial = state.name,
                    emptyError = getString(com.linnaspro.app.R.string.detail_name_empty),
                    confirmLabel = getString(com.linnaspro.app.R.string.action_ok),
                    cancelLabel = getString(com.linnaspro.app.R.string.action_cancel),
                    onConfirm = { next ->
                        lifecycleScope.launch {
                            val ok = runCatching { withContext(Dispatchers.IO) { client.rename(vpath, next) } }.isSuccess
                            if (ok) {
                                state.name = next
                                sheets.dismiss()
                                toast(getString(com.linnaspro.app.R.string.detail_renamed))
                            } else {
                                toast(getString(com.linnaspro.app.R.string.detail_failed))
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun moveSheet() {
        if (libs.isEmpty()) {
            toast(getString(com.linnaspro.app.R.string.detail_failed))
            return
        }
        val items = libs.filter { "/${it.id}" != "/${libIdOf(vpath)}" }.map { lib ->
            ActionItem(lib.name, subtitle = "/${lib.id}", iconRes = R.drawable.ic_folder) {
                val dest = "/${lib.id}"
                lifecycleScope.launch {
                    val ok = runCatching { withContext(Dispatchers.IO) { client.move(listOf(vpath), dest) } }.isSuccess
                    if (ok) {
                        sheets.dismiss()
                        toast(getString(com.linnaspro.app.R.string.detail_moved))
                        finish()
                    } else {
                        toast(getString(com.linnaspro.app.R.string.detail_failed))
                    }
                }
            }
        }
        sheets.show {
            ActionSheet(
                state = ActionSheetState(
                    title = getString(com.linnaspro.app.R.string.detail_move),
                    subtitle = state.name,
                    items = items + ActionItem(getString(com.linnaspro.app.R.string.action_cancel)) { sheets.dismiss() },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun copyPath() {
        copyText(vpath)
    }

    private fun copyText(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(state.name, text))
        toast(getString(com.linnaspro.app.R.string.detail_copied))
    }

    /** 复制直链:优先签发一次性票据(免 token / 60 秒 / 用后即焚),失败退回带 token 的 rawUrl。 */
    private fun copyDownloadLink() {
        lifecycleScope.launch {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val ticket = withContext(Dispatchers.IO) { runCatching { client.downloadTicketUrl(vpath) }.getOrNull() }
            cm.setPrimaryClip(ClipData.newPlainText(state.name, ticket ?: client.rawUrl(vpath)))
            toast(
                getString(
                    if (ticket != null) com.linnaspro.app.R.string.detail_copy_link_ticket
                    else com.linnaspro.app.R.string.detail_copied
                )
            )
        }
    }

    private fun deleteSheet() {
        sheets.show {
            ConfirmSheet(
                state = ConfirmSheetState(
                    title = getString(com.linnaspro.app.R.string.detail_delete),
                    subtitle = getString(com.linnaspro.app.R.string.detail_delete_sub),
                    confirmLabel = getString(com.linnaspro.app.R.string.action_delete),
                    cancelLabel = getString(com.linnaspro.app.R.string.action_cancel),
                    destructive = true,
                    onConfirm = {
                        lifecycleScope.launch {
                            val ok = runCatching { withContext(Dispatchers.IO) { client.delete(vpath) } }.isSuccess
                            sheets.dismiss()
                            if (ok) {
                                toast(getString(com.linnaspro.app.R.string.state_deleted))
                                finish()
                            } else {
                                toast(getString(com.linnaspro.app.R.string.detail_failed))
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun toast(text: String) = Snack.show(text)

    companion object {
        private const val EXTRA_VPATH = "vpath"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_SIZE = "size"

        fun start(ctx: Context, vpath: String, name: String = "", size: Long = 0L) {
            ctx.startActivity(Intent(ctx, FileDetailActivity::class.java).apply {
                putExtra(EXTRA_VPATH, vpath)
                putExtra(EXTRA_NAME, name)
                putExtra(EXTRA_SIZE, size)
            })
        }
    }
}
