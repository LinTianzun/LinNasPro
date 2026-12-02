package com.linnaspro.app

import android.content.Context
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * M27 可复用的「加入合集」底部选择器:列出当前账号的合集,点选即把一批 vpath 加入;
 * 也可当场新建合集并加入。供文件行「更多」菜单与批量操作复用。
 */
object CollectionPicker {

    fun show(scope: CoroutineScope, ctx: Context, client: LinNasProClient, vpaths: List<String>) {
        if (vpaths.isEmpty()) { Toast.makeText(ctx, ctx.getString(R.string.ui_nothing_to_add), Toast.LENGTH_SHORT).show(); return }
        scope.launch {
            val cols = withContext(Dispatchers.IO) {
                runCatching { client.collectionsList() }.getOrDefault(emptyList())
            }
            withContext(Dispatchers.Main) { showSheet(scope, ctx, client, cols, vpaths) }
        }
    }

    private fun showSheet(
        scope: CoroutineScope, ctx: Context, client: LinNasProClient,
        cols: List<Collection>, vpaths: List<String>,
    ) {
        val sheet = Sheet(ctx, "加入合集", "${vpaths.size} 项")
        if (cols.isEmpty()) {
            sheet.text(ctx.getString(R.string.ui_no_collections_yet_create_one))
        } else {
            cols.forEach { c ->
                sheet.row(R.drawable.ic_folder, c.name, "${c.entries.size} 项") {
                    addToCollection(scope, ctx, client, c.id, c.name, vpaths)
                }
            }
        }
        sheet.section(ctx.getString(R.string.ui_new_collection))
        sheet.input(ctx.getString(R.string.ui_collection_name))
        sheet.primary(ctx.getString(R.string.ui_create_and_add)) {
            val name = sheet.value()
            if (name.isBlank()) { sheet.inputView()?.error = "请输入名称"; return@primary }
            val inputName = name
            sheet.dismiss()
            scope.launch {
                val created = withContext(Dispatchers.IO) {
                    runCatching { client.collectionCreate(inputName) }.getOrNull()
                }
                withContext(Dispatchers.Main) {
                    if (created == null) {
                        Toast.makeText(ctx, ctx.getString(R.string.ui_creation_failed), Toast.LENGTH_SHORT).show()
                        return@withContext
                    }
                    addToCollection(scope, ctx, client, created.id, created.name, vpaths)
                }
            }
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    private fun addToCollection(
        scope: CoroutineScope, ctx: Context, client: LinNasProClient,
        id: String, name: String, vpaths: List<String>,
    ) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { client.collectionAddEntries(id, vpaths) }.isSuccess
            }
            withContext(Dispatchers.Main) {
                Toast.makeText(ctx, if (ok) "已加入「$name」" else ctx.getString(R.string.ui_couldn_t_add), Toast.LENGTH_SHORT).show()
            }
        }
    }
}
