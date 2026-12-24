// media3 的 @UnstableApi 是 Java 的 @RequiresOptIn:编译期由下面的 @file:OptIn 约束,
// 而 lint 的 UnsafeOptInUsageError 只认 Java 注解,故在同一文件显式抑制,避免 50 条假错误。
@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")

package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.backup.BackupConfig
import com.linnaspro.app.domain.SettingsState
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.DirBrowserSheet
import com.linnaspro.app.ui.sheet.DirBrowserState
import com.linnaspro.app.ui.sheet.DirEntry
import com.linnaspro.app.ui.sheet.FormAction
import com.linnaspro.app.ui.sheet.FormActionStyle
import com.linnaspro.app.ui.sheet.FormField
import com.linnaspro.app.ui.sheet.FormSheet
import com.linnaspro.app.ui.sheet.FormSheetState
import com.linnaspro.app.ui.sheet.InfoRow
import com.linnaspro.app.ui.sheet.InfoSection
import com.linnaspro.app.ui.sheet.InfoSheet
import com.linnaspro.app.ui.sheet.InfoSheetState
import com.linnaspro.app.ui.sheet.InputSheet
import com.linnaspro.app.ui.sheet.InputSheetState
import com.linnaspro.app.ui.sheet.ListSheet
import com.linnaspro.app.ui.sheet.ListSheetRow
import com.linnaspro.app.ui.sheet.ListSheetSection
import com.linnaspro.app.ui.sheet.ListSheetState
import com.linnaspro.app.ui.sheet.SheetHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.vault.OrderedVaultItem
import com.linnaspro.app.ui.vault.VaultItem
import com.linnaspro.app.ui.vault.VaultScreen
import com.linnaspro.app.ui.vault.VaultSeriesItem
import com.linnaspro.app.ui.vault.VaultUiState
import kotlinx.coroutines.withContext
import java.io.File

// 由 VaultActivity.kt 拆出：全部为 `internal fun VaultActivity.xxx()` 扩展函数。

// 由 VaultActivity.kt 拆出：全部为 `internal fun VaultActivity.xxx()` 扩展函数，主文件只保留状态与页面骨架。

/**
 * 保险箱相对路径的上一级。
 *
 * 服务端多根协议里 `lib:<id>` 是「某个存储库的根锚点」,本身不是可进入的普通文件夹:
 *  - "a/b"       → "a"
 *  - "a"         → ""        (回到合并根)
 *  - "lib:3/a/b" → "lib:3/a"
 *  - "lib:3/a"   → "lib:3"   (进入该库根)
 *  - "lib:3"     → ""        (库根再上一级是合并根,不能把 lib:3 当文件夹)
 */
internal fun vaultParentPath(path: String): String {
    val p = path.trim('/')
    if (p.isEmpty()) return ""
    // `lib:<id>` 只是根锚点(p 本身就是锚点):它的上一级是合并根(空串),不能退化成同名文件夹。
    // 但 "lib:<id>/a" 的上一级正是锚点 "lib:<id>"(进入该库根),应正常返回 head。
    if (p.startsWith("lib:") && !p.contains('/')) return ""
    val cut = p.lastIndexOf('/')
    return if (cut < 0) "" else p.substring(0, cut)
}

/** 列表行相对路径:优先用服务端下发的 path;根层多根条目缺失时按 lib 补 `lib:<id>/name`。 */
internal fun vaultEntryRel(dir: String, e: VaultEntry): String = when {
    e.path.isNotBlank() -> e.path
    dir.isBlank() && e.lib.isNotBlank() -> "lib:" + e.lib + "/" + e.name
    dir.isBlank() -> e.name
    else -> dir.trimEnd('/') + "/" + e.name
}

    internal fun VaultActivity.loadList() {
        val token = vt ?: return
        vaultSearchSeq++
        ui.searching = false
        // 根层总览:不拉目录条目,改拉存储库卡片。
        if (ui.overview) {
            loadRoots(token)
            return
        }
        lifecycleScope.launch {
            val entries = try {
                withContext(Dispatchers.IO) { client.vaultList(token, vaultPath) }
            } catch (e: Exception) {
                // 从免密会话恢复后首次拉取失败:多半是服务端已失效(改密码/重启),
                // 清掉会话退回解锁,而不是停在空列表反复报错。
                if (resumedFromSession) {
                    resumedFromSession = false
                    vt = null
                    VaultSession.lock()
                    toast(getString(R.string.vault_session_expired))
                    promptUnlock()
                } else if (e is ApiException && e.code in 401..403) {
                    // 票据失效 / 无权限:这是「需要重新解锁」,不是「某存储库不可用」。
                    // 之前会落进下面的 4xx 分支误报「该存储库不可用」,现统一走会话失效退回解锁。
                    vt = null
                    VaultSession.lock()
                    toast(getString(R.string.vault_session_expired))
                    promptUnlock()
                } else if (vaultPath.startsWith("lib:") && e is ApiException && e.code in 400..499) {
                    // 多根协议:某存储库被禁用 / 移除后,`lib:<id>/...` 请求才会返回 4xx。
                    // 只有「确实确认该库不可用」(roots 里 available=false,或 roots 非空但查不到该库)
                    // 才提示并退回上一层;拿不到 roots、或该库仍可用时按普通读取失败处理,
                    // 避免一进保险箱 / 网络抖动就把正常库误报成「该存储库不可用」。
                    val libId = vaultPath.removePrefix("lib:").substringBefore('/')
                    val roots = ui.roots.takeIf { it.isNotEmpty() }
                        ?: try {
                            withContext(Dispatchers.IO) { client.vaultRoots(token) }
                        } catch (_: Exception) {
                            emptyList()
                        }
                    val hit = roots.firstOrNull { it.libId == libId }
                    val confirmedUnavailable = roots.isNotEmpty() && (hit == null || !hit.available)
                    if (confirmedUnavailable) {
                        toast(getString(R.string.vault_lib_unavailable))
                        vaultPath = vaultParentPath(vaultPath)
                        loadList()
                    } else {
                        toast(getString(R.string.vault_read_failed, ErrorText.reason(applicationContext, e)))
                    }
                } else {
                    toast(getString(R.string.vault_read_failed, ErrorText.reason(applicationContext, e)))
                }
                return@launch
            }
            resumedFromSession = false
            vaultEntries.clear()
            // 记住存储库 id → 名,供面包屑 / 根层小标签把 `lib:<id>` 显示成真实库名。
            val knownLibs = LinkedHashMap(ui.libNames)
            for (e in entries) {
                if (e.lib.isNotBlank() && e.libName.isNotBlank()) knownLibs[e.lib] = e.libName
            }
            if (knownLibs != ui.libNames) ui.libNames = knownLibs
            // 面包屑 / 当前位置
            ui.hint = if (vaultPath.isBlank()) getString(R.string.vault_root_hint) else getString(R.string.vault_location, "/$vaultPath")
            val rows = ArrayList<VaultItem>(entries.size + 1)
            if (vaultPath.isNotBlank()) {
                rows += VaultItem(rel = "..", name = getString(R.string.vault_up_one), meta = "", isDir = true, up = true)
            }
            for (e in entries) {
                val rel = vaultEntryRel(vaultPath, e)
                vaultEntries[rel] = e
                val ext = e.name.substringAfterLast('.', "").lowercase()
                // 图片 / 视频用服务端缩略图(经 vt 鉴权),失败时 Compose 侧仍显示图标底。
                val thumb = if (!e.isDir && (ext in FileKinds.VIDEO || ext in FileKinds.IMAGE)) {
                    client.vaultThumbUrl(token, rel)
                } else {
                    null
                }
                rows += VaultItem(
                    rel = rel,
                    name = e.name,
                    meta = if (e.isDir) "" else FileFormat.size(e.size) +
                        if (e.modTime > 0) "  ·  " + FileFormat.date(e.modTime) else "",
                    isDir = e.isDir,
                    thumbUrl = thumb,
                    // 只在合并根层展示库名小标签,进入某库内部后不再重复。
                    libName = if (vaultPath.isBlank() && e.libName.isNotBlank()) e.libName else null,
                    modTime = e.modTime,
                    size = e.size,
                )
            }
            val isEmpty = entries.isEmpty() && vaultPath.isBlank()
            ui.items = rows
            ui.empty = isEmpty
            if (isEmpty) ui.hint = getString(R.string.vault_empty)
            // 目录已变:丢掉上一层遗留的选中项,避免批量操作作用到已经看不见的条目上。
            validateSelection()
            syncActiveVaultTasks(token)
        }
    }

    /**
     * 加载保险箱根层「存储库总览」卡片(/api/vault/roots)。
     * 与 [loadList] 共用同一套会话失效兜底:从免密会话恢复后首次失败 → 退回解锁。
     */
    internal fun VaultActivity.loadRoots(token: String) {
        lifecycleScope.launch {
            val roots = try {
                withContext(Dispatchers.IO) { client.vaultRoots(token) }
            } catch (e: Exception) {
                if (resumedFromSession) {
                    resumedFromSession = false
                    vt = null
                    VaultSession.lock()
                    toast(getString(R.string.vault_session_expired))
                    promptUnlock()
                } else if (e is ApiException && e.code in 401..403) {
                    // 未解锁 / 票据失效:直接退回解锁,不再叠一条「读取失败」二次弹错。
                    vt = null
                    VaultSession.lock()
                    toast(getString(R.string.vault_session_expired))
                    promptUnlock()
                } else {
                    toast(getString(R.string.vault_read_failed, ErrorText.reason(applicationContext, e)))
                }
                return@launch
            }
            resumedFromSession = false
            // 记住存储库 id → 名,供库根面包屑把 `lib:<id>` 显示成真实库名。
            val knownLibs = LinkedHashMap(ui.libNames)
            for (r in roots) {
                if (r.libId.isNotBlank() && r.libName.isNotBlank()) knownLibs[r.libId] = r.libName
            }
            if (knownLibs != ui.libNames) ui.libNames = knownLibs
            val visible = visibleVaultRoots(roots)
            ui.roots = visible
            ui.items = emptyList()
            ui.empty = visible.isEmpty()
            ui.hint = if (visible.isEmpty()) getString(R.string.vault_empty) else getString(R.string.vault_overview_hint)
            vaultSelected.clear()
            applyVaultSelectionBar()
        }
    }

    internal fun VaultActivity.syncActiveVaultTasks(token: String) {
        // 频繁切换目录时 5 秒内复用上次结果,避免每个目录都额外打一次任务接口。
        val now = System.currentTimeMillis()
        if (now - vaultTasksSyncedAt in 0 until 5000) return
        vaultTasksSyncedAt = now
        lifecycleScope.launch {
            val resp = try {
                withContext(Dispatchers.IO) { client.vaultTasks(token) }
            } catch (_: Exception) { return@launch }
            val arr = resp.optJSONArray("tasks") ?: return@launch
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                val st = t.optString("state")
                if (st == "pending" || st == "running") {
                    watchVaultTask(token, t.optString("id"))
                    break
                }
            }
        }
    }

    internal fun VaultActivity.toggleVaultSelection(rel: String) {
        if (!vaultSelected.remove(rel)) vaultSelected.add(rel)
        applyVaultSelectionBar()
    }

    internal fun VaultActivity.applyVaultSelectionBar() {
        ui.selection = vaultSelected.toSet()
    }

    internal fun VaultActivity.validateSelection() {
        if (vaultSelected.retainAll(vaultEntries.keys)) applyVaultSelectionBar() else ui.selection = vaultSelected.toSet()
    }

    internal fun VaultActivity.exitVaultSelection() {
        vaultSelected.clear()
        applyVaultSelectionBar()
        loadList()
    }

    internal fun VaultActivity.showBatchActions() {
        val token = vt ?: return
        val rels = vaultSelected.toList()
        if (rels.isEmpty()) return
        // 系列详情里的多选只需要「移出系列」,且要二次确认(ConfirmSheet),别的动作在目录页做更合适。
        if (ui.seriesMode == 2) {
            confirmBatchRemoveFromSeries(rels)
            return
        }
        val items = listOf(
            ActionItem(getString(R.string.vault_series_add_here), iconRes = R.drawable.ic_star, subtitle = getString(R.string.vault_series_hint)) {
                showAddToSeries(rels)
            },
            ActionItem(getString(R.string.vault_export_to_library), iconRes = R.drawable.ic_download, subtitle = getString(R.string.vault_export_to_library_hint)) {
                pickLibraryDir { dest -> batchExport(token, rels, dest) }
            },
            ActionItem(getString(R.string.vault_zip_download), iconRes = R.drawable.ic_download, subtitle = getString(R.string.vault_zip_download_hint)) {
                batchZip(token, rels)
            },
            ActionItem(getString(R.string.vault_move_to), iconRes = R.drawable.ic_folder, subtitle = getString(R.string.vault_move_to_hint)) {
                showVaultDirPicker(token, rels, move = true)
            },
            ActionItem(getString(R.string.vault_download_local), iconRes = R.drawable.ic_download, subtitle = getString(R.string.vault_download_local_hint)) {
                batchDownload(token, rels)
            },
            ActionItem(getString(R.string.action_delete), destructive = true, iconRes = R.drawable.ic_trash_bin, subtitle = getString(R.string.vault_delete_batch_hint)) {
                confirmBatchDelete(token, rels)
            },
        )
        sheets.show {
            ActionSheet(
                state = ActionSheetState(
                    title = getString(R.string.vault_batch),
                    items = items,
                    subtitle = getString(R.string.vault_selected_count, rels.size),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun VaultActivity.showProgress(label: String, done: Long, total: Long) {
        runOnUiThread {
            val pct = if (total > 0) ((done * 100) / total).toInt().coerceIn(0, 100) else 0
            ui.progressLabel =
                if (total > 0) "$label · ${TransferFormat.progress(done, total)}"
                else "$label · ${TransferFormat.size(done)}"
            ui.progressPct = if (total > 0) pct / 100f else null
        }
    }

    internal fun VaultActivity.hideProgress() {
        runOnUiThread {
            ui.progressLabel = null
            ui.progressPct = null
        }
    }

    internal fun VaultActivity.vaultJoin(dir: String, name: String) =
        if (dir.isBlank()) name else dir.trimEnd('/') + "/" + name

    internal fun VaultActivity.showMkdir() {
        val token = vt ?: return
        sheets.show {
            InputSheet(
                state = InputSheetState(
                    title = getString(R.string.vault_new_folder),
                    hint = getString(R.string.vault_folder_name),
                    emptyError = getString(R.string.vault_name_required),
                    confirmLabel = getString(R.string.action_create),
                    cancelLabel = getString(R.string.action_cancel),
                    onConfirm = { nm ->
                        lifecycleScope.launch {
                            try {
                                withContext(Dispatchers.IO) { client.vaultMkdir(token, vaultJoin(vaultPath, nm)) }
                                toast(getString(R.string.vault_created_named, nm))
                                loadList()
                            } catch (e: Exception) { toast(getString(R.string.vault_create_failed, ErrorText.reason(applicationContext, e))) }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun VaultActivity.showChangePassword() {
        // 改密码是服务端的管理员接口(普通账号会 403):非管理员直接早退,不发请求。
        if (!SettingsState.canAdmin(ServerConfig.multiUser, ServerConfig.sessionRole)) {
            toast(getString(R.string.vault_change_password_admin_only))
            return
        }
        sheets.show {
            FormSheet(
                state = FormSheetState(
                    title = getString(R.string.vault_change_password),
                    fields = listOf(
                        FormField(getString(R.string.vault_current_password), password = true, required = true),
                        FormField(getString(R.string.vault_new_password), password = true, required = true),
                    ),
                    validate = { values, _ ->
                        if (values[0].isBlank() || values[1].length < 4) getString(R.string.vault_password_rule) else null
                    },
                    actions = listOf(
                        FormAction(getString(R.string.action_modify), FormActionStyle.Primary) { values, _ ->
                            val old = values[0]
                            val nw = values[1]
                            lifecycleScope.launch {
                                try {
                                    withContext(Dispatchers.IO) { client.vaultChangePassword(old, nw) }
                                    toast(getString(R.string.vault_password_changed))
                                    vt = null
                                    vaultPath = ""
                                    VaultSession.lock()
                                    ui.items = emptyList()
                                    ui.empty = false
                                    ui.selection = emptySet()
                                    // 旧密码已作废,清掉之前自动保存的指纹密码;下次解锁成功会重新自动保存。
                                    BiometricGate.clearSecret(this@showChangePassword, vaultPwKey())
                                    showLocked()
                                    promptUnlock()
                                } catch (e: Exception) { toast(getString(R.string.vault_modify_failed, ErrorText.reason(applicationContext, e))) }
                            }
                        },
                        FormAction(getString(R.string.action_cancel)) { _, _ -> sheets.dismiss() },
                    ),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }
