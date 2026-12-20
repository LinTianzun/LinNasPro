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
    internal fun VaultActivity.openEntry(e: VaultEntry, rel: String) {
        val token = vt ?: return
        val ext = e.name.substringAfterLast('.', "").lowercase()
        val url = client.vaultRawUrl(token, rel)
        // 最近访问落库是 Room 写入,放协程里做,不阻塞点击后的跳转。
        lifecycleScope.launch {
            FavoritesStore.touchRecent(
                this@openEntry,
                FavoritesStore.Ref(rel, e.name, false),
                vault = true,
            )
        }
        when {
            ext in FileKinds.IMAGE -> ImageActivity.start(
                this,
                arrayListOf(rel),
                arrayListOf(e.name),
                arrayListOf(url),
                0,
                secure = true,
            )
            ext in FileKinds.VIDEO -> startVaultPlayer(e, rel)
            ext in FileKinds.AUDIO ->
                startActivity(Intent(this, PlayerActivity::class.java).apply {
                    putExtra(PlayerActivity.EXTRA_URL, url)
                    putExtra(PlayerActivity.EXTRA_TITLE, e.name)
                    putExtra(PlayerActivity.EXTRA_VPATH, vaultKeyOf(rel))
                })
            else -> showVaultInfo(token, e, rel)
        }
    }

    internal fun VaultActivity.startSeriesPlayer(rel: String) {
        val token = vt ?: return
        // 递归列目录组队列(≤5 层,只有媒体文件):在协程里拉目录,失败自动降级为根条目。
        lifecycleScope.launch {
            val queue = this@startSeriesPlayer.seriesQueueDeep(token)
            val idx = queue.indexOfFirst { it.first == rel }.coerceAtLeast(0)
            val target = queue.getOrNull(idx) ?: (rel to (this@startSeriesPlayer.ui.seriesItems.firstOrNull { it.item.rel == rel }?.item?.name ?: rel))
            val playlist = queue.joinToString(",", prefix = "[", postfix = "]") { (r, name) ->
                "{\"name\":\"" + this@startSeriesPlayer.jsonEsc(name) + "\",\"vpath\":\"" + this@startSeriesPlayer.jsonEsc(this@startSeriesPlayer.vaultKeyOf(r)) + "\"}"
            }
            startActivity(Intent(this@startSeriesPlayer, PlayerActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(PlayerActivity.EXTRA_URL, this@startSeriesPlayer.client.vaultRawUrl(token, target.first))
                putExtra(PlayerActivity.EXTRA_TITLE, target.second)
                putExtra(PlayerActivity.EXTRA_VPATH, this@startSeriesPlayer.vaultKeyOf(target.first))
                putExtra(PlayerActivity.EXTRA_PLAYLIST, playlist)
                putExtra(PlayerActivity.EXTRA_PLAY_INDEX, idx)
            })
        }
    }

    internal fun VaultActivity.openSeriesImages(rel: String) {
        val token = vt ?: return
        val imgs = ui.seriesItems.map { it.item }
            .filter { !it.isDir && it.name.substringAfterLast('.', "").lowercase() in FileKinds.IMAGE }
            .ifEmpty { return }
        val rels = imgs.map { it.rel }
        val idx = rels.indexOf(rel).coerceAtLeast(0)
        ImageActivity.start(
            this,
            ArrayList(rels),
            ArrayList(imgs.map { it.name }),
            ArrayList(rels.map { client.vaultRawUrl(token, it) }),
            idx,
            secure = true,
        )
    }

    internal fun VaultActivity.vaultKeyOf(rel: String): String = VAULT_PREFIX + rel

    /** 保险箱视频进播放页:同目录视频组成选集列表(URL 由播放页按 `vault:` 键现拼)。 */

    internal fun VaultActivity.startVaultPlayer(e: VaultEntry, rel: String) {
        val token = vt ?: return
        val dir = rel.substringBeforeLast('/', "")
        val siblings: List<Pair<String, VaultEntry>> = vaultEntries.entries
            .filter { (r, v) ->
                !v.isDir && r.substringBeforeLast('/', "") == dir &&
                    v.name.substringAfterLast('.', "").lowercase() in FileKinds.VIDEO
            }
            .sortedBy { it.value.name.lowercase() }
            .map { it.key to it.value }
            .ifEmpty { listOf(rel to e) }
        val index = siblings.indexOfFirst { it.first == rel }.coerceAtLeast(0)
        val playlist = siblings.joinToString(",", prefix = "[", postfix = "]") { (r, v) ->
            "{\"name\":\"" + jsonEsc(v.name) + "\",\"vpath\":\"" + jsonEsc(vaultKeyOf(r)) + "\"}"
        }
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(PlayerActivity.EXTRA_URL, client.vaultRawUrl(token, rel))
            putExtra(PlayerActivity.EXTRA_TITLE, e.name)
            putExtra(PlayerActivity.EXTRA_VPATH, vaultKeyOf(rel))
            putExtra(PlayerActivity.EXTRA_PLAYLIST, playlist)
            putExtra(PlayerActivity.EXTRA_PLAY_INDEX, index)
        })
    }

    internal fun VaultActivity.jsonEsc(s: String): String =
        s.replace("\\", "\\\\").replace("\"", "\\\"")

    internal fun VaultActivity.showVaultFavorites() {
        if (vt == null) { toast(getString(R.string.vault_please_unlock)); return }
        // 收藏 / 最近是 Room 查询,统一进协程(此前主线程 runBlocking)。
        lifecycleScope.launch {
            val favs = FavoritesStore.favorites(this@showVaultFavorites, vault = true)
            val recents = FavoritesStore.recents(this@showVaultFavorites, vault = true)
            if (favs.isEmpty() && recents.isEmpty()) {
                toast(getString(R.string.vault_no_favorites))
                return@launch
            }
            fun openRef(r: FavoritesStore.Ref) {
                if (r.vpath.isBlank()) return
                sheets.dismiss()
                lifecycleScope.launch {
                    FavoritesStore.touchRecent(this@showVaultFavorites, r, vault = true)
                }
                if (r.isDir) {
                    vaultPath = r.vpath
                    loadList()
                } else {
                    openEntry(VaultEntry(r.name, 0L, 0L, false, r.vpath), r.vpath)
                }
            }
            val sections = mutableListOf<ListSheetSection>()
            val rows = mutableListOf<ListSheetRow>()
            if (favs.isNotEmpty()) {
                sections += ListSheetSection(getString(R.string.action_favorite))
                favs.forEach { r ->
                    rows += ListSheetRow(r.name, iconRes = R.drawable.ic_star, onClick = { openRef(r) })
                }
            }
            if (recents.isNotEmpty()) {
                sections += ListSheetSection(getString(R.string.vault_recent))
                recents.forEach { r ->
                    rows += ListSheetRow(r.name, iconRes = R.drawable.ic_history, onClick = { openRef(r) })
                }
            }
            val clearable = recents.isNotEmpty()
            sheets.show {
                ListSheet(
                    state = ListSheetState(
                        title = getString(R.string.vault_favorites_title),
                        subtitle = getString(R.string.vault_favorites_hint),
                        sections = sections,
                        rows = rows,
                        closeLabel = getString(R.string.action_close),
                        clearLabel = if (clearable) getString(R.string.vault_clear_recent) else null,
                        onClear = if (clearable) {
                            {
                                lifecycleScope.launch {
                                    FavoritesStore.clearRecents(this@showVaultFavorites, vault = true)
                                    toast(getString(R.string.vault_recent_cleared))
                                }
                            }
                        } else {
                            null
                        },
                    ),
                    onDismiss = { sheets.dismiss() },
                )
            }
        }
    }

    internal fun VaultActivity.showEntryMenu(e: VaultEntry, rel: String) {
        val token = vt ?: return
        // 收藏状态是 Room 查询,先取再构建菜单(此前主线程 runBlocking)。
        lifecycleScope.launch {
            val fav = FavoritesStore.isFavorite(this@showEntryMenu, rel, vault = true)
            val items = mutableListOf<ActionItem>()
            if (!e.isDir) {
                items += ActionItem(getString(R.string.action_view), iconRes = R.drawable.ic_file) { openEntry(e, rel) }
                items += ActionItem(getString(R.string.action_download), iconRes = R.drawable.ic_download) { downloadToLocal(token, e, rel) }
            }
            items += ActionItem(
                getString(if (fav) R.string.action_unfavorite else R.string.action_favorite),
                iconRes = R.drawable.ic_star,
            ) {
                lifecycleScope.launch {
                    val now = FavoritesStore.toggleFavorite(
                        this@showEntryMenu,
                        FavoritesStore.Ref(rel, e.name, e.isDir),
                        vault = true,
                    )
                    toast(getString(if (now) R.string.vault_favorite_added else R.string.vault_favorite_removed))
                }
            }
            items += ActionItem(getString(R.string.vault_zip_download), iconRes = R.drawable.ic_download) { zipEntry(token, e, rel) }
            items += ActionItem(getString(R.string.action_rename), iconRes = R.drawable.ic_file) { renameEntry(token, e, rel) }
            items += ActionItem(getString(R.string.vault_move_to), iconRes = R.drawable.ic_folder) {
                showVaultDirPicker(token, listOf(rel), move = true)
            }
            items += ActionItem(getString(R.string.vault_copy_to), iconRes = R.drawable.ic_folder) {
                showVaultDirPicker(token, listOf(rel), move = false)
            }
            items += ActionItem(getString(R.string.vault_more_info), iconRes = R.drawable.ic_info) { showVaultInfo(token, e, rel) }
            if (!e.isDir) {
                items += ActionItem(getString(R.string.vault_export_to_library), iconRes = R.drawable.ic_upload) { exportEntry(e, rel) }
            }
            items += ActionItem(getString(R.string.action_delete), destructive = true, iconRes = R.drawable.ic_trash_bin) {
                confirmDelete(e, rel)
            }
            sheets.show {
                ActionSheet(
                    state = ActionSheetState(title = e.name, items = items),
                    onDismiss = { sheets.dismiss() },
                )
            }
        }
    }

    internal fun VaultActivity.showVaultInfo(token: String, e: VaultEntry, rel: String) {
        lifecycleScope.launch {
            val info = try {
                withContext(Dispatchers.IO) { client.vaultInfo(token, rel) }
            } catch (ex: Exception) {
                toast(getString(R.string.vault_info_failed, ErrorText.reason(applicationContext, ex)))
                return@launch
            }
            val name = info.optString("name").ifBlank { e.name }
            val isDir = info.optBoolean("isDir", e.isDir)
            val modTime = info.optLong("modTime", e.modTime)
            val rows = mutableListOf<InfoRow>()
            rows += InfoRow(getString(R.string.label_name), name)
            rows += InfoRow(getString(R.string.label_path), info.optString("path").ifBlank { rel }, mono = true)
            rows += InfoRow(
                getString(R.string.label_type),
                if (isDir) {
                    getString(R.string.files_folder)
                } else {
                    info.optString("kind").ifBlank {
                        e.name.substringAfterLast('.', "").ifBlank { getString(R.string.label_file) }
                    }
                },
            )
            if (!isDir) rows += InfoRow(getString(R.string.label_size), FileFormat.size(info.optLong("size", e.size)))
            if (modTime > 0) rows += InfoRow(getString(R.string.label_modified), FileFormat.date(modTime))
            if (isDir) rows += InfoRow(getString(R.string.label_contains), getString(R.string.vault_file_count, info.optInt("fileCount", 0)))
            rows += InfoRow(
                getString(R.string.label_storage),
                getString(if (info.optBoolean("encrypted")) R.string.vault_encrypted else R.string.vault_legacy_plain),
            )
            sheets.show {
                InfoSheet(
                    state = InfoSheetState(
                        title = name,
                        subtitle = getString(if (isDir) R.string.vault_folder_details else R.string.vault_file_details),
                        sections = listOf(InfoSection(getString(R.string.label_file), rows)),
                        closeLabel = getString(R.string.action_close),
                    ),
                    onDismiss = { sheets.dismiss() },
                )
            }
        }
    }
