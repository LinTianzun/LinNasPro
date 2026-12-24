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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import com.linnaspro.app.ui.share.ShareDailyChart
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
                    onOpen = { id -> loaded.firstOrNull { it.id == id }?.let { showShareDialog(it, shareUrl(it)) } },
                    onMore = { id -> loaded.firstOrNull { it.id == id }?.let { showMoreMenu(it, shareUrl(it)) } },
                    onFilter = { f ->
                        sharesState.filter = f
                        val visibleIds = com.linnaspro.app.ui.share.visibleShares(sharesState.rows, f).map { it.id }.toSet()
                        sharesState.selected = sharesState.selected.intersect(visibleIds)
                    },
                    onToggleSelecting = {
                        sharesState.selecting = !sharesState.selecting
                        if (!sharesState.selecting) sharesState.selected = emptySet()
                    },
                    onToggleSelect = { id ->
                        sharesState.selected = if (id in sharesState.selected) sharesState.selected - id else sharesState.selected + id
                    },
                    onBatchCopy = { batchCopySelected() },
                    onBatchRevoke = { batchRevokeSelected() },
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
                val expired = s.expired || (s.expiresAt > 0 && s.expiresAt * 1000L < System.currentTimeMillis())
                val meta = buildString {
                    append(s.vpath)
                    append("  ·  ")
                    append(if (s.expiresAt > 0) getString(R.string.share_act_expired_suffix_fmt, formatDate(s.expiresAt)) else getString(R.string.ui_forever))
                    if (s.hasPassword) append(getString(R.string.share_meta_pwd))
                    if (s.oneTime) append(getString(R.string.share_meta_onetime))
                    else if (s.maxDownloads > 0) append(getString(R.string.share_meta_max_fmt, s.maxDownloads))
                    if (!s.allowDownload) append(getString(R.string.share_meta_nodl))
                    if (s.disabled) append(getString(R.string.share_meta_disabled))
                    append(getString(R.string.share_meta_counts_fmt, s.visits, s.downloads))
                    if (s.hasBrand) append(getString(R.string.share_meta_brand))
                }
                ShareRowView(
                    id = s.id,
                    title = s.name.ifBlank { s.vpath.substringAfterLast('/') },
                    subtitle = meta,
                    trailing = when {
                        s.disabled -> getString(R.string.share_state_disabled)
                        expired -> getString(R.string.share_state_expired)
                        s.expiresAt > 0 -> formatDate(s.expiresAt)
                        else -> getString(R.string.ui_forever)
                    },
                    expired = expired,
                    disabled = s.disabled,
                    hasPassword = s.hasPassword,
                    oneTime = s.oneTime,
                    allowDownload = s.allowDownload,
                    hasBrand = s.hasBrand,
                    visits = s.visits,
                    downloads = s.downloads,
                )
            }
            val ids = items.map { it.id }.toSet()
            sharesState.selected = sharesState.selected.intersect(ids)
            sharesState.loading = false
            sharesState.error = null
            hint.text = getString(R.string.share_act_count_fmt, items.size)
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
                        ActionItem(getString(R.string.share_act_edit), iconRes = R.drawable.ic_edit) {
                            sheets.dismiss()
                            promptEditPolicy(s)
                        },
                        ActionItem(getString(R.string.ui_copy_link), iconRes = R.drawable.ic_link) {
                            sheets.dismiss()
                            copyUrl(url)
                            toast(getString(R.string.ui_link_copied))
                        },
                        ActionItem(getString(R.string.share_act_brand_cover), iconRes = R.drawable.ic_image) {
                            sheets.dismiss()
                            promptBrand(s)
                        },
                        ActionItem(getString(R.string.share_act_stats), iconRes = R.drawable.ic_list) {
                            sheets.dismiss()
                            showStatsSheet(s)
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

    /** 链接优先用服务端下发的 url(可能自定义过分享码),兼容旧服务端退回 /s/<id>。 */
    private fun shareUrl(s: Share): String =
        ServerConfig.baseUrl.trimEnd('/') + s.link
    private fun shareUrl(id: String): String = shareUrl(loaded.firstOrNull { it.id == id } ?: Share(
        id = id, vpath = "", name = "", isDir = false, createdBy = "", createdAt = 0, expiresAt = 0,
    ))

    /** 加载某个分享的每日统计(近 14 天),供详情弹层里的趋势图使用。 */
    private fun loadStats(s: Share) {
        sharesState.statsId = s.id
        sharesState.statsDaily = emptyList()
        sharesState.statsLoading = true
        lifecycleScope.launch {
            try {
                val acc = withContext(Dispatchers.IO) { client.shareAccess(s.id, 14) }
                if (sharesState.statsId == s.id) {
                    sharesState.statsDaily = acc.daily
                }
            } catch (_: Exception) {
                if (sharesState.statsId == s.id) sharesState.statsDaily = emptyList()
            } finally {
                if (sharesState.statsId == s.id) sharesState.statsLoading = false
            }
        }
    }

    private fun showStatsSheet(s: Share) {
        sharesState.statsId = s.id
        sharesState.statsDaily = emptyList()
        sharesState.statsLoading = true
        lifecycleScope.launch {
            try {
                val acc = withContext(Dispatchers.IO) { client.shareAccess(s.id, 14) }
                if (sharesState.statsId == s.id) sharesState.statsDaily = acc.daily
            } catch (_: Exception) {
                if (sharesState.statsId == s.id) sharesState.statsDaily = emptyList()
            } finally {
                if (sharesState.statsId == s.id) sharesState.statsLoading = false
            }
        }
        sheets.show {
            FormSheet(
                state = FormSheetState(
                    title = getString(R.string.share_act_stats_title_fmt, s.name.ifBlank { s.vpath }),
                    info = listOf(
                        InfoRow(getString(R.string.share_act_visits_label), getString(R.string.share_act_times_fmt, s.visits)),
                        InfoRow(getString(R.string.share_act_downloads_label), getString(R.string.share_act_times_fmt, s.downloads)),
                    ),
                    actions = listOf(FormAction(getString(R.string.share_act_close)) { _, _ -> sheets.dismiss() }),
                    extra = {
                        Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                            ShareDailyChart(daily = sharesState.statsDaily, loading = sharesState.statsLoading)
                            Spacer(Modifier.height(8.dp))
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    /** 编辑分享策略:有效期 / 访问密码 / 是否允许下载 / 下载次数上限与单次链接。 */
    private fun promptEditPolicy(s: Share) {
        val initialHours = sharePolicyInitialHours(s.expiresAt, System.currentTimeMillis() / 1000)
        val initialMax = sharePolicyInitialMax(s)
        val initialAllow = if (s.allowDownload) 1 else 0
        sheets.show {
            FormSheet(
                state = FormSheetState(
                    title = getString(R.string.share_policy_title),
                    fields = listOf(
                        FormField(getString(R.string.share_policy_hours_hint), initialHours.toString(), numeric = true),
                        FormField(getString(R.string.share_policy_password_hint), password = true),
                        FormField(getString(R.string.share_policy_max_hint), initialMax, numeric = true),
                    ),
                    segments = listOf(getString(R.string.ui_block_downloads), getString(R.string.ui_allow_downloads)),
                    selectedSegment = initialAllow,
                    actions = listOf(
                        FormAction(getString(R.string.share_act_save), FormActionStyle.Primary) { values, segment ->
                            submitPolicy(s, values[0], values[1], values[2], segment == 1, clear = false)
                        },
                        if (s.hasPassword) {
                            FormAction(getString(R.string.share_policy_clear_pwd), FormActionStyle.Tonal) { values, segment ->
                                submitPolicy(s, values[0], "", values[2], segment == 1, clear = true)
                            }
                        } else {
                            null
                        },
                        FormAction(getString(R.string.share_act_cancel)) { _, _ -> sheets.dismiss() },
                    ).filterNotNull(),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun submitPolicy(
        s: Share,
        hoursText: String,
        password: String,
        maxText: String,
        allowDownload: Boolean,
        clear: Boolean,
    ) {
        val draft = when (val r = parseSharePolicy(hoursText, password, maxText, allowDownload, clear)) {
            is SharePolicyResult.Err -> {
                toast(
                    getString(
                        when (r.error) {
                            SharePolicyError.ExpiresRange -> R.string.share_policy_hours_invalid
                            SharePolicyError.MaxRange -> R.string.share_policy_max_invalid
                            SharePolicyError.PasswordTooLong -> R.string.share_policy_password_long
                        }
                    )
                )
                return
            }
            is SharePolicyResult.Ok -> r.draft
        }
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { client.updateSharePolicy(s.id, draft) }
                toast(getString(if (clear) R.string.share_policy_pwd_cleared else R.string.share_policy_saved))
                sheets.dismiss()
                loadList()
            } catch (e: Exception) {
                toast(ErrorText.reason(applicationContext, e))
            }
        }
    }

    /** 编辑分享页品牌与封面(品牌标题 / 副标题 / 封面图路径)。 */
    private fun promptBrand(s: Share) {
        sheets.show {
            FormSheet(
                state = FormSheetState(
                    title = getString(R.string.share_act_brand_cover),
                    info = listOf(InfoRow(getString(R.string.share_act_brand_guide_label), getString(R.string.share_act_brand_guide_text))),
                    fields = listOf(
                        FormField(getString(R.string.share_act_brand_title_edit), s.brandTitle),
                        FormField(getString(R.string.share_act_brand_tagline_edit), s.brandTagline),
                        FormField(getString(R.string.share_act_brand_cover_edit), s.coverVPath),
                    ),
                    actions = listOf(
                        FormAction(getString(R.string.share_act_save), FormActionStyle.Primary) { values, _ ->
                            val cover = values[2].trim()
                            if (cover.isNotEmpty() && !Regex("^/[^\\s]+\\.(jpe?g|png|gif|webp|bmp|avif)$", RegexOption.IGNORE_CASE).matches(cover)) {
                                toast(getString(R.string.share_act_brand_cover_invalid))
                                return@FormAction
                            }
                            lifecycleScope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        client.updateShareBrand(s.id, values[0], values[1], cover)
                                    }
                                    toast(getString(if (values[0].isNotBlank()) R.string.share_act_brand_saved else R.string.share_act_brand_reset))
                                    sheets.dismiss()
                                    loadList()
                                } catch (e: Exception) {
                                    toast(ErrorText.reason(applicationContext, e))
                                }
                            }
                        },
                        FormAction(getString(R.string.share_act_cancel)) { _, _ -> sheets.dismiss() },
                    ),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun selectedShares(): List<Share> = loaded.filter { it.id in sharesState.selected }

    private fun batchCopySelected() {
        val rows = selectedShares()
        if (rows.isEmpty()) return
        val text = rows.joinToString("\n") { shareUrl(it) }
        val cm = getSystemService(android.content.ClipboardManager::class.java)
        cm.setPrimaryClip(android.content.ClipData.newPlainText(getString(R.string.ui_linnaspro_share), text))
        toast(getString(R.string.share_batch_copied_fmt, rows.size))
    }

    private fun batchRevokeSelected() {
        val rows = selectedShares()
        if (rows.isEmpty()) return
        sheets.show {
            ConfirmSheet(
                state = ConfirmSheetState(
                    title = getString(R.string.share_batch_revoke_title_fmt, rows.size),
                    subtitle = getString(R.string.share_batch_revoke_sub_fmt, rows.size),
                    confirmLabel = getString(R.string.share_batch_revoke_all),
                    cancelLabel = getString(R.string.share_batch_keep),
                    destructive = true,
                    onConfirm = {
                        lifecycleScope.launch {
                            try {
                                withContext(Dispatchers.IO) { client.deleteShares(rows.map { it.id }) }
                                sharesState.selected = emptySet()
                                sharesState.selecting = false
                                toast(getString(R.string.share_batch_revoked_fmt, rows.size))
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

    private fun showShareDialog(s: Share, url: String) {
        val bmp = QrCode.make(url, 520)
        loadStats(s)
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
                        InfoRow(getString(R.string.share_act_pwd_label), if (s.hasPassword) getString(R.string.ui_set) else getString(R.string.share_act_none)),
                        InfoRow(getString(R.string.share_act_download_label), if (s.allowDownload) getString(R.string.ui_allow) else getString(R.string.ui_block)),
                        InfoRow(getString(R.string.share_policy_expiry_label), if (s.expiresAt > 0) formatDate(s.expiresAt) else getString(R.string.ui_forever)),
                        InfoRow(
                            getString(R.string.share_policy_max_label),
                            when {
                                !s.allowDownload -> getString(R.string.ui_block)
                                s.oneTime -> getString(R.string.share_policy_single)
                                s.maxDownloads > 0 -> getString(R.string.share_policy_times_fmt, s.maxDownloads)
                                else -> getString(R.string.share_policy_unlimited)
                            },
                        ),
                    ),
                    // 「复制链接」不关闭弹层,便于同时扫码;与旧版行为一致
                    actions = listOf(
                        FormAction(getString(R.string.ui_copy_link), FormActionStyle.Primary, autoDismiss = false) { _, _ ->
                            copyUrl(url)
                            toast(getString(R.string.ui_link_copied))
                        },
                        FormAction(getString(R.string.share_act_close)) { _, _ -> sheets.dismiss() },
                    ),
                    extra = {
                        Column(Modifier.fillMaxWidth()) {
                            if (qr != null) qr()
                            Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                                ShareDailyChart(daily = sharesState.statsDaily, loading = sharesState.statsLoading)
                            }
                        }
                    },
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
                        FormField(getString(R.string.share_act_brand_title_new)),
                        FormField(getString(R.string.share_act_brand_tagline_new)),
                        FormField(getString(R.string.share_act_brand_cover_new)),
                    ),
                    // 用分段选择器替代「允许下载」复选框,默认禁止下载
                    segments = listOf(getString(R.string.ui_block_downloads), getString(R.string.ui_allow_downloads)),
                    selectedSegment = 0,
                    actions = listOf(
                        FormAction(getString(R.string.share_act_create), FormActionStyle.Primary) { values, segment ->
                            val vpath = values[0].trim()
                            val hoursVal = values[1].trim().toIntOrNull()?.takeIf { it > 0 } ?: 0
                            val cover = values.getOrNull(5)?.trim().orEmpty()
                            if (cover.isNotEmpty() && !Regex("^/[^\\s]+\\.(jpe?g|png|gif|webp|bmp|avif)$", RegexOption.IGNORE_CASE).matches(cover)) {
                                toast(getString(R.string.share_act_brand_cover_invalid))
                                return@FormAction
                            }
                            lifecycleScope.launch {
                                try {
                                    val s = withContext(Dispatchers.IO) {
                                        client.createShare(
                                            vpath, hoursVal, values[2], segment == 1,
                                            brandTitle = values.getOrNull(3)?.trim().orEmpty(),
                                            brandTagline = values.getOrNull(4)?.trim().orEmpty(),
                                            coverVPath = cover,
                                        )
                                    }
                                    toast(getString(R.string.share_act_created_fmt, s.name))
                                    loadList()
                                } catch (e: Exception) {
                                    toast(ErrorText.reason(applicationContext, e))
                                }
                            }
                        },
                        FormAction(getString(R.string.share_act_cancel)) { _, _ -> sheets.dismiss() },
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
                    subtitle = getString(R.string.share_act_cancel_sub_fmt, s.name),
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
