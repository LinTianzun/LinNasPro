package com.linnaspro.app

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.trash.TrashRow
import com.linnaspro.app.ui.trash.TrashScreen
import com.linnaspro.app.ui.trash.TrashUiState
import com.linnaspro.app.ui.trash.trashHintText
import com.linnaspro.app.ui.trash.trashMetaLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * M7 回收站:列出 /api/trash 条目,支持恢复、彻底删除、清空。
 * 删除操作受角色控制(viewer 只读,服务端同样会拒绝写操作)。
 *
 * B③-6 起界面整体由 Compose 渲染(`ui/trash/TrashScreen.kt`),本类只保留数据与动作。
 */
class TrashActivity : AppCompatActivity() {

    private val client = LinNasProClient()
    private val ui = TrashUiState()
    private var libs: List<Library> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        Prefs.init(applicationContext)
        setContent {
            LinNasTheme {
                TrashScreen(
                    state = ui,
                    onBack = { finish() },
                    onEmpty = { confirmEmpty(null) },
                    onRowMore = { item -> showRowSheet(item) },
                )
            }
        }
        loadList()
    }

    private fun loadList() {
        lifecycleScope.launch {
            if (libs.isEmpty()) {
                libs = try { withContext(Dispatchers.IO) { client.libs() } } catch (_: Exception) { emptyList() }
            }
            val items = try {
                withContext(Dispatchers.IO) { client.trash("") }
            } catch (e: Exception) {
                toast("读取失败: ${e.message}"); return@launch
            }
            ui.hint = trashHintText(resources, items.size)
            ui.empty = items.isEmpty()
            ui.rows = items.map { it ->
                val lib = libs.firstOrNull { l -> l.id == it.libId }
                TrashRow(item = it, meta = trashMetaLabel(it.size, it.trashedAt, lib?.name))
            }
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
        lifecycleScope.launch {
            try {
                val dst = withContext(Dispatchers.IO) { client.trashRestore(it.id, it.libId) }
                toast("已恢复:${dst.ifBlank { it.name }}")
                loadList()
            } catch (e: Exception) { toast("恢复失败: ${e.message}") }
        }
    }

    private fun confirmDeleteEntry(it: TrashItem) {
        val sheet = Sheet(this, getString(R.string.ui_delete_permanently), "彻底删除「${it.name}」?此操作不可恢复。")
        sheet.danger("删除") {
            sheet.dismiss()
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) { client.trashDelete(it.id, it.libId) }
                    toast("已删除 ${it.name}")
                    loadList()
                } catch (e: Exception) { toast("删除失败: ${e.message}") }
            }
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    private fun confirmEmpty(lib: Library?) {
        val scope = lib ?: run {
            val names = libs.joinToString("、") { it.name }
            if (libs.isEmpty()) return@confirmEmpty
            val allSheet = Sheet(this, getString(R.string.ui_empty_recycle_bin), "将清空 $names 下的回收站内容,此操作不可恢复。")
            allSheet.danger("清空") { allSheet.dismiss(); doEmpty("") }
            allSheet.tonal("取消") { allSheet.dismiss() }
            allSheet.show()
            return@confirmEmpty
        }
        val sheet = Sheet(this, getString(R.string.ui_empty_recycle_bin), "将清空「${scope.name}」的回收站内容,此操作不可恢复。")
        sheet.danger("清空") { sheet.dismiss(); doEmpty(scope.id) }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    private fun doEmpty(lib: String) {
        lifecycleScope.launch {
            try {
                val n = withContext(Dispatchers.IO) { client.trashEmpty(lib) }
                toast("已清空 $n 个条目")
                loadList()
            } catch (e: Exception) { toast("清空失败: ${e.message}") }
        }
    }

    private fun canWrite(): Boolean = ServerConfig.sessionRole != "viewer"

    private fun toast(msg: String) = android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
}
