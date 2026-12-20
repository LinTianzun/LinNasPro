package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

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

/**
 * 保险箱「我的系列」的业务逻辑(从 [VaultActivity] 拆出的独立文件)。
 *
 * 和 Web 端同一套语义:系列按账号保存(所以请求带 `X-Series-User`),条目是保险箱相对路径,
 * 顺序由用户决定(整表重排),封面 = 系列里第一张图片/视频,可被用户选的纯色覆盖。
 */

/** 调色板名(与 Web 端 SERIES_COLORS 一致,服务端只当字符串存)。 */
internal fun VaultActivity.toggleSeriesView() {
    when (ui.seriesMode) {
        0 -> goSeriesList()
        else -> goVaultRoot()
    }
}

internal fun VaultActivity.goVaultRoot() {
    ui.seriesMode = 0
    ui.seriesDrill = ""
    ui.seriesSelecting = false
    ui.selection = emptySet()
    exitVaultSelection()
    loadList()
}

internal fun VaultActivity.goSeriesList() {
    ui.seriesMode = 1
    ui.seriesId = ""
    ui.seriesName = ""
    ui.seriesDrill = ""
    ui.seriesSelecting = false
    ui.selection = emptySet()
    ui.seriesItems = emptyList()
    applyVaultSelectionBar()
    loadSeries()
}

/** 系列接口归属的账号:多用户模式下用当前登录名,单用户模式用固定占位。 */
internal fun VaultActivity.seriesUser(): String =
    ServerConfig.sessionUser.ifBlank { "default" }

/**
 * 合并到系列末尾:已有条目保持原顺序,新条目追加在后面,重复的只留一份。
 * 和服务端 `vault_series.go` 的 merge 语义一致,单测可脱离 Android 直接验证。
 */
internal fun VaultActivity.loadSeries(after: (List<VaultSeries>) -> Unit = {}) {
    val token = vt ?: return
    val user = seriesUser()
    lifecycleScope.launch {
        val list = try {
            withContext(Dispatchers.IO) { client.vaultSeriesList(user, token) }
        } catch (e: Exception) {
            toast(getString(R.string.vault_series_load_failed, ErrorText.reason(applicationContext, e)))
            emptyList()
        }
        ui.seriesLoaded = true
        ui.seriesList = decorateSeries(token, list)
        after(list)
    }
}

/**
 * 给每个系列算出封面:取系列里第一张「图片/视频」的保险箱缩略图。
 * 不看 isDir 标记——服务端对不存在的条目不会给类型,按扩展名判断已经足够,
 * 目的只是让封面尽量有意义,猜错最多是不显示封面图。
 */
internal fun VaultActivity.decorateSeries(token: String, list: List<VaultSeries>): List<VaultSeriesItem> = list.map { s ->
    val coverPath = s.paths.firstOrNull { p ->
        val ext = p.substringAfterLast('.', "").lowercase()
        ext in FileKinds.VIDEO || ext in FileKinds.IMAGE
    }
    VaultSeriesItem(
        id = s.id,
        name = s.name,
        count = s.paths.size,
        coverUrl = coverPath?.let { client.vaultThumbUrl(token, it) },
        color = s.color,
    )
}

/** 打开系列:按系列里的顺序把条目映射成保险箱路径,已不存在/已删的条目只是从视图里省掉。 */
internal fun VaultActivity.openSeries(s: VaultSeriesItem) {
    val token = vt ?: return
    val user = seriesUser()
    ui.seriesSelecting = false
    ui.selection = emptySet()
    applyVaultSelectionBar()
    ui.seriesMode = 2
    ui.seriesId = s.id
    ui.seriesName = s.name
    lifecycleScope.launch {
        val all = runCatching { withContext(Dispatchers.IO) { client.vaultSeriesList(user, token) } }
            .getOrDefault(emptyList())
            .firstOrNull { it.id == s.id }
        if (all == null) {
            toast(getString(R.string.vault_series_load_failed, ""))
            goSeriesList()
            return@launch
        }
        ui.seriesName = all.name
        ui.seriesDrill = ""
        ui.seriesItems = buildSeriesRows(token, all)
    }
}

/**
 * 系列条目 → 行。
 *
 * `isDir` 只由路径结尾的 `/` 判定:系列里存的是「相对保险箱根的路径」,不依赖列目录结果。
 * 以前只列根目录再按路径匹配,大库里子目录中的路径根本不在根清单里,于是文件夹被当成文件、
 * 点开一片空白——这就是「Android 保险箱里看不了系列里的文件」的根因。
 */
internal suspend fun VaultActivity.buildSeriesRows(token: String, s: VaultSeries): List<OrderedVaultItem> {
    val byPath = enrichEntries(token, s.paths)
    val entries = s.paths.map { p ->
        val rel = seriesRel(p)
        rel to seriesRowIsDir(p, byPath[rel]?.isDir)
    }
    // 逐层列目录(≤ SERIES_MAX_DEPTH 层),每个目录只列一次,缓存后交给纯函数递归展开。
    val childCache = HashMap<String, List<VaultEntry>>()
    prefetchSeriesChildren(token, entries, 1, SERIES_MAX_DEPTH, childCache)
    val entryByRel = HashMap<String, VaultEntry>(byPath)
    childCache.values.forEach { list ->
        list.forEach { e -> entryByRel[seriesRel(e.path.ifBlank { e.name })] = e }
    }
    val plans = planSeriesRows(entries, childrenOf = { rel ->
        childCache[rel].orEmpty().map { seriesRel(it.path.ifBlank { it.name }) to it.isDir }
    })
    val total = plans.size
    return plans.mapIndexed { idx, plan ->
        OrderedVaultItem(
            item = seriesRowItem(token, plan.rel, plan.isDir, entryByRel[plan.rel]),
            order = idx + 1,
            canUp = idx > 0,
            canDown = idx < total - 1,
            moveUp = { moveSeriesEntry(s, s.paths[idx], -1) },
            moveDown = { moveSeriesEntry(s, s.paths[idx], 1) },
            draggable = true,
            children = plan.children.map { seriesChildRow(token, it, entryByRel) },
        )
    }
}

/** 预取目录树:每个目录只列一次,失败按空处理(不影响其它分支)。 */
internal suspend fun VaultActivity.prefetchSeriesChildren(
    token: String,
    entries: List<Pair<String, Boolean>>,
    depth: Int,
    maxDepth: Int,
    cache: MutableMap<String, List<VaultEntry>>,
) {
    if (depth >= maxDepth) return
    for ((rel, isDir) in entries) {
        if (!isDir) continue
        val kids = listSeriesChildren(token, rel)
        if (kids.isEmpty()) continue
        cache[rel] = kids
        prefetchSeriesChildren(
            token,
            kids.map { seriesRel(it.path.ifBlank { it.name }) to it.isDir },
            depth + 1,
            maxDepth,
            cache,
        )
    }
}

/** 系列行 → VaultItem:名字/大小/缩略图尽量取自真实条目,取不到就按路径兜底。 */
internal fun VaultActivity.refreshSeries(seriesId: String) {
    val token = vt ?: return
    lifecycleScope.launch {
        val list = runCatching { withContext(Dispatchers.IO) { client.vaultSeriesList(seriesUser(), token) } }
            .getOrDefault(emptyList())
        ui.seriesList = decorateSeries(token, list)
        val s = list.firstOrNull { it.id == seriesId } ?: run { goSeriesList(); return@launch }
        if (ui.seriesDrill.isNotBlank()) {
            ui.seriesItems = drillRows(token, ui.seriesDrill)
        } else {
            ui.seriesItems = buildSeriesRows(token, s)
        }
    }
}

// ---------- 新建 / 改名 / 删除 ----------
