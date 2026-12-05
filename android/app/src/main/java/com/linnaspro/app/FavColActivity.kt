package com.linnaspro.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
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
import com.linnaspro.app.compose.LinNasTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「合集与收藏」二级页(1.9.76 反馈:文件页入口点了应是具体界面,顶部两栏切换):
 *  - 顶栏:标题 + 「N 个合集 · M 个收藏」副标题 + 右上「新建」;
 *  - Segment 两栏:合集 / 我的收藏;
 *  - 合集页:渐变图标砖卡(名称 + 条数 · 更新时间 + chevron),点击进 CollectionsActivity 详情;
 *  - 收藏页:星形色块行(名称 + 库路径),点击进文件详情。
 */
class FavColActivity : androidx.appcompat.app.AppCompatActivity() {

    enum class Tab { Collections, Favorites }

    private class UiState {
        var loading by mutableStateOf(true)
        var tab by mutableStateOf(Tab.Collections)
        var collections by mutableStateOf<List<Collection>>(emptyList())
        var favorites by mutableStateOf<List<FavoritesStore.Ref>>(emptyList())
        var error by mutableStateOf<String?>(null)
    }

    private val ui = UiState()
    private val client = LinNasProClient()

    override fun onCreate(savedInstanceState: Bundle?) {
        Prefs.init(applicationContext)
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        setContent {
            LinNasTheme { FavColScreen() }
        }
        load()
    }

    private fun load() {
        ui.loading = true
        ui.error = null
        lifecycleScope.launch {
            val cols = withContext(Dispatchers.IO) {
                runCatching { client.collectionsList() }.getOrDefault(emptyList())
            }
            val favs = FavoritesStore.favorites(this@FavColActivity)
            ui.collections = cols
            ui.favorites = favs
            ui.loading = false
        }
    }

    @Composable
    private fun FavColScreen() {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        Column(
            Modifier.fillMaxSize()
                .background(lin.surface)
        ) {
            // 顶栏
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(lin.primary.copy(alpha = 0.12f))
                        .clickable {
                            Haptics.tap(view)
                            finish()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_back), null,
                        tint = lin.primary, modifier = Modifier.size(17.dp),
                    )
                }
                Column(Modifier.weight(1f).padding(start = 11.dp)) {
                    Text(
                        stringResource(R.string.favcol_title),
                        fontSize = 19.sp, fontWeight = FontWeight.Bold, color = lin.text,
                    )
                    Text(
                        stringResource(
                            R.string.favcol_sub,
                            ui.collections.size, ui.favorites.size,
                        ),
                        fontSize = 11.5.sp, color = lin.textDim,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(lin.primary.copy(alpha = 0.14f))
                        .clickable {
                            Haptics.tap(view)
                            newCollectionDialog()
                        }
                        .padding(horizontal = 13.dp, vertical = 7.dp),
                ) {
                    Text(
                        stringResource(R.string.favcol_new),
                        fontSize = 12.sp, fontWeight = FontWeight.Medium, color = lin.primary,
                    )
                }
            }
            // 两栏 Segment
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(lin.surfaceHigh),
            ) {
                Tab.entries.forEach { t ->
                    val selected = ui.tab == t
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) lin.primary else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable {
                                if (ui.tab != t) {
                                    Haptics.selection(view)
                                    ui.tab = t
                                }
                            }
                            .padding(vertical = 9.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(if (t == Tab.Collections) R.string.favcol_tab_collections else R.string.favcol_tab_favorites),
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) lin.onPrimary else lin.textDim,
                        )
                    }
                }
            }
            // 内容
            Box(Modifier.fillMaxSize().padding(top = 10.dp)) {
                when {
                    ui.loading -> SubLoading()
                    ui.error != null -> EmptyStateCard(
                        EmptyKind.Generic,
                        stringResource(R.string.read_failed_title),
                        ui.error ?: "",
                    )
                    ui.tab == Tab.Collections && ui.collections.isEmpty() -> EmptyStateCard(
                        EmptyKind.Media,
                        stringResource(R.string.collections_empty_title),
                        stringResource(R.string.collections_empty_hint),
                        actionLabel = stringResource(R.string.favcol_new),
                        onAction = { newCollectionDialog() },
                    )
                    ui.tab == Tab.Collections -> LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(ui.collections, key = { it.id }) { col ->
                            CollectionRow(col) { openCollection(col) }
                        }
                    }
                    ui.favorites.isEmpty() -> EmptyStateCard(
                        EmptyKind.Files,
                        stringResource(R.string.favorites_empty_title),
                        stringResource(R.string.favorites_empty_hint),
                    )
                    else -> LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        items(ui.favorites, key = { it.vpath }) { ref ->
                            FavoriteRow(ref) { openFavorite(ref) }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun CollectionRow(col: Collection, onClick: () -> Unit) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        val interaction = rememberPressSource()
        Row(
            Modifier.fillMaxWidth()
                .linPressScale(interaction, pressedScale = 0.985f, pressedAlpha = 0.9f)
                .clip(RoundedCornerShape(14.dp))
                .background(linCardBackground(raised = true))
                .border(1.dp, lin.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .clickable(interactionSource = interaction, indication = null) {
                    Haptics.tap(view)
                    onClick()
                }
                .padding(horizontal = 13.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(11.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(lin.primary, lin.primary.copy(alpha = 0.55f)),
                        ),
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_grid), null, tint = lin.onPrimary, modifier = Modifier.size(17.dp))
            }
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text(
                    col.name, fontSize = 13.5.sp, fontWeight = FontWeight.Medium,
                    color = lin.text, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(
                        R.string.favcol_col_meta,
                        col.entries.size,
                        java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault())
                            .format(java.util.Date(col.updatedAt)),
                    ),
                    fontSize = 11.sp, color = lin.textDim,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Icon(painterResource(R.drawable.ic_chevron), null, tint = lin.textDim.copy(alpha = .8f), modifier = Modifier.size(15.dp))
        }
    }

    @Composable
    private fun FavoriteRow(ref: FavoritesStore.Ref, onClick: () -> Unit) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        val interaction = rememberPressSource()
        Row(
            Modifier.fillMaxWidth()
                .linPressScale(interaction, pressedScale = 0.985f, pressedAlpha = 0.9f)
                .clip(RoundedCornerShape(14.dp))
                .background(linCardBackground(raised = true))
                .border(1.dp, lin.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                .clickable(interactionSource = interaction, indication = null) {
                    Haptics.tap(view)
                    onClick()
                }
                .padding(horizontal = 13.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(32.dp).clip(RoundedCornerShape(10.dp))
                    .background(lin.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(if (ref.isDir) R.drawable.ic_folder else R.drawable.ic_doc),
                    null, tint = lin.primary, modifier = Modifier.size(16.dp),
                )
            }
            Column(Modifier.weight(1f).padding(start = 11.dp)) {
                Text(
                    ref.name, fontSize = 13.sp, color = lin.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    ref.vpath.substringBefore('/', "").ifBlank { "/" } + " · " +
                        ref.vpath.substringAfter('/', "").substringBeforeLast('/'),
                    fontSize = 10.5.sp, color = lin.textDim,
                    modifier = Modifier.padding(top = 2.dp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    private fun openCollection(col: Collection) {
        startActivity(
            Intent(this, CollectionsActivity::class.java)
                .putExtra("id", col.id)
                .putExtra("name", col.name),
        )
    }

    private fun openFavorite(ref: FavoritesStore.Ref) {
        if (ref.isDir) {
            // 目录收藏:回文件页定位(带 vpath 参数由文件页处理)
            startActivity(
                Intent(this, com.linnaspro.app.MainActivity::class.java)
                    .putExtra("open_vpath", ref.vpath)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        } else {
            FileDetailActivity.start(this, ref.vpath, ref.name, 0)
        }
        finish()
    }

    private fun newCollectionDialog() {
        val input = android.widget.EditText(this).apply {
            hint = getString(R.string.favcol_name_hint)
            setSingleLine(true)
        }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(getString(R.string.favcol_new))
            .setView(input)
            .setPositiveButton(R.string.action_confirm) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    lifecycleScope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            runCatching { client.collectionCreate(name) }.isSuccess
                        }
                        if (ok) {
                            load()
                        } else {
                            android.widget.Toast.makeText(
                                this@FavColActivity,
                                getString(R.string.favcol_create_failed),
                                android.widget.Toast.LENGTH_SHORT,
                            ).show()
                        }
                    }
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    companion object {
        fun start(ctx: Context) {
            ctx.startActivity(Intent(ctx, FavColActivity::class.java))
        }
    }
}
