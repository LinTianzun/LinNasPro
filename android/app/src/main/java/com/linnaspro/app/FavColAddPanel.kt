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

    @Composable
    internal fun FavColActivity.AddContentPanel(col: Collection) {
        val lin = LocalLinNasColors.current
        androidx.compose.runtime.LaunchedEffect(Unit) {
            if (ui.addLibs.isEmpty()) loadAddLibs()
        }
        Column(Modifier.fillMaxSize()) {
            if (ui.addLoading) {
                SubLoading()
                return@Column
            }
            androidx.compose.foundation.lazy.LazyRow(
                Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(ui.addLibs, key = { it.id }) { lib ->
                    val on = lib.id == ui.addLibId
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(if (on) lin.primary else lin.surfaceHigh)
                            .clickable {
                                if (!on) {
                                    ui.addLibId = lib.id
                                    ui.addPicked = emptySet()
                                    loadAddDir("/${lib.id}")
                                }
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(
                            lib.name,
                            fontSize = 12.sp,
                            color = if (on) lin.onPrimary else lin.textDim,
                            fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val atRoot = ui.addPath.trimEnd('/') == "/${ui.addLibId}"
                if (!atRoot) {
                    Box(
                        Modifier.size(28.dp).clip(RoundedCornerShape(9.dp))
                            .background(lin.surfaceHigh)
                            .clickable { loadAddDir(ui.addPath.substringBeforeLast('/').ifBlank { "/${ui.addLibId}" }) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_back), null,
                            tint = lin.textDim, modifier = Modifier.size(14.dp),
                        )
                    }
                }
                Text(
                    ui.addPath.substringAfter('/').ifBlank { "/" },
                    fontSize = LinNasType.CAPTION.sp, color = lin.textDim,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = if (atRoot) 0.dp else 8.dp),
                )
                Text(
                    stringResource(R.string.favcol_picked, ui.addPicked.size),
                    fontSize = LinNasType.CAPTION.sp, color = lin.primary,
                )
            }
            if (ui.addEntries.isEmpty()) {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    SubNote(stringResource(R.string.favcol_pick_none))
                }
            } else {
                LazyColumn(
                    Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(ui.addEntries, key = { it.name + it.isDir }) { e ->
                        val vp = addVpathOf(e)
                        val picked = ui.addPicked.contains(vp)
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(lin.surfaceHigh.copy(alpha = if (picked) 0.9f else 0.5f))
                                .clickable {
                                    if (e.isDir) {
                                        loadAddDir(vp)
                                    } else {
                                        ui.addPicked = if (picked) ui.addPicked - vp else ui.addPicked + vp
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painterResource(if (e.isDir) R.drawable.ic_folder else R.drawable.ic_file),
                                null,
                                tint = if (e.isDir) lin.primary else lin.textDim,
                                modifier = Modifier.size(17.dp),
                            )
                            Text(
                                e.name,
                                fontSize = 13.sp, color = lin.text,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(start = 10.dp),
                            )
                            if (!e.isDir) {
                                Box(
                                    Modifier.size(18.dp).clip(RoundedCornerShape(999.dp))
                                        .background(if (picked) lin.primary else lin.surfaceHigh)
                                        .border(
                                            1.dp,
                                            if (picked) lin.primary else lin.outline.copy(alpha = 0.6f),
                                            RoundedCornerShape(999.dp),
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (picked) {
                                        Text(
                                            "✓", fontSize = 11.sp, color = lin.onPrimary,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                }
                            } else {
                                Icon(
                                    painterResource(R.drawable.ic_chevron), null,
                                    tint = lin.textDim.copy(alpha = 0.7f),
                                    modifier = Modifier.size(14.dp),
                                )
                            }
                        }
                    }
                }
            }
            val view = LocalView.current
            Box(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (ui.addPicked.isEmpty()) lin.surfaceHigh else lin.primary,
                    )
                    .clickable(enabled = ui.addPicked.isNotEmpty()) {
                        Haptics.tap(view)
                        confirmAdd(col)
                    }
                    .padding(vertical = 13.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.favcol_add_count, ui.addPicked.size),
                    fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Medium,
                    color = if (ui.addPicked.isEmpty()) lin.textDim else lin.onPrimary,
                )
            }
        }
    }

    internal fun FavColActivity.loadAddLibs() {
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { client.libs() } }
            val libs = res.getOrElse {
                ui.addLibs = emptyList()
                Snack.show(getString(R.string.media_c_load_failed))
                return@launch
            }
            ui.addLibs = libs
            val first = libs.firstOrNull() ?: return@launch
            ui.addLibId = first.id
            loadAddDir("/${first.id}")
        }
    }

    internal fun FavColActivity.loadAddDir(vpath: String) {
        ui.addPath = vpath
        ui.addLoading = true
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { client.ls(vpath).entries } }
            if (ui.addPath != vpath) return@launch
            val entries = res.getOrElse {
                ui.addEntries = emptyList()
                ui.addLoading = false
                Snack.show(getString(R.string.media_c_load_failed))
                return@launch
            }.sortedWith(compareByDescending<Entry> { it.isDir }.thenBy { it.name.lowercase() })
            ui.addEntries = entries
            ui.addLoading = false
        }
    }

    internal fun FavColActivity.addVpathOf(e: Entry): String {
        val base = ui.addPath.trimEnd('/')
        return if (base.isEmpty()) "/${ui.addLibId}/${e.name}" else "$base/${e.name}"
    }

    internal fun FavColActivity.confirmAdd(col: Collection) {
        val picked = ui.addPicked.toList()
        if (picked.isEmpty()) return
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { client.collectionAddEntries(col.id, picked) }.isSuccess
            }
            if (ok) {
                ui.addPicked = emptySet()
                ui.adding = false
                ui.loading = false
                load(keepOpen = col.id)
                toast(getString(R.string.favcol_add_done, picked.size))
            } else {
                toast(getString(R.string.favcol_add_failed))
            }
        }
    }
