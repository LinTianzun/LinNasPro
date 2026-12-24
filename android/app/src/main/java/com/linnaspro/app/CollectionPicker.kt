package com.linnaspro.app
import com.linnaspro.app.ui.sheet.InputSheet
import com.linnaspro.app.ui.sheet.InputSheetState
import com.linnaspro.app.ui.sheet.ListSheet
import com.linnaspro.app.ui.sheet.ListSheetRow
import com.linnaspro.app.ui.sheet.ListSheetState
import com.linnaspro.app.ui.sheet.SheetHost

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * M27 可复用的「加入合集」底部选择器:列出当前账号的合集,点选即把一批 vpath 加入;
 * 也可当场新建合集并加入。供文件行「更多」菜单与批量操作复用。
 */
object CollectionPicker {

    fun show(
        sheets: SheetHost,
        scope: CoroutineScope,
        ctx: Context,
        client: LinNasProClient,
        vpaths: List<String>,
    ) {
        if (vpaths.isEmpty()) { Snack.show(ctx.getString(R.string.ui_nothing_to_add)); return }
        scope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { client.collectionsList() } }
            withContext(Dispatchers.Main) {
                val cols = res.getOrNull()
                if (cols == null) {
                    // 读取失败时不能弹出「还没有合集」的空选择器误导用户。
                    Snack.show(ctx.getString(R.string.media_c_load_failed))
                } else {
                    showSheet(sheets, scope, ctx, client, cols, vpaths)
                }
            }
        }
    }

    private fun showSheet(
        sheets: SheetHost,
        scope: CoroutineScope,
        ctx: Context,
        client: LinNasProClient,
        cols: List<Collection>,
        vpaths: List<String>,
    ) {
        val rows = mutableListOf<ListSheetRow>()
        rows += ListSheetRow(
            title = ctx.getString(R.string.ui_new_collection),
            iconRes = R.drawable.ic_folder_add,
            onClick = { promptNewCollection(sheets, scope, ctx, client, vpaths) },
        )
        cols.forEach { c ->
            rows += ListSheetRow(
                title = c.name,
                subtitle = c.entries.size.toString(),
                iconRes = R.drawable.ic_folder,
                onClick = { addToCollection(scope, ctx, client, c.id, c.name, vpaths) },
            )
        }
        sheets.show {
            ListSheet(
                ListSheetState(
                    title = ctx.getString(R.string.ft_add_to_collection_plain),
                    subtitle = ctx.getString(R.string.batch_selected, vpaths.size),
                    rows = rows,
                    emptyText = if (cols.isEmpty()) ctx.getString(R.string.ui_no_collections_yet_create_one) else null,
                    closeLabel = ctx.getString(R.string.action_cancel),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    /** 新建合集并立刻把这批 vpath 加进去(原来和列表同在一个 View 弹层里)。 */
    private fun promptNewCollection(
        sheets: SheetHost,
        scope: CoroutineScope,
        ctx: Context,
        client: LinNasProClient,
        vpaths: List<String>,
    ) {
        sheets.show {
            InputSheet(
                InputSheetState(
                    title = ctx.getString(R.string.ui_new_collection),
                    hint = ctx.getString(R.string.ui_collection_name),
                    emptyError = "请输入名称",
                    confirmLabel = ctx.getString(R.string.ui_create_and_add),
                    cancelLabel = ctx.getString(R.string.action_cancel),
                    onConfirm = { inputName ->
                        sheets.dismiss()
                        scope.launch {
                            val created = withContext(Dispatchers.IO) {
                                runCatching { client.collectionCreate(inputName) }.getOrNull()
                            }
                            withContext(Dispatchers.Main) {
                                if (created == null) {
                                    Snack.show(ctx.getString(R.string.ui_creation_failed))
                                } else {
                                    addToCollection(scope, ctx, client, created.id, created.name, vpaths)
                                }
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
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
                Snack.show(if (ok) "已加入「$name」" else ctx.getString(R.string.ui_couldn_t_add))
            }
        }
    }
}
