package com.linnaspro.app

import android.view.View
import androidx.core.content.pm.PackageInfoCompat
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.tabs.*

// 主壳弹层(关于 / 更多菜单 / 只读判定 / 通用动作面板):从 MainActivity.kt 拆出,纯搬运
/** 「关于」:应用/服务端版本与仓库说明(纯弹窗,不新增页面)。 */
internal fun MainActivity.showAboutDialog() {
    val pkg = packageManager.getPackageInfo(packageName, 0)
    val text = getString(
        R.string.about_body,
        pkg.versionName ?: "",
        PackageInfoCompat.getLongVersionCode(pkg).toString(),
        meVersion.value.ifBlank { "—" },
    )
    com.linnaspro.app.ui.compose.ComposeDialogs.show(this) { dismiss ->
        com.linnaspro.app.ui.compose.InfoDialog(
            title = getString(R.string.about_title),
            text = text,
            closeText = getString(R.string.action_close),
            onDismiss = dismiss,
        )
    }
}


internal fun MainActivity.showTopMenu(anchor: View) {
    val actions = mutableListOf<Pair<String, () -> Unit>>()
    // 上传 / 设置页没有文件列表,不展示新建文件夹与筛选类操作。
    val browseMenu = currentTab == R.id.tab_files || currentTab == R.id.tab_media
    if (browseMenu && canWrite()) actions += "新建文件夹" to { fileTab.mkdirDialog() }
    actions += getString(R.string.ui_scan_for_servers_again) to { connectAndLoad(silent = true) }
    actions += getString(R.string.ui_connect_to_another_server) to { ServerConnectActivity.start(this) }
    actions += getString(R.string.ui_favorites_and_recent) to { fileTab.showFavoritesAndRecents() }
    actions += getString(R.string.ui_search_file_contents) to { fileTab.showContentSearch() }
    actions += getString(R.string.ui_search_history) to { fileTab.showSearchHistory() }
    if (browseMenu) {
        actions += getString(R.string.ui_filter_by_type) to { fileTab.chooseTypeFilter() }
        actions += getString(R.string.ui_filter_by_size) to { fileTab.chooseSizeFilter() }
        actions += getString(R.string.ui_filter_by_time) to { fileTab.chooseTimeFilter() }
        if (fileTab.hasActiveFilter()) actions += getString(R.string.ui_clear_filters) to {
            fileTab.clearFilters(); toast(getString(R.string.ui_filters_cleared))
        }
    }
    showActionSheet("更多", actions)
}

/** 当前所在存储库是否只读(根目录或未知库按可写处理)。 */
internal fun MainActivity.isCurrentLibReadOnly(): Boolean {
    if (fileTab.pathState.atRoot) return false
    val libId = fileTab.pathState.path.trimStart('/').substringBefore('/')
    return mLibs.firstOrNull { it.id == libId }?.readOnly == true
}

/** 统一的「更多」动作面板:改用 Sheet 视觉(拖动条 + 圆角卡片行),替代默认 PopupMenu 的突兀样式。 */
internal fun MainActivity.showActionSheet(title: String?, actions: List<Pair<String, () -> Unit>>) {
    sheets.show {
        ActionSheet(
            ActionSheetState(
                title = title ?: "操作",
                items = actions.map { (label, action) ->
                    ActionItem(
                        label = label,
                        destructive = label.startsWith("删除") || label.startsWith("清空") || label.contains("移除"),
                        onClick = action,
                    )
                },
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}
