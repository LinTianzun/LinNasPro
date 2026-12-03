package com.linnaspro.app

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.compose.ui.platform.ComposeView
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.share.ShareRowView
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
                sharesState.error = e.message ?: getString(R.string.ui_couldn_t_load_the_share)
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

    /** 行尾「更多」按钮菜单:复制链接 / 取消分享。 */
    private fun showMoreMenu(s: Share, url: String) {
        // 用底部 Sheet 替代系统弹出菜单,与其他二级页统一主题化观感
        val sheet = Sheet(this, s.name.ifBlank { s.vpath })
        sheet.row(R.drawable.ic_link, getString(R.string.ui_copy_link)) { copyUrl(url); toast(getString(R.string.ui_link_copied)) }
        sheet.row(R.drawable.ic_close, getString(R.string.ui_cancel_sharing), destructive = true) { confirmDelete(s) }
        sheet.show()
    }

    private fun shareUrl(id: String): String =
        ServerConfig.baseUrl.trimEnd('/') + "/s/" + id

    private fun showShareDialog(s: Share, url: String) {
        val sheet = Sheet(this, getString(R.string.ui_share_link))
        sheet.text(url)
        sheet.keyValue("密码", if (s.hasPassword) getString(R.string.ui_set) else "无")
        sheet.keyValue("下载", if (s.allowDownload) getString(R.string.ui_allow) else getString(R.string.ui_block))
        val bmp = QrCode.make(url, 520)
        if (bmp != null) {
            val area = sheet.customArea().apply { gravity = android.view.Gravity.CENTER_HORIZONTAL }
            area.addView(
                ImageView(this).apply {
                    setImageBitmap(bmp)
                    contentDescription = getString(R.string.ui_share_qr_code)
                },
                LinearLayout.LayoutParams(dp(200), dp(200)).apply { topMargin = dp(8) },
            )
        } else {
            sheet.text(getString(R.string.ui_couldn_t_create_qr_code))
        }
        // 「复制链接」不关闭弹层,便于同时扫码;与旧版行为一致
        sheet.primary(getString(R.string.ui_copy_link)) { copyUrl(url); toast(getString(R.string.ui_link_copied)) }
        sheet.tonal("关闭") { sheet.dismiss() }
        sheet.show()
    }

    private fun promptCreate(initialVpath: String = "") {
        val sheet = Sheet(this, getString(R.string.ui_new_share_link))
        sheet.input(getString(R.string.ui_virtual_path_e_g_movie), initialVpath)
        sheet.input(getString(R.string.ui_valid_for_hours_blank_forever), "", InputType.TYPE_CLASS_NUMBER)
        sheet.input(getString(R.string.ui_access_password_blank_none), "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        // 用分段选择器替代「允许下载」复选框,默认禁止下载
        var allowDownload = false
        sheet.segmented(listOf(getString(R.string.ui_block_downloads), getString(R.string.ui_allow_downloads)), 0) { i -> allowDownload = i == 1 }
        sheet.primary("创建") {
            val vpath = sheet.value(0)
            if (vpath.isEmpty()) {
                sheet.inputView(0)?.error = getString(R.string.ui_enter_a_path)
                toast(getString(R.string.ui_enter_a_path))
                return@primary
            }
            lifecycleScope.launch {
                try {
                    val hoursVal = sheet.value(1).toIntOrNull()?.takeIf { it > 0 } ?: 0
                    val s = withContext(Dispatchers.IO) {
                        client.createShare(vpath, hoursVal, sheet.inputView(2)?.text?.toString().orEmpty(), allowDownload)
                    }
                    sheet.dismiss()
                    toast("已创建分享:${s.name}")
                    loadList()
                } catch (e: Exception) { toast("创建失败: ${e.message}") }
            }
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    private fun confirmDelete(s: Share) {
        val sheet = Sheet(this, getString(R.string.ui_cancel_sharing), "取消「${s.name}」的分享链接?链接将立即失效。")
        sheet.danger(getString(R.string.ui_cancel_sharing)) {
            sheet.dismiss()
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) { client.deleteShare(s.id) }
                    toast(getString(R.string.ui_sharing_cancelled))
                    loadList()
                } catch (e: Exception) { toast("操作失败: ${e.message}") }
            }
        }
        sheet.tonal(getString(R.string.ui_keep)) { sheet.dismiss() }
        sheet.show()
    }

    private fun copyUrl(url: String) {
        val cm = getSystemService(android.content.ClipboardManager::class.java)
        cm.setPrimaryClip(android.content.ClipData.newPlainText(getString(R.string.ui_linnaspro_share), url))
    }

    private fun formatDate(unix: Long): String = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
        .format(java.util.Date(unix * 1000))

    private fun canWrite(): Boolean = ServerConfig.sessionRole != "viewer"

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun toast(msg: String) = android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
}
