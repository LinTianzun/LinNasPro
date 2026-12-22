package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.SheetHost
import com.linnaspro.app.ui.trash.TrashRow
import com.linnaspro.app.ui.trash.TrashScreen
import com.linnaspro.app.ui.trash.TrashTier
import com.linnaspro.app.ui.trash.TrashTimeRange
import com.linnaspro.app.ui.trash.TrashUiState
import com.linnaspro.app.ui.trash.trashBuckets
import com.linnaspro.app.ui.trash.trashFiltered
import com.linnaspro.app.ui.trash.trashLibOptions
import com.linnaspro.app.ui.trash.trashSorted
import com.linnaspro.app.ui.trash.trashMetaLabel
import com.linnaspro.app.ui.trash.trashOriginLabel
import com.linnaspro.app.ui.trash.trashRemainingDays
import com.linnaspro.app.ui.trash.trashTier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * M7 回收站:列出 /api/trash 条目,支持恢复、彻底删除、清空。
 * 删除操作受角色控制(viewer 只读,服务端同样会拒绝写操作)。
 *
 * B③-6 起界面整体由 Compose 渲染(`ui/trash/TrashScreen.kt`),本类只保留数据与动作。
 * 新版版式:保留期提示条 → 「已删除 · N」分节行 → 卡片内逐行(分类图标/剩余天数/恢复胶囊)
 * → 底部「全部恢复 / 清空回收站」+ 说明。
 */
class TrashActivity : AppCompatActivity() {

    private val client = LinNasProClient()
    private val ui = TrashUiState()
    private var libs: List<Library> = emptyList()
    /** 原始条目:排序切换时只重排、不重新请求(A-07)。 */
    private var rawItems: List<TrashItem> = emptyList()
    private var retentionDays = 30

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        Prefs.init(applicationContext)
        setContent {
            LinNasTheme {
                TrashScreen(
                    state = ui,
                    onBack = { finish() },
                    onEmpty = { confirmEmpty() },
                    onRowMore = { item -> showRowSheet(item) },
                    onRestore = { item -> restoreEntry(item) },
                    onRestoreAll = { restoreAll() },
                    onSort = { sort -> ui.sort = sort; rebuildRows() },
                    onSelectLib = { lib -> ui.libFilter = lib; rebuildRows() },
                    onSelectTime = { range -> ui.timeFilter = range; rebuildRows() },
                    onClearFilters = {
                        ui.libFilter = ""
                        ui.timeFilter = TrashTimeRange.ALL
                        rebuildRows()
                    },
                )
            }
        }
        loadList()
    }

    private fun loadList() {
        ui.readOnly = !canWrite()
        lifecycleScope.launch {
            if (libs.isEmpty()) {
                libs = try { withContext(Dispatchers.IO) { client.libs() } } catch (_: Exception) { emptyList() }
            }
            // 保留天数来自服务端设置(缺省 30);0 = 不自动清理,必须保留为 0 而不是回退成 30。
            val parsed = try {
                withContext(Dispatchers.IO) { client.settingsInfo() }.optInt("trashRetentionDays", 30)
            } catch (_: Exception) {
                30
            }
            val days = parsed.takeIf { it >= 0 } ?: 30
            ui.retentionDays = days
            val items = try {
                withContext(Dispatchers.IO) { client.trash("") }
            } catch (e: Exception) {
                toast(getString(R.string.trash_load_failed, ErrorText.reason(applicationContext, e)))
                return@launch
            }
            rawItems = items
            retentionDays = days
            rebuildRows()
        }
    }

    /** 按当前排序 + 库/时间筛选重建行(A-07);不重新请求服务端,切换只重排/过滤内存里的条目。 */
    private fun rebuildRows() {
        val now = System.currentTimeMillis()
        val unknownOrigin = getString(R.string.trash_unknown_origin)
        val keepForever = retentionDays <= 0
        ui.libOptions = trashLibOptions(rawItems, libs)
        // 选中的库已经没有任何回收站内容时(例如刚全部恢复),清掉失效筛选,避免空列表困住。
        if (ui.libFilter.isNotEmpty() && ui.libOptions.none { it.id == ui.libFilter }) {
            ui.libFilter = ""
        }
        ui.totalCount = rawItems.size
        val filtered = trashFiltered(rawItems, ui.libFilter, ui.timeFilter, now)
        val sorted = trashSorted(filtered, ui.sort)
        ui.empty = rawItems.isEmpty()
        ui.noMatch = rawItems.isNotEmpty() && sorted.isEmpty()
        ui.buckets = trashBuckets(sorted, retentionDays, now)
        ui.rows = sorted.map { item ->
            val lib = libs.firstOrNull { l -> l.id == item.libId }
            val remaining = trashRemainingDays(item.trashedAt, retentionDays, now)
            TrashRow(
                item = item,
                meta = trashMetaLabel(
                    resources,
                    trashOriginLabel(item, lib, unknownOrigin),
                    item.trashedAt,
                    remaining,
                    keepForever = keepForever,
                ),
                expiring = trashTier(item.trashedAt, retentionDays, now) != TrashTier.CALM,
            )
        }
    }

    private val sheets = SheetHost(this)

    /** 行操作:恢复 / 彻底删除(只读用户直接提示)。 */
    private fun showRowSheet(it: TrashItem) {
        if (!canWrite()) {
            toast(getString(R.string.ui_read_only_users_can_t_2))
            return
        }
        // 弹层用 Compose 动作单(A-18 收尾),不再 new View 版 Sheet
        sheets.show {
            ActionSheet(
                state = ActionSheetState(
                    title = it.name,
                    items = listOf(
                        ActionItem(getString(R.string.ui_restore), iconRes = R.drawable.ic_refresh) {
                            sheets.dismiss()
                            restoreEntry(it)
                        },
                        ActionItem(
                            getString(R.string.ui_delete_permanently),
                            destructive = true,
                            iconRes = R.drawable.ic_trash_bin,
                        ) {
                            sheets.dismiss()
                            confirmDeleteEntry(it)
                        },
                    ),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun restoreEntry(it: TrashItem) {
        if (!canWrite()) {
            toast(getString(R.string.ui_read_only_users_can_t_2))
            return
        }
        lifecycleScope.launch {
            try {
                val dst = withContext(Dispatchers.IO) { client.trashRestore(it.id, it.libId) }
                toast(getString(R.string.trash_restored_to, dst.ifBlank { it.name }))
                loadList()
            } catch (e: Exception) {
                toast(getString(R.string.trash_restore_failed, ErrorText.reason(applicationContext, e)))
            }
        }
    }

    /** 「全部恢复」:按当前列表顺序逐个恢复,最后汇报成功数量。 */
    private fun restoreAll() {
        if (!canWrite()) {
            toast(getString(R.string.ui_read_only_users_can_t_2))
            return
        }
        val items = ui.rows.map { it.item }
        if (items.isEmpty()) return
        lifecycleScope.launch {
            var restored = 0
            for (item in items) {
                val ok = runCatching {
                    withContext(Dispatchers.IO) { client.trashRestore(item.id, item.libId) }
                }.isSuccess
                if (ok) restored++
            }
            toast(getString(R.string.trash_restore_all_done, restored))
            loadList()
        }
    }

    private fun confirmDeleteEntry(it: TrashItem) {
        sheets.show {
            ConfirmSheet(
                state = ConfirmSheetState(
                    title = getString(R.string.ui_delete_permanently),
                    subtitle = getString(R.string.trash_confirm_delete_body, it.name),
                    confirmLabel = getString(R.string.trash_action_delete),
                    cancelLabel = getString(R.string.trash_action_cancel),
                    destructive = true,
                    onConfirm = {
                        lifecycleScope.launch {
                            try {
                                withContext(Dispatchers.IO) { client.trashDelete(it.id, it.libId) }
                                toast(getString(R.string.trash_deleted_one, it.name))
                                loadList()
                            } catch (e: Exception) {
                                toast(getString(R.string.trash_delete_failed, ErrorText.reason(applicationContext, e)))
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun confirmEmpty() {
        if (!canWrite()) {
            toast(getString(R.string.ui_read_only_users_can_t_2))
            return
        }
        // 库列表尚未加载时仍允许清空(服务端按空 libId 清全部),避免按钮点了没反应。
        val names = libs.joinToString(getString(R.string.trash_lib_separator)) { it.name }
            .ifBlank { getString(R.string.trash_unknown_origin) }
        sheets.show {
            ConfirmSheet(
                state = ConfirmSheetState(
                    title = getString(R.string.ui_empty_recycle_bin),
                    subtitle = getString(R.string.trash_confirm_empty_body, names),
                    confirmLabel = getString(R.string.trash_action_clear),
                    cancelLabel = getString(R.string.trash_action_cancel),
                    destructive = true,
                    onConfirm = { doEmpty("") },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun doEmpty(lib: String) {
        lifecycleScope.launch {
            try {
                val n = withContext(Dispatchers.IO) { client.trashEmpty(lib) }
                toast(getString(R.string.trash_emptied, n))
                loadList()
            } catch (e: Exception) {
                toast(getString(R.string.trash_empty_failed, ErrorText.reason(applicationContext, e)))
            }
        }
    }

    private fun canWrite(): Boolean = ServerConfig.sessionRole != "viewer"

    private fun toast(msg: String) = Snack.show(msg)
}
