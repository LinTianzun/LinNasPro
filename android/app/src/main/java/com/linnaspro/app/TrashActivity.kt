package com.linnaspro.app

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.trash.TrashRow
import com.linnaspro.app.ui.trash.TrashScreen
import com.linnaspro.app.ui.trash.TrashUiState
import com.linnaspro.app.ui.trash.trashSorted
import com.linnaspro.app.ui.trash.trashMetaLabel
import com.linnaspro.app.ui.trash.trashOriginLabel
import com.linnaspro.app.ui.trash.trashRemainingDays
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
            // 保留天数来自服务端设置(缺省 30);只读用户也能读 /api/settings,读失败时退回默认值。
            val days = try {
                withContext(Dispatchers.IO) { client.settingsInfo() }.optInt("trashRetentionDays", 30)
            } catch (_: Exception) {
                30
            }.takeIf { it > 0 } ?: 30
            ui.retentionDays = days
            val items = try {
                withContext(Dispatchers.IO) { client.trash("") }
            } catch (e: Exception) {
                toast(getString(R.string.trash_load_failed, e.message.orEmpty()))
                return@launch
            }
            rawItems = items
            retentionDays = days
            rebuildRows()
        }
    }

    /** 按当前排序重建行(A-07);不重新请求服务端,切换排序只重排内存里的条目。 */
    private fun rebuildRows() {
        val now = System.currentTimeMillis()
        val unknownOrigin = getString(R.string.trash_unknown_origin)
        val sorted = trashSorted(rawItems, ui.sort)
        ui.empty = sorted.isEmpty()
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
                ),
                expiring = item.trashedAt > 0L && remaining <= 3,
            )
        }
    }

    /** 行操作:恢复 / 彻底删除(只读用户直接提示)。 */
    private fun showRowSheet(it: TrashItem) {
        if (!canWrite()) {
            toast(getString(R.string.ui_read_only_users_can_t_2))
            return
        }
        // 用底部 Sheet 替代系统弹出菜单,与其余二级页统一主题化观感
        val sheet = Sheet(this, it.name)
        sheet.row(R.drawable.ic_refresh, getString(R.string.ui_restore)) { restoreEntry(it) }
        sheet.row(R.drawable.ic_trash_bin, getString(R.string.ui_delete_permanently), destructive = true) { confirmDeleteEntry(it) }
        sheet.show()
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
                toast(getString(R.string.trash_restore_failed, e.message.orEmpty()))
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
        val sheet = Sheet(
            this,
            getString(R.string.ui_delete_permanently),
            getString(R.string.trash_confirm_delete_body, it.name),
        )
        sheet.danger(getString(R.string.trash_action_delete)) {
            sheet.dismiss()
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) { client.trashDelete(it.id, it.libId) }
                    toast(getString(R.string.trash_deleted_one, it.name))
                    loadList()
                } catch (e: Exception) {
                    toast(getString(R.string.trash_delete_failed, e.message.orEmpty()))
                }
            }
        }
        sheet.tonal(getString(R.string.trash_action_cancel)) { sheet.dismiss() }
        sheet.show()
    }

    private fun confirmEmpty() {
        if (!canWrite()) {
            toast(getString(R.string.ui_read_only_users_can_t_2))
            return
        }
        // 库列表尚未加载时仍允许清空(服务端按空 libId 清全部),避免按钮点了没反应。
        val names = libs.joinToString(getString(R.string.trash_lib_separator)) { it.name }
            .ifBlank { getString(R.string.trash_unknown_origin) }
        val sheet = Sheet(
            this,
            getString(R.string.ui_empty_recycle_bin),
            getString(R.string.trash_confirm_empty_body, names),
        )
        sheet.danger(getString(R.string.trash_action_clear)) { sheet.dismiss(); doEmpty("") }
        sheet.tonal(getString(R.string.trash_action_cancel)) { sheet.dismiss() }
        sheet.show()
    }

    private fun doEmpty(lib: String) {
        lifecycleScope.launch {
            try {
                val n = withContext(Dispatchers.IO) { client.trashEmpty(lib) }
                toast(getString(R.string.trash_emptied, n))
                loadList()
            } catch (e: Exception) {
                toast(getString(R.string.trash_empty_failed, e.message.orEmpty()))
            }
        }
    }

    private fun canWrite(): Boolean = ServerConfig.sessionRole != "viewer"

    private fun toast(msg: String) = android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
}
