package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.compose.ui.platform.ComposeView
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.share.ShareRowView
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.FormAction
import com.linnaspro.app.ui.sheet.FormActionStyle
import com.linnaspro.app.ui.sheet.FormField
import com.linnaspro.app.ui.sheet.FormSheet
import com.linnaspro.app.ui.sheet.FormSheetState
import com.linnaspro.app.ui.sheet.InfoRow
import com.linnaspro.app.ui.sheet.SheetHost
import com.linnaspro.app.ui.share.SharesScreen
import com.linnaspro.app.ui.share.SharesScreenState
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * M7 分享管理:列出 /api/shares 的分享链接,可新建(填写路径/有效期/密码/下载权限)、
 * 复制链接、看二维码、取消。
 *
 * v1.8:列表行改用统一的圆角卡片行(ScreenUi.row),空态用 bg_empty 插图。
 */
class SharesActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_INITIAL_VPATH = "initial_vpath"
    }

    private val client = LinNasProClient()
    private lateinit var hint: TextView
    private val sharesState = SharesScreenState()
    private var loaded: List<Share> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        // 评审 P1/P2:分享链接列表含可访问凭据,禁止截屏 / 录屏。
        window.setFlags(
            android.view.WindowManager.LayoutParams.FLAG_SECURE,
            android.view.WindowManager.LayoutParams.FLAG_SECURE,
        )
        Prefs.init(applicationContext)
        setContentView(R.layout.activity_shares)
        hint = findViewById(R.id.sharesHint)

        findViewById<View>(R.id.btnSharesBack).setOnClickListener { finish() }
        findViewById<ComposeView>(R.id.sharesCompose).setContent {
            LinNasTheme {
                SharesScreen(
                    state = sharesState,
                    onOpen = { id -> loaded.firstOrNull { it.id == id }?.let { showShareDialog(it, shareUrl(it.id)) } },
                    onMore = { id -> loaded.firstOrNull { it.id == id }?.let { showMoreMenu(it, shareUrl(it.id)) } },
                )
            }
        }
        findViewById<View>(R.id.btnSharesNew).setOnClickListener {
            if (!canWrite()) { toast(getString(R.string.ui_read_only_users_can_t)); return@setOnClickListener }
            promptCreate(initialVpath())
        }
        val initial = initialVpath()
        if (!initial.isBlank() && canWrite()) {
            promptCreate(initial)
        }
        loadList()
    }

    private fun initialVpath(): String =
        intent.getStringExtra(EXTRA_INITIAL_VPATH)?.trim().orEmpty()

    private fun loadList() {
        lifecycleScope.launch {
            val items = try {
                withContext(Dispatchers.IO) { client.shares() }
            } catch (e: Exception) {
                toast(getString(R.string.ui_couldn_t_load_the_share))
                loaded = emptyList()
                sharesState.loading = false
                sharesState.error = ErrorText.friendlyText(applicationContext, e, R.string.ui_couldn_t_load_the_share)
                return@launch
            }
            loaded = items
            sharesState.rows = items.map { s ->
                val expired = s.expiresAt > 0 && s.expiresAt * 1000L < System.currentTimeMillis()
                val meta = buildString {
                    append(s.vpath)
                    append("  ·  ")
                    append(if (s.expiresAt > 0) "${formatDate(s.expiresAt)} 过期" else getString(R.string.ui_forever))
                    if (s.hasPassword) append(getString(R.string.ui_password_protected))
                    if (s.allowDownload) append(getString(R.string.ui_downloadable))
                }
                ShareRowView(
                    id = s.id,
                    title = s.name.ifBlank { s.vpath.substringAfterLast('/') },
                    subtitle = meta,
                    trailing = if (expired) "已过期" else if (s.expiresAt > 0) formatDate(s.expiresAt) else getString(R.string.ui_forever),
                    expired = expired,
                )
            }
            sharesState.loading = false
            sharesState.error = null
            hint.text = "共 ${items.size} 个分享链接"
        }
    }

    private val sheets = SheetHost(this)

    /** 行尾「更多」按钮菜单:复制链接 / 取消分享。 */
    private fun showMoreMenu(s: Share, url: String) {
        // 弹层改为 Compose 动作单(A-18 收尾),不再 new View 版 Sheet
        sheets.show {
            ActionSheet(
                state = ActionSheetState(
                    title = s.name.ifBlank { s.vpath },
                    items = listOf(
                        ActionItem(getString(R.string.ui_copy_link), iconRes = R.drawable.ic_link) {
                            sheets.dismiss()
                            copyUrl(url)
                            toast(getString(R.string.ui_link_copied))
                        },
                        ActionItem(
                            getString(R.string.ui_cancel_sharing),
                            destructive = true,
                            iconRes = R.drawable.ic_close,
                        ) {
                            sheets.dismiss()
                            confirmDelete(s)
                        },
                    ),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun shareUrl(id: String): String =
        ServerConfig.baseUrl.trimEnd('/') + "/s/" + id

    private fun showShareDialog(s: Share, url: String) {
        val bmp = QrCode.make(url, 520)
        val qr: (@Composable () -> Unit)? = if (bmp != null) {
            {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = getString(R.string.ui_share_qr_code),
                        modifier = Modifier.size(200.dp),
                    )
                }
            }
        } else {
            null
        }
        sheets.show {
            FormSheet(
                state = FormSheetState(
                    title = getString(R.string.ui_share_link),
                    texts = listOf(url) + if (bmp == null) listOf(getString(R.string.ui_couldn_t_create_qr_code)) else emptyList(),
                    info = listOf(
                        InfoRow("密码", if (s.hasPassword) getString(R.string.ui_set) else "无"),
                        InfoRow("下载", if (s.allowDownload) getString(R.string.ui_allow) else getString(R.string.ui_block)),
                    ),
                    // 「复制链接」不关闭弹层,便于同时扫码;与旧版行为一致
                    actions = listOf(
                        FormAction(getString(R.string.ui_copy_link), FormActionStyle.Primary, autoDismiss = false) { _, _ ->
                            copyUrl(url)
                            toast(getString(R.string.ui_link_copied))
                        },
                        FormAction("关闭") { _, _ -> sheets.dismiss() },
                    ),
                    extra = qr,
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun promptCreate(initialVpath: String = "") {
        sheets.show {
            FormSheet(
                state = FormSheetState(
                    title = getString(R.string.ui_new_share_link),
                    fields = listOf(
                        FormField(
                            getString(R.string.ui_virtual_path_e_g_movie),
                            initialVpath,
                            required = true,
                            requiredError = getString(R.string.ui_enter_a_path),
                        ),
                        FormField(getString(R.string.ui_valid_for_hours_blank_forever), numeric = true),
                        FormField(getString(R.string.ui_access_password_blank_none), password = true),
                    ),
                    // 用分段选择器替代「允许下载」复选框,默认禁止下载
                    segments = listOf(getString(R.string.ui_block_downloads), getString(R.string.ui_allow_downloads)),
                    selectedSegment = 0,
                    actions = listOf(
                        FormAction("创建", FormActionStyle.Primary) { values, segment ->
                            val vpath = values[0].trim()
                            val hoursVal = values[1].trim().toIntOrNull()?.takeIf { it > 0 } ?: 0
                            lifecycleScope.launch {
                                try {
                                    val s = withContext(Dispatchers.IO) {
                                        client.createShare(vpath, hoursVal, values[2], segment == 1)
                                    }
                                    toast("已创建分享:${s.name}")
                                    loadList()
                                } catch (e: Exception) {
                                    toast(ErrorText.reason(applicationContext, e))
                                }
                            }
                        },
                        FormAction("取消") { _, _ -> sheets.dismiss() },
                    ),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun confirmDelete(s: Share) {
        sheets.show {
            ConfirmSheet(
                state = ConfirmSheetState(
                    title = getString(R.string.ui_cancel_sharing),
                    subtitle = "取消「${s.name}」的分享链接?链接将立即失效。",
                    confirmLabel = getString(R.string.ui_cancel_sharing),
                    cancelLabel = getString(R.string.ui_keep),
                    destructive = true,
                    onConfirm = {
                        lifecycleScope.launch {
                            try {
                                withContext(Dispatchers.IO) { client.deleteShare(s.id) }
                                toast(getString(R.string.ui_sharing_cancelled))
                                loadList()
                            } catch (e: Exception) {
                                toast(ErrorText.reason(applicationContext, e))
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun copyUrl(url: String) {
        val cm = getSystemService(android.content.ClipboardManager::class.java)
        cm.setPrimaryClip(android.content.ClipData.newPlainText(getString(R.string.ui_linnaspro_share), url))
    }

    private fun formatDate(unix: Long): String = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
        .format(java.util.Date(unix * 1000))

    private fun canWrite(): Boolean = ServerConfig.sessionRole != "viewer"


    private fun toast(msg: String) = Snack.show(msg)
}
