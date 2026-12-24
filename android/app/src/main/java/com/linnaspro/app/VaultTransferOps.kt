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
    internal fun VaultActivity.zipEntry(token: String, e: VaultEntry, rel: String) {
        lifecycleScope.launch {
            val tmpDir = File(cacheDir, "vault_dl").apply { mkdirs() }
            val base = (if (e.isDir) e.name else e.name.substringBeforeLast('.')).ifBlank { getString(R.string.action_download) }
            val zipName = "$base.zip"
            val temp = File(tmpDir, zipName.replace('/', '_').replace('\\', '_'))
            showProgress(getString(R.string.vault_zip_named, e.name), 0, 0)
            try {
                withContext(Dispatchers.IO) {
                    client.vaultZip(token, listOf(rel), zipName, temp) { done, total ->
                        showProgress(getString(R.string.vault_zip_named, e.name), done, total)
                    }
                }
                val saved = withContext(Dispatchers.IO) { DownloadSaver.save(this@zipEntry, temp, zipName) }
                if (saved == null) {
                    toast(getString(R.string.vault_zip_no_dir))
                } else {
                    toast(getString(R.string.saved_to_named, saved.label))
                    openSaved(saved)
                }
            } catch (ex: kotlinx.coroutines.CancellationException) {
                throw ex
            } catch (ex: Exception) {
                toast(getString(R.string.vault_zip_failed, ErrorText.reason(applicationContext, ex)))
            } finally {
                temp.delete()
                hideProgress()
            }
        }
    }

    internal fun VaultActivity.renameEntry(token: String, e: VaultEntry, rel: String) {
        sheets.show {
            InputSheet(
                state = InputSheetState(
                    title = getString(R.string.action_rename),
                    subtitle = getString(R.string.vault_rename_hint),
                    hint = getString(R.string.vault_new_name),
                    initial = e.name,
                    emptyError = getString(R.string.vault_name_empty),
                    confirmLabel = getString(R.string.action_ok),
                    cancelLabel = getString(R.string.action_cancel),
                    onConfirm = { name ->
                        // 名字没变就什么都不做(弹层已自行关闭)。
                        if (name != e.name) {
                            lifecycleScope.launch {
                                try {
                                    withContext(Dispatchers.IO) { client.vaultRename(token, rel, name) }
                                    toast(getString(R.string.vault_renamed, name))
                                    loadList()
                                } catch (ex: kotlinx.coroutines.CancellationException) {
                throw ex
            } catch (ex: Exception) {
                                    toast(getString(R.string.vault_rename_failed, ErrorText.reason(applicationContext, ex)))
                                }
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun VaultActivity.batchExport(token: String, rels: List<String>, dest: String) {
        lifecycleScope.launch {
            showProgress(getString(R.string.vault_exporting_count, rels.size), 0, 0)
            try {
                val resp = withContext(Dispatchers.IO) { client.vaultExportAsync(token, rels, dest) }
                watchVaultTask(token, resp.optString("taskId"))
            } catch (ex: kotlinx.coroutines.CancellationException) {
                throw ex
            } catch (ex: Exception) {
                hideProgress()
                toast(getString(R.string.vault_export_failed, ErrorText.reason(applicationContext, ex)))
            }
        }
    }

    internal fun VaultActivity.batchDownload(token: String, rels: List<String>) {
        lifecycleScope.launch {
            val tmpDir = File(cacheDir, "vault_dl").apply { mkdirs() }
            var ok = 0
            var where = ""
            for ((i, rel) in rels.withIndex()) {
                val name = rel.substringAfterLast('/')
                val tmp = File(tmpDir, name.replace('/', '_'))
                try {
                    withContext(Dispatchers.IO) {
                        client.vaultDownload(token, rel, tmp) { done, total ->
                            showProgress(getString(R.string.vault_download_progress, i + 1, rels.size, name), done, total)
                        }
                    }
                    val saved = withContext(Dispatchers.IO) { DownloadSaver.save(this@batchDownload, tmp, name) }
                    if (saved != null) { ok++; where = saved.label }
                } catch (_: Exception) {
                    // 单个失败继续,最后统一提示
                } finally {
                    tmp.delete()
                }
            }
            hideProgress()
            vaultSelected.clear()
            applyVaultSelectionBar()
            toast(
                if (ok == 0) getString(R.string.vault_download_failed)
                else getString(R.string.vault_downloaded_to, ok, rels.size, where)
            )
            loadList()
        }
    }

    internal fun VaultActivity.batchZip(token: String, rels: List<String>) {
        lifecycleScope.launch {
            val tmpDir = File(cacheDir, "vault_dl").apply { mkdirs() }
            val zipName = getString(R.string.vault_zip_filename, System.currentTimeMillis())
            val temp = File(tmpDir, zipName)
            showProgress(getString(R.string.vault_zip_count, rels.size), 0, 0)
            try {
                withContext(Dispatchers.IO) {
                    client.vaultZip(token, rels, zipName, temp) { done, total ->
                        showProgress(getString(R.string.vault_zip_count, rels.size), done, total)
                    }
                }
                val saved = withContext(Dispatchers.IO) { DownloadSaver.save(this@batchZip, temp, zipName) }
                hideProgress()
                vaultSelected.clear()
                applyVaultSelectionBar()
                if (saved == null) {
                    toast(getString(R.string.vault_zip_no_dir))
                } else {
                    toast(getString(R.string.saved_to_named, saved.label))
                    openSaved(saved)
                }
            } catch (ex: kotlinx.coroutines.CancellationException) {
                throw ex
            } catch (ex: Exception) {
                hideProgress()
                toast(getString(R.string.vault_zip_failed, ErrorText.reason(applicationContext, ex)))
            } finally {
                temp.delete()
            }
        }
    }

    internal fun VaultActivity.confirmBatchDelete(token: String, rels: List<String>, afterDelete: (() -> Unit)? = null) {
        sheets.show {
            ConfirmSheet(
                state = ConfirmSheetState(
                    title = getString(R.string.action_delete),
                    subtitle = getString(R.string.vault_delete_selected_hint, rels.size),
                    confirmLabel = getString(R.string.action_delete),
                    cancelLabel = getString(R.string.action_cancel),
                    destructive = true,
                    onConfirm = {
                        lifecycleScope.launch {
                            try {
                                withContext(Dispatchers.IO) { client.vaultDelete(token, rels) }
                                vaultSelected.clear()
                                applyVaultSelectionBar()
                                toast(getString(R.string.vault_deleted_count, rels.size))
                                loadList()
                                afterDelete?.invoke()
                            } catch (ex: kotlinx.coroutines.CancellationException) {
                throw ex
            } catch (ex: Exception) { toast(getString(R.string.vault_delete_failed, ErrorText.reason(applicationContext, ex))) }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun VaultActivity.showVaultDirPicker(token: String, rels: List<String>, move: Boolean) {
        lifecycleScope.launch {
        // 先取存储库列表,在目录选择器顶部给「存储库」快捷区,支持跨库移动/复制;
        // 取不到(旧服务端 404 等)就降级为只在当前库内浏览。
        val roots = try {
            withContext(Dispatchers.IO) { client.vaultRoots(token) }
        } catch (_: Exception) {
            emptyList()
        }
        val quick = roots.filter { !it.isMain && it.available && it.entryPath.isNotBlank() }
            .map { DirEntry(label = (it.libName.ifBlank { it.name }) + " /", path = it.entryPath) }
        sheets.show {
            DirBrowserSheet(
                state = DirBrowserState(
                    title = getString(if (move) R.string.vault_move_to else R.string.vault_copy_to),
                    subtitle = getString(R.string.vault_pick_folder_hint),
                    primaryLabel = getString(if (move) R.string.vault_move_here else R.string.vault_copy_here),
                    cancelLabel = getString(R.string.action_cancel),
                    crumbText = { dir ->
                        // 多根协议:`lib:<id>` 段显示成库名,其余按相对路径原样展示。
                        val shown = if (dir.isBlank()) {
                            getString(R.string.vault_root)
                        } else {
                            "/" + dir.split("/").joinToString("/") { seg ->
                                if (seg.startsWith("lib:")) ui.libNames[seg.removePrefix("lib:")] ?: seg.removePrefix("lib:") else seg
                            }
                        }
                        getString(R.string.vault_location, shown)
                    },
                    // 根目录永远可选:即使当前在深层目录也能一键回到根
                    rootEntry = DirEntry(label = getString(R.string.vault_root), path = ""),
                    // 顶部「存储库」快捷区:点一下定位到该库的保险箱根(lib:<id>),即可跨库移动/复制。
                    quickEntries = quick,
                    upEntry = { dir ->
                        if (dir.isBlank()) null
                        else DirEntry(
                            label = getString(R.string.vault_up_level),
                            // `lib:<id>` 库根的上一级是合并根(""),不能把 lib:<id> 当文件夹。
                            path = vaultParentPath(dir),
                        )
                    },
                    loader = { dir ->
                        val entries = try {
                            withContext(Dispatchers.IO) { client.vaultList(token, dir) }
                        } catch (_: Exception) {
                            emptyList()
                        }
                        entries.filter { it.isDir }
                            // 根层多根条目用服务端下发的 path(`lib:<id>/...`),不要自己拼名字。
                            .map { d -> DirEntry(label = d.name + " /", path = d.path.ifBlank { vaultJoin(dir, d.name) }) }
                    },
                    onPrimary = { target, _ ->
                        val bad = rels.any { target == it || isDescendantPath(target, it) }
                        if (move && bad) {
                            getString(R.string.vault_move_invalid)
                        } else {
                            sheets.dismiss()
                            lifecycleScope.launch {
                                showProgress(
                                    getString(
                                        R.string.vault_task_running,
                                        getString(if (move) R.string.vault_move_verb else R.string.vault_copy_verb),
                                    ),
                                    0, 0,
                                )
                                try {
                                    val res = withContext(Dispatchers.IO) {
                                        if (move) client.vaultMoveAsync(token, rels, target)
                                        else client.vaultCopyAsync(token, rels, target)
                                    }
                                    val taskId = res.optString("taskId")
                                    if (taskId.isBlank()) {
                                        // 旧服务端不支持 async:退回同步结果提示。
                                        hideProgress()
                                        toastVaultResult(
                                            res,
                                            getString(if (move) R.string.vault_move_verb else R.string.vault_copy_verb),
                                        )
                                        vaultSelected.clear()
                                        applyVaultSelectionBar()
                                        loadList()
                                    } else {
                                        watchVaultTask(token, taskId)
                                        vaultSelected.clear()
                                        applyVaultSelectionBar()
                                    }
                                } catch (ex: kotlinx.coroutines.CancellationException) {
                throw ex
            } catch (ex: Exception) {
                                    hideProgress()
                                    toast(getString(R.string.vault_op_failed, ErrorText.reason(applicationContext, ex)))
                                }
                            }
                            null
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
        }
    }

    internal fun VaultActivity.isDescendantPath(path: String, parent: String): Boolean {
        val p = parent.trimEnd('/')
        return p.isNotEmpty() && path.startsWith("$p/")
    }

    internal fun VaultActivity.toastVaultResult(res: org.json.JSONObject, verb: String) {
        val errors = res.optJSONArray("errors")
        val first = if (errors != null && errors.length() > 0) errors.optString(0) else ""
        if (first.isNotBlank()) toast(getString(R.string.vault_verb_failed, verb, first))
        else toast(getString(R.string.vault_verb_done, verb, res.optInt("count", 1)))
    }

    internal fun VaultActivity.downloadToLocal(token: String, e: VaultEntry, rel: String) {
        lifecycleScope.launch {
            val tmpDir = File(cacheDir, "vault_dl").apply { mkdirs() }
            val safe = e.name.replace('/', '_').replace('\\', '_')
            val temp = File(tmpDir, safe)
            showProgress(getString(R.string.vault_download_named, e.name), 0, e.size)
            try {
                withContext(Dispatchers.IO) {
                    client.vaultDownload(token, rel, temp) { done, total ->
                        showProgress(getString(R.string.vault_download_named, e.name), done, if (total > 0) total else e.size)
                    }
                }
                val saved = withContext(Dispatchers.IO) { DownloadSaver.save(this@downloadToLocal, temp, e.name) }
                if (saved == null) {
                    toast(getString(R.string.vault_download_no_dir))
                } else {
                    toast(getString(R.string.saved_to_named, saved.label))
                    openSaved(saved)
                }
            } catch (ex: kotlinx.coroutines.CancellationException) {
                throw ex
            } catch (ex: Exception) {
                toast(getString(R.string.vault_download_failed) + ": " + (ErrorText.reason(applicationContext, ex)))
            } finally {
                temp.delete()
                hideProgress()
            }
        }
    }

    internal fun VaultActivity.openSaved(saved: DownloadSaver.Saved) {
        try {
            val uri = saved.uri ?: FileProvider.getUriForFile(
                this, "$packageName.fileprovider", saved.file!!,
            )
            startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, saved.mime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        } catch (_: Exception) {
            // 打不开也没关系,文件已经在下载目录里
        }
    }

    internal fun VaultActivity.confirmDelete(e: VaultEntry, rel: String) {
        val token = vt ?: return
        sheets.show {
            ConfirmSheet(
                state = ConfirmSheetState(
                    title = getString(R.string.action_delete),
                    subtitle = getString(R.string.vault_delete_one_hint, e.name),
                    confirmLabel = getString(R.string.action_delete),
                    cancelLabel = getString(R.string.action_cancel),
                    destructive = true,
                    onConfirm = {
                        lifecycleScope.launch {
                            try {
                                withContext(Dispatchers.IO) { client.vaultDelete(token, listOf(rel)) }
                                loadList()
                            } catch (ex: kotlinx.coroutines.CancellationException) {
                throw ex
            } catch (ex: Exception) { toast(getString(R.string.vault_failed_generic, ErrorText.reason(applicationContext, ex))) }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun VaultActivity.importPaths(vpaths: List<String>) {
        if (vpaths.isEmpty()) return
        withVaultToken { token -> startVaultImport(token, vpaths) }
    }

    internal fun VaultActivity.startVaultImport(token: String, vpaths: List<String>) {
        lifecycleScope.launch {
            try {
                val resp = withContext(Dispatchers.IO) {
                    client.vaultImportAsync(token, vpaths, vaultPath)
                }
                val taskId = resp.optString("taskId")
                if (taskId.isBlank()) {
                    // 服务端不支持异步(旧版本)时按同步结果提示
                    val count = resp.optInt("count", vpaths.size)
                    val fail = resp.optJSONArray("errors")?.length() ?: 0
                    toast(getString(if (fail > 0) R.string.vault_moved_partial else R.string.vault_moved_all, count))
                    loadList()
                } else {
                    watchVaultTask(token, taskId)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                hideProgress()
                toast(getString(R.string.vault_import_failed, ErrorText.reason(applicationContext, e)))
            }
        }
    }

    internal suspend fun VaultActivity.watchVaultTask(token: String, taskId: String) {
        if (taskId.isBlank()) { hideProgress(); return }
        while (true) {
            val t = try {
                withContext(Dispatchers.IO) { client.vaultTask(token, taskId) }
            } catch (_: Exception) {
                hideProgress()
                return
            }
            val state = t.optString("state")
            val total = t.optLong("totalBytes", 0)
            val done = t.optLong("doneBytes", 0)
            val kind = getString(vaultTaskKindRes(t.optString("kind")))
            val currentName = firstPendingTaskName(t)
            showProgress(
                if (currentName.isBlank()) getString(R.string.vault_task_running, kind) else getString(R.string.vault_task_running_named, kind, currentName),
                done, total,
            )
            if (state == "done" || state == "failed") {
                hideProgress()
                val errs = t.optJSONArray("errors")
                val fail = errs?.length() ?: 0
                toast(
                    when {
                        fail > 0 -> getString(R.string.vault_task_done_partial, kind, fail)
                        else -> getString(R.string.vault_task_done, kind)
                    }
                )
                loadList()
                return
            }
            kotlinx.coroutines.delay(600)
        }
    }

/** 保险箱后台任务的种类文案:move/copy 用各自动词,export 用导出,其余按导入(兼容旧服务端)。 */
internal fun vaultTaskKindRes(kind: String): Int = when (kind) {
    "export" -> R.string.action_export
    "move" -> R.string.vault_move_verb
    "copy" -> R.string.vault_copy_verb
    else -> R.string.action_import
}

    internal fun VaultActivity.firstPendingTaskName(task: org.json.JSONObject): String {
        val items = task.optJSONArray("items") ?: return ""
        for (i in 0 until items.length()) {
            val it = items.optJSONObject(i) ?: continue
            if (!it.optBoolean("done")) return it.optString("name")
        }
        return ""
    }

    internal fun VaultActivity.exportEntry(e: VaultEntry, rel: String) {
        pickLibraryDir { dest ->
            val token = vt ?: return@pickLibraryDir
            lifecycleScope.launch {
                showProgress(getString(R.string.vault_exporting_named, e.name), 0, e.size)
                try {
                    val resp = withContext(Dispatchers.IO) { client.vaultExportAsync(token, listOf(rel), dest) }
                    val id = resp.optString("taskId")
                    if (id.isBlank()) {
                        hideProgress()
                        toast(getString(R.string.vault_exported_to, dest))
                        loadList()
                    } else {
                        watchVaultTask(token, id)
                    }
                } catch (ex: kotlinx.coroutines.CancellationException) {
                throw ex
            } catch (ex: Exception) { hideProgress(); toast(getString(R.string.vault_export_failed, ErrorText.reason(applicationContext, ex))) }
            }
        }
    }

    internal fun VaultActivity.pickLibraryFiles(onPick: (List<String>) -> Unit) =
        pickLibrary(selectDirs = false, onDir = null, onFiles = onPick)

    internal fun VaultActivity.pickLibraryDir(onPick: (String) -> Unit) =
        pickLibrary(selectDirs = true, onDir = onPick, onFiles = null)

    internal fun VaultActivity.pickLibrary(selectDirs: Boolean, onDir: ((String) -> Unit)?, onFiles: ((List<String>) -> Unit)?) {
        sheets.show {
            DirBrowserSheet(
                state = DirBrowserState(
                    title = getString(if (selectDirs) R.string.vault_pick_export_dir else R.string.vault_pick_import_files),
                    primaryLabel = getString(if (selectDirs) R.string.vault_pick_here else R.string.vault_import_selected),
                    cancelLabel = getString(R.string.action_cancel),
                    multiSelect = !selectDirs,
                    pickedNoneHint = if (selectDirs) null else getString(R.string.vault_picked_none_hint),
                    pickedCountText = if (selectDirs) null else ({ n -> getString(R.string.vault_picked_count, n) }),
                    crumbText = { vp ->
                        getString(R.string.vault_location, vp.ifEmpty { getString(R.string.files_root) })
                    },
                    upEntry = { vp ->
                        if (vp.isEmpty()) null
                        else DirEntry(
                            label = getString(R.string.vault_up_one),
                            path = if (vp.count { it == '/' } <= 1) "" else vp.substringBeforeLast('/'),
                        )
                    },
                    // 允许把「当前文件夹」作为一个整体导入(不展开、不带父目录链)
                    currentFolderEntry = if (selectDirs) null else ({ vp ->
                        if (vp.isEmpty()) null
                        else DirEntry(
                            label = getString(
                                R.string.vault_pick_current_folder,
                                vp.substringAfterLast('/').ifBlank { getString(R.string.vault_current_folder) },
                            ),
                            path = vp,
                            isDir = true,
                            pickOnClick = true,
                        )
                    }),
                    loader = { vp ->
                        if (vp.isEmpty()) {
                            val libs = try {
                                withContext(Dispatchers.IO) { client.libs() }
                            } catch (_: Exception) {
                                emptyList()
                            }
                            libs.map { l -> DirEntry(label = l.name, path = "/" + l.id) }
                        } else {
                            val resp = try {
                                withContext(Dispatchers.IO) { client.ls(vp) }
                            } catch (_: Exception) {
                                null
                            }
                            resp?.entries?.map { e ->
                                val child = vp.trimEnd('/') + "/" + e.name
                                DirEntry(
                                    label = e.name,
                                    path = child,
                                    isDir = e.isDir,
                                    // 多选模式:文件点击勾选;目录点击进入、长按整体加入
                                    pickOnClick = !e.isDir,
                                    longPick = e.isDir,
                                )
                            } ?: emptyList()
                        }
                    },
                    onPrimary = { vp, picked ->
                        if (selectDirs) {
                            if (vp.isNotEmpty()) {
                                sheets.dismiss()
                                onDir?.invoke(vp)
                                null
                            } else {
                                getString(R.string.vault_enter_dir_first)
                            }
                        } else {
                            if (picked.isEmpty()) {
                                getString(R.string.vault_pick_required)
                            } else {
                                sheets.dismiss()
                                onFiles?.invoke(picked)
                                null
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun VaultActivity.queryName(uri: Uri): String? = contentResolver.query(uri, null, null, null, null)?.use { c ->
        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (i >= 0 && c.moveToFirst()) c.getString(i) else null
    }

    internal fun VaultActivity.querySize(uri: Uri): Long {
        val fromProvider = contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.SIZE)
            if (i >= 0 && c.moveToFirst()) c.getLong(i) else -1L
        } ?: -1L
        if (fromProvider > 0) return fromProvider
        val fromFd = try {
            contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        } catch (_: Exception) {
            -1L
        }
        return if (fromFd > 0) fromFd else -1L
    }
