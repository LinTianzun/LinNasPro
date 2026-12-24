package com.linnaspro.app.ui.favcol

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.Collection
import com.linnaspro.app.Entry
import com.linnaspro.app.FavColActivity
import com.linnaspro.app.HeaderPill
import com.linnaspro.app.Haptics
import com.linnaspro.app.Library
import com.linnaspro.app.R
import com.linnaspro.app.Thumb
import com.linnaspro.app.collectionUpdate
import com.linnaspro.app.libs
import com.linnaspro.app.ls
import com.linnaspro.app.mkdir
import com.linnaspro.app.thumbUrl
import com.linnaspro.app.upload
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.isImage
import com.linnaspro.app.toast
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.EmptyStateCard
import com.linnaspro.app.ui.common.SubLoading
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 合集所属库 Id:取第一个条目 vpath 的 `/libN` 段;没有条目时用第一个库。 */
internal fun libIdOfCollection(col: Collection, fallback: List<Library>): String {
    val fromEntry = col.entries.asSequence()
        .map { it.vpath.trim('/') }
        .map { it.substringBefore('/') }
        .firstOrNull { it.startsWith("lib") }
    return fromEntry ?: fallback.firstOrNull()?.id ?: ""
}

/** 打开封面选择面板(浏览存储库选图 + 从手机上传)。 */
internal fun FavColActivity.openCoverPicker(col: Collection) {
    ui.coverCol = col
    ui.coverPath = ""
    ui.coverEntries = emptyList()
}

/** 加载封面选择面板里的某个目录(仅保留目录与图片)。 */
internal fun FavColActivity.loadCoverDir(vpath: String) {
    ui.coverPath = vpath
    ui.coverLoading = true
    lifecycleScope.launch {
        val res = withContext(Dispatchers.IO) { runCatching { repo.ls(vpath).entries } }
        if (ui.coverPath != vpath) return@launch
        val entries = res.getOrElse {
            ui.coverEntries = emptyList()
            ui.coverLoading = false
            toast(getString(R.string.media_c_load_failed))
            return@launch
        }
        val dirs = entries.filter { it.isDir }.sortedBy { it.name.lowercase() }
        val images = entries.filter { !it.isDir && isImage(it.name) }.sortedBy { it.name.lowercase() }
        ui.coverEntries = dirs + images
        ui.coverLoading = false
    }
}

/** 用存储库里的图片 vpath 作为封面。 */
internal fun FavColActivity.setCollectionCover(col: Collection, vpath: String) {
    val previous = col
    ui.coverCol = null
    lifecycleScope.launch {
        val result = withContext(Dispatchers.IO) {
            runCatching { client.collectionUpdate(col.id, cover = vpath) }
        }
        result.onSuccess { updated ->
            if (ui.openCol?.id == col.id) ui.openCol = updated
            load(keepOpen = if (ui.openCol?.id == col.id) col.id else null)
            toast(getString(R.string.favcol_cover_set))
        }.onFailure {
            toast(getString(R.string.favcol_cover_failed))
            // 失败回滚:保持集合引用一致(仅当当前打开的是这个合集)。
            if (ui.openCol?.id == previous.id) ui.openCol = previous
        }
    }
}

/** 清除封面(cover 传空串)。 */
internal fun FavColActivity.clearCollectionCover(col: Collection) {
    lifecycleScope.launch {
        val result = withContext(Dispatchers.IO) {
            runCatching { client.collectionUpdate(col.id, cover = "") }
        }
        result.onSuccess { updated ->
            if (ui.openCol?.id == col.id) ui.openCol = updated
            load(keepOpen = if (ui.openCol?.id == col.id) col.id else null)
            toast(getString(R.string.favcol_cover_cleared))
        }.onFailure { toast(getString(R.string.favcol_cover_failed)) }
    }
}

/**
 * 从手机相册/文件选择器选中的图片上传为该合集封面:
 * 先上传到 `/<libId>/合集封面/<集合名>_<时间戳>.<ext>`,再用返回的 vpath 调 collectionUpdate。
 */
internal fun FavColActivity.uploadCoverFromUri(col: Collection, uri: Uri) {
    ui.coverUploading = true
    lifecycleScope.launch {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val displayName = displayNameOf(uri) ?: "cover.jpg"
                val ext = displayName.substringAfterLast('.', "jpg").lowercase().ifBlank { "jpg" }
                val safeName = col.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "cover" }
                val fileName = "${safeName}_${System.currentTimeMillis()}.$ext"
                val libId = libIdOfCollection(col, ui.coverLibs)
                if (libId.isBlank()) error("no library")
                val dir = "/$libId/$FAVCOL_COVER_DIR"
                runCatching { repo.mkdir(dir) }
                val afd = contentResolver.openAssetFileDescriptor(uri, "r")
                val size = afd?.length ?: -1L
                afd?.close()
                val vpath = if (size > 0) {
                    client.upload(
                        { contentResolver.openInputStream(uri) ?: error("open uri") },
                        size,
                        fileName,
                        dir,
                    )
                } else {
                    val tmp = File(cacheDir, "cover_upload_${System.currentTimeMillis()}.$ext")
                    contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { output -> input.copyTo(output) }
                    } ?: error("open uri")
                    val uploaded = client.upload(tmp, dir)
                    tmp.delete()
                    uploaded
                }
                client.collectionUpdate(col.id, cover = vpath)
            }
        }
        ui.coverUploading = false
        result.onSuccess { updated ->
            ui.coverCol = null
            if (ui.openCol?.id == col.id) ui.openCol = updated
            load(keepOpen = if (ui.openCol?.id == col.id) col.id else null)
            toast(getString(R.string.favcol_cover_uploaded))
        }.onFailure { toast(getString(R.string.favcol_cover_failed)) }
    }
}

private fun FavColActivity.displayNameOf(uri: Uri): String? = runCatching {
    contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
}.getOrNull()

@Composable
internal fun FavColActivity.CoverPickerPanel(col: Collection) {
    val lin = LocalLinNasColors.current
    val activity = this
    val view = LocalView.current
    val uploadLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri -> if (uri != null) activity.uploadCoverFromUri(col, uri) }

    LaunchedEffect(col.id) {
        if (ui.coverLibs.isEmpty()) {
            val res = withContext(Dispatchers.IO) { runCatching { client.libs() } }
            val libs = res.getOrNull()
            if (libs == null) {
                toast(getString(R.string.media_c_load_failed))
            } else {
                ui.coverLibs = libs
            }
        }
        if (ui.coverPath.isBlank()) {
            val id = libIdOfCollection(col, ui.coverLibs)
            if (id.isNotBlank()) loadCoverDir("/$id")
        }
    }

    val root = "/" + libIdOfCollection(col, ui.coverLibs)
    val canGoUp = ui.coverPath.isNotBlank() && ui.coverPath != root && ui.coverPath.trimEnd('/').count { it == '/' } > root.trimEnd('/').count { it == '/' }

    Column(Modifier.fillMaxSize().background(lin.ink)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.favcol_cover_pick_title),
                style = LinNasType.title,
                color = lin.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            HeaderPill(stringResource(R.string.favcol_action_upload_cover)) {
                uploadLauncher.launch("image/*")
            }
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.action_cancel),
                style = LinNasType.caption,
                color = lin.textDim,
                modifier = Modifier.clickable {
                    Haptics.tap(view)
                    ui.coverCol = null
                },
            )
        }

        if (ui.coverUploading) {
            Text(
                stringResource(R.string.favcol_cover_uploading),
                style = LinNasType.caption,
                color = lin.primary,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
            )
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (canGoUp) {
                HeaderPill(stringResource(R.string.favcol_cover_up)) {
                    val parent = ui.coverPath.trimEnd('/').substringBeforeLast('/').ifBlank { root }
                    loadCoverDir(parent)
                }
                Spacer(Modifier.width(8.dp))
            }
            Text(
                ui.coverPath.ifBlank { root },
                style = LinNasType.overline,
                color = lin.textDim,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }

        Text(
            stringResource(R.string.favcol_cover_choose_hint),
            style = LinNasType.overline,
            color = lin.textDim,
            modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 4.dp),
        )

        when {
            ui.coverLoading -> Box(Modifier.fillMaxSize()) { SubLoading() }
            ui.coverEntries.isEmpty() -> EmptyStateCard(
                EmptyKind.Files,
                stringResource(R.string.favcol_cover_pick_none),
                "",
            )
            else -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(ui.coverEntries, key = { "cv:" + (it.vpath ?: it.name) }) { e ->
                    CoverPickRow(e) {
                        val vp = e.vpath
                        if (e.isDir) {
                            if (vp != null) loadCoverDir(vp)
                        } else if (vp != null) {
                            activity.setCollectionCover(col, vp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FavColActivity.CoverPickRow(e: Entry, onClick: () -> Unit) {
    val lin = LocalLinNasColors.current
    val view = LocalView.current
    val interaction = rememberPressSource()
    Row(
        Modifier.fillMaxWidth()
            .linPressScale(interaction, pressedScale = 0.985f, pressedAlpha = 0.9f)
            .clip(RoundedCornerShape(12.dp))
            .background(lin.surface)
            .border(1.dp, lin.outline.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
            .clickable(interactionSource = interaction, indication = null) {
                Haptics.tap(view)
                onClick()
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val vp = e.vpath
        if (!e.isDir && vp != null) {
            Thumb(repo.thumbUrl(vp), Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)))
        } else {
            Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(lin.surfaceHigh),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_folder), null,
                    tint = lin.primary, modifier = Modifier.size(22.dp),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            e.name,
            style = LinNasType.bodySmall,
            color = lin.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}
