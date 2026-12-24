// 保险箱:目录递归搜索 + 重复/损坏文件扫描(由 VaultActivity 拆出的扩展函数)。

@file:Suppress("Unused")

package com.linnaspro.app

import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.ui.errtext.ErrorText
import com.linnaspro.app.ui.vault.VaultItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 当前目录递归搜索:不再只过滤当前层 ui.items,而是让服务端遍历 [vaultPath] 下的全部子目录。
 * 空查询恢复原目录列表;输入防抖 220ms;请求代号丢弃过期响应。
 */
internal fun VaultActivity.searchVaultRecursive(raw: String) {
    val token = vt ?: return
    val gen = ++vaultSearchSeq
    val q = raw.trim()
    if (q.isEmpty()) {
        ui.searching = false
        if (!ui.overview) loadList()
        return
    }
    if (ui.overview) return
    val dir = vaultPath
    ui.searching = true
    lifecycleScope.launch {
        delay(220)
        if (gen != vaultSearchSeq || dir != vaultPath) return@launch
        val entries = try {
            withContext(Dispatchers.IO) { client.vaultFlatSearch(token, dir, q) }
        } catch (e: Exception) {
            if (gen != vaultSearchSeq) return@launch
            ui.searching = false
            toast(getString(R.string.vault_search_failed, ErrorText.reason(applicationContext, e)))
            return@launch
        }
        if (gen != vaultSearchSeq || dir != vaultPath) return@launch
        ui.searching = false
        applySearchRows(token, entries, q)
    }
}

private fun VaultActivity.applySearchRows(token: String, entries: List<VaultEntry>, q: String) {
    vaultEntries.clear()
    val rows = ArrayList<VaultItem>(entries.size)
    for (e in entries) {
        val rel = vaultEntryRel("", e)
        vaultEntries[rel] = e
        val ext = e.name.substringAfterLast('.', "").lowercase()
        val thumb = if (!e.isDir && (ext in FileKinds.VIDEO || ext in FileKinds.IMAGE)) {
            client.vaultThumbUrl(token, rel)
        } else {
            null
        }
        rows += VaultItem(
            rel = rel,
            name = e.name,
            meta = if (e.isDir) rel.substringBeforeLast('/', "") else {
                FileFormat.size(e.size) + if (e.modTime > 0) "  ·  " + FileFormat.date(e.modTime) else ""
            },
            isDir = e.isDir,
            thumbUrl = thumb,
            modTime = e.modTime,
            size = e.size,
        )
    }
    ui.items = rows
    ui.empty = rows.isEmpty()
    ui.hint = if (rows.isEmpty()) getString(R.string.vault_search_none) else getString(R.string.vault_search_result_hint, rows.size)
    validateSelection()
}

/** 打开保险箱体检面板并自动开始/接续对应扫描。 */
internal fun VaultActivity.openVaultScan(mode: Int) {
    val token = vt ?: return
    if (mode != 1 && mode != 2) return
    val gen = ++vaultScanGen
    ui.scanMode = mode
    ui.scanError = ""
    ui.scanRunning = true
    ui.scanDone = false
    ui.scanScanned = 0
    ui.scanTotal = 0
    ui.scanCurrent = ""
    lifecycleScope.launch {
        var startRequested = false
        var startTries = 0
        while (gen == vaultScanGen && ui.scanMode == mode && ui.unlocked) {
            try {
                if (mode == 1) {
                    val st = withContext(Dispatchers.IO) { client.vaultDupStatus(token) }
                    if (gen != vaultScanGen) return@launch
                    ui.scanRunning = st.running
                    ui.scanDone = st.done
                    ui.scanScanned = st.scanned
                    ui.scanTotal = st.total
                    ui.scanCurrent = st.current
                    ui.scanFiles = st.files
                    ui.scanError = st.error
                    ui.dupGroups = st.groups
                    if (!st.running) {
                        if (st.done) return@launch
                        if (!startRequested) {
                            startRequested = true
                            startTries = 0
                            ui.scanRunning = true
                            withContext(Dispatchers.IO) { client.vaultDupScan(token) }
                            delay(250)
                            continue
                        }
                        if (st.error.isNotBlank() || startTries >= 6) {
                            ui.scanError = st.error.ifBlank { getString(R.string.vault_scan_start) }
                            return@launch
                        }
                        startTries++
                        delay(450)
                        continue
                    }
                } else {
                    val st = withContext(Dispatchers.IO) { client.vaultIntegrityStatus(token) }
                    if (gen != vaultScanGen) return@launch
                    ui.scanRunning = st.running
                    ui.scanDone = st.done
                    ui.scanScanned = st.scanned
                    ui.scanTotal = st.total
                    ui.scanCurrent = st.current
                    ui.scanFiles = st.files
                    ui.scanError = st.error
                    ui.damagedFiles = st.damaged
                    if (!st.running) {
                        if (st.done) return@launch
                        if (!startRequested) {
                            startRequested = true
                            startTries = 0
                            ui.scanRunning = true
                            withContext(Dispatchers.IO) { client.vaultIntegrityScan(token) }
                            delay(250)
                            continue
                        }
                        if (st.error.isNotBlank() || startTries >= 6) {
                            ui.scanError = st.error.ifBlank { getString(R.string.vault_scan_start) }
                            return@launch
                        }
                        startTries++
                        delay(450)
                        continue
                    }
                }
            } catch (e: Exception) {
                if (gen != vaultScanGen) return@launch
                ui.scanRunning = false
                ui.scanError = ErrorText.reason(applicationContext, e)
                return@launch
            }
            delay(600)
        }
    }
}

internal fun VaultActivity.closeVaultScan() {
    vaultScanGen++
    ui.scanMode = 0
    ui.scanRunning = false
    ui.scanError = ""
}