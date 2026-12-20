@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.linnaspro.app

import com.linnaspro.app.compose.LinNasAccents
import com.linnaspro.app.ui.loadThumb
import com.linnaspro.app.ui.sheet.ListSheetState
import com.linnaspro.app.ui.sheet.ListSheetRow
import com.linnaspro.app.ui.sheet.ListSheet
import com.linnaspro.app.ui.sheet.InputSheetState
import com.linnaspro.app.ui.sheet.InputSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.SheetHost
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.Haptics
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.linCardBackground
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.EmptyStateCard
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubLoading
import com.linnaspro.app.ui.common.SubNote
import com.linnaspro.app.ui.common.SubSection
import coil.load
import com.linnaspro.app.compose.LinNasTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.linnaspro.app.compose.LinNasType

    internal fun FavColActivity.copyLink(vpath: String) {
        lifecycleScope.launch {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val ticket = withContext(Dispatchers.IO) { runCatching { client.downloadTicketUrl(vpath) }.getOrNull() }
            cm.setPrimaryClip(android.content.ClipData.newPlainText(vpath, ticket ?: client.rawUrl(vpath)))
            toast(getString(if (ticket != null) R.string.copy_link_ticket else R.string.favcol_copied))
        }
    }

    internal fun FavColActivity.openFavoriteItem(item: FavoriteItem) {
        if (item.isDir) {
            openInFilePage(item.vpath)
        } else if (isImage(item.name)) {
            ImageActivity.start(
                this,
                arrayListOf(item.vpath),
                arrayListOf(item.name),
                arrayListOf(client.rawUrl(item.vpath)),
                0,
            )
        } else if (isPlayable(item.name)) {
            startActivity(Intent(this, PlayerActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                putExtra(PlayerActivity.EXTRA_URL, client.rawUrl(item.vpath))
                putExtra(PlayerActivity.EXTRA_TITLE, item.name)
                putExtra(PlayerActivity.EXTRA_VPATH, item.vpath)
                putExtra(PlayerActivity.EXTRA_PLAYLIST, "[]")
                putExtra(PlayerActivity.EXTRA_PLAY_INDEX, -1)
            })
        } else {
            FileDetailActivity.start(this, item.vpath, item.name, 0)
        }
    }

    internal fun FavColActivity.removeFromFolder(f: FavFolder, item: FavoriteItem) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { client.favFolderRemove(f.id, listOf(item.vpath)) }.isSuccess
            }
            if (ok) {
                ui.folderItems = ui.folderItems.filterNot { it.vpath == item.vpath }
                ui.folders = withContext(Dispatchers.IO) {
                    runCatching { client.favFolders() }.getOrDefault(ui.folders)
                }
                toast(getString(R.string.favcol_folder_removed))
            } else {
                toast(getString(R.string.favcol_add_failed))
            }
        }
    }

    internal fun FavColActivity.toast(text: String) {
        Snack.show(text)
    }

    internal fun FavColActivity.openInFilePage(vpath: String) {
        InternalNav.requestOpenVpath(vpath)
        startActivity(
            Intent(this, com.linnaspro.app.MainActivity::class.java)
                .putExtra("open_vpath", vpath)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
    }

    internal fun FavColActivity.openEntry(e: CollectionEntry) {
        val col = ui.openCol ?: return
        when {
            // 文件浏览模式:点目录直接在本页进入下一层(像文件夹),不再弹层。
            e.isDir -> enterColDir(e.vpath)
            isImage(e.name) -> {
                val imgs = col.entries.filter { !it.isDir && isImage(it.name) }
                val vpaths = ArrayList(imgs.map { it.vpath })
                val names = ArrayList(imgs.map { it.name })
                val urls = ArrayList(imgs.map { client.rawUrl(it.vpath) })
                val start = vpaths.indexOf(e.vpath).coerceAtLeast(0)
                ImageActivity.start(this, vpaths, names, urls, start)
            }
            isPlayable(e.name) -> {
                val (pl, idx) = playlistJson(col, e.vpath)
                startActivity(Intent(this, PlayerActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(PlayerActivity.EXTRA_URL, client.rawUrl(e.vpath))
                    putExtra(PlayerActivity.EXTRA_TITLE, e.name)
                    putExtra(PlayerActivity.EXTRA_VPATH, e.vpath)
                    putExtra(PlayerActivity.EXTRA_PLAYLIST, pl)
                    putExtra(PlayerActivity.EXTRA_PLAY_INDEX, idx)
                })
            }
            else -> FileDetailActivity.start(this, e.vpath, e.name, 0)
        }
    }

    internal fun FavColActivity.enterColDir(vpath: String) {
        ui.colPath = vpath
        ui.colDir = emptyList()
        ui.colDirLoading = true
        lifecycleScope.launch {
            val rows = withContext(Dispatchers.IO) {
                val base = vpath.trimEnd('/')
                runCatching {
                    // /api/ls 的条目不带 vpath(只有 name/isDir/size),这里按父目录拼回。
                    client.ls(vpath).entries.map {
                        val vp = it.vpath?.takeIf { p -> p.isNotEmpty() } ?: "$base/${it.name}"
                        CollectionEntry(vp, it.name, it.isDir, 0)
                    }
                }.getOrDefault(emptyList())
            }
            ui.colDirLoading = false
            ui.colDir = rows
        }
    }

    internal fun FavColActivity.playCollection(col: Collection) {
        val first = collectionPlayables(col).firstOrNull() ?: return
        val (pl, idx) = playlistJson(col, first.vpath)
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(PlayerActivity.EXTRA_URL, client.rawUrl(first.vpath))
            putExtra(PlayerActivity.EXTRA_TITLE, first.name)
            putExtra(PlayerActivity.EXTRA_VPATH, first.vpath)
            putExtra(PlayerActivity.EXTRA_PLAYLIST, pl)
            putExtra(PlayerActivity.EXTRA_PLAY_INDEX, idx)
        })
    }

    internal fun FavColActivity.collectionPlayables(col: Collection): List<CollectionEntry> =
        com.linnaspro.app.ui.favcol.collectionPlayables(col.entries, ui.colMedia, ::isPlayable)

    internal fun FavColActivity.playlistJson(col: Collection, currentVpath: String): Pair<String, Int> {
        val items = collectionPlayables(col)
        val idx = com.linnaspro.app.ui.favcol.collectionPlayIndex(items, currentVpath)
        if (idx < 0) return "[]" to -1
        val sb = StringBuilder("[")
        items.forEachIndexed { i, e ->
            if (i > 0) sb.append(',')
            sb.append("{\"name\":\"").append(jsonEscape(e.name))
                .append("\",\"vpath\":\"").append(jsonEscape(e.vpath)).append("\"}")
        }
        sb.append(']')
        return sb.toString() to idx
    }

    internal fun FavColActivity.jsonEscape(v: String): String =
        v.replace("\\", "\\\\").replace("\"", "\\\"")

    internal fun FavColActivity.openCollection(col: Collection) {
        ui.openCol = col
        ui.colPath = null
        ui.colMedia = emptyList()
        ui.colMediaLoading = true
        // 合集里放的常常是文件夹,光看条目会像「没有内容」:把里面的媒体按类型展开出来,
        // 打开合集就能直接看到/播放;文件夹仍可继续下钻。
        lifecycleScope.launch {
            val media = withContext(Dispatchers.IO) {
                runCatching {
                    val out = LinkedHashMap<String, Entry>()
                    listOf("video", "image", "audio").forEach { kind ->
                        client.collectionMedia(col.id, kind, 0, 300).forEach { e ->
                            e.vpath?.let { out[it] = e }
                        }
                    }
                    out.values.toList()
                }.getOrDefault(emptyList())
            }
            if (ui.openCol?.id == col.id) {
                ui.colMedia = media
                ui.colMediaLoading = false
            }
        }
    }

    internal fun FavColActivity.openFavorite(ref: FavoritesStore.Ref) {
        // 点内容即开始播放/查看:目录 → 页内浏览,图片 → 查看器,音视频 → 播放器,其它 → 详情页。
        openFavoriteItem(FavoriteItem(ref.vpath, ref.name, ref.isDir))
    }

    internal fun FavColActivity.newCollectionDialog() {
        sheets.show {
            InputSheet(
                InputSheetState(
                    title = getString(R.string.favcol_new),
                    hint = getString(R.string.favcol_name_hint),
                    confirmLabel = getString(R.string.action_confirm),
                    cancelLabel = getString(R.string.action_cancel),
                    onConfirm = { name ->
                        sheets.dismiss()
                        lifecycleScope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                runCatching { client.collectionCreate(name) }.isSuccess
                            }
                            if (ok) {
                                load()
                            } else {
                                Snack.show(getString(R.string.favcol_create_failed))
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }
