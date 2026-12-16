package com.linnaspro.app
import androidx.lifecycle.lifecycleScope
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
import com.linnaspro.app.ui.vault.OrderedVaultItem
import com.linnaspro.app.ui.vault.VaultItem
import com.linnaspro.app.ui.vault.VaultSeriesItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
internal fun VaultActivity.seriesDrillTo(dir: String) {
    val token = vt ?: return
    ui.seriesDrill = dir
    ui.selection = emptySet()
    lifecycleScope.launch {
        ui.seriesItems = if (dir.isBlank()) {
            val all = runCatching { withContext(Dispatchers.IO) { client.vaultSeriesList(seriesUser(), token) } }
                .getOrDefault(emptyList()).firstOrNull { it.id == ui.seriesId }
            if (all == null) emptyList() else buildSeriesRows(token, all)
        } else {
            drillRows(token, dir)
        }
    }
}

/** 系列内返回上一级;到系列根就恢复系列条目列表。 */
internal fun VaultActivity.seriesDrillUp() {
    val cur = ui.seriesDrill
    if (cur.isBlank()) return
    // 与浏览一致:`lib:<id>` 库根再上一级是系列根(""),不能停在 lib:<id> 原地打转。
    val parent = vaultParentPath(cur)
    if (parent.isBlank()) {
        ui.seriesDrill = ""
        val token = vt ?: return
        lifecycleScope.launch {
            val all = runCatching { withContext(Dispatchers.IO) { client.vaultSeriesList(seriesUser(), token) } }
                .getOrDefault(emptyList()).firstOrNull { it.id == ui.seriesId } ?: return@launch
            ui.seriesItems = buildSeriesRows(token, all)
        }
    } else {
        enterSeriesDir(parent)
    }
}

/**
 * 系列详情顶部的「播放全部」:按系列内顺序取第一条可播放音视频,
 * 交给与单点一样的 [startSeriesPlayer](同一套递归连播队列)。
 */
internal fun VaultActivity.playAllInSeries() {
    val token = vt ?: return
    lifecycleScope.launch {
        val queue = seriesQueueDeep(token)
        val first = queue.firstOrNull()
        if (first == null) {
            toast(getString(R.string.vault_series_no_playable))
            return@launch
        }
        startSeriesPlayer(first.first)
    }
}

/** 系列详情顶部的「添加内容」:回到保险箱根目录,按既有「批量操作 → 加入系列」流程选文件。 */
internal fun VaultActivity.beginSeriesAddContent() {
    if (vt == null) { toast(getString(R.string.vault_please_unlock)); return }
    goVaultRoot()
    toast(getString(R.string.vault_series_add_content_hint))
}

/**
 * `VaultActivity.sheets` 是页面私有字段(SheetMigrationTest 守住 `private val`),
 * 系列代码借这里的窄口子拿到同一个弹层宿主,显示/关闭照旧走 `sheets.show { … }` / `sheets.dismiss()`。
 */
internal fun VaultActivity.seriesSheets(): com.linnaspro.app.ui.sheet.SheetHost = seriesSheetHost()
