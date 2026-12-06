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
import coil.load
import com.linnaspro.app.compose.LinNasTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 「合集与收藏」二级页(1.9.76 反馈:文件页入口点了应是具体界面,顶部两栏切换):
 *  - 顶栏:标题 + 「N 个合集 · M 个收藏」副标题 + 右上「新建」;
 *  - Segment 两栏:合集 / 我的收藏;
 *  - 合集页:渐变图标砖卡(名称 + 条数 · 更新时间 + chevron),点击**在本页**展开合集内容
 *    (缩略图宫格 + 播放全部),不再跳老版合集页;系统返回键/左上角返回先退列表;
 *  - 收藏页:星形色块行(名称 + 库路径),图片类直接进新图片查看器。
 */
class FavColActivity : androidx.appcompat.app.AppCompatActivity() {

    enum class Tab { Collections, Favorites }

    private class UiState {
        var loading by mutableStateOf(true)
        var tab by mutableStateOf(Tab.Collections)
        var collections by mutableStateOf<List<Collection>>(emptyList())
        var favorites by mutableStateOf<List<FavoritesStore.Ref>>(emptyList())
        var error by mutableStateOf<String?>(null)

        /** 非空 = 正在看某个合集的内容(页内二级状态,不新开 Activity)。 */
        var openCol by mutableStateOf<Collection?>(null)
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
            val open = ui.openCol
            BackHandler(enabled = open != null) { ui.openCol = null }
            // 顶栏:列表态是「合集与收藏 + 新建」,详情态是「合集名 + 项数 + 播放全部」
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
                            if (open != null) ui.openCol = null else finish()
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
                        open?.name ?: stringResource(R.string.favcol_title),
                        fontSize = 19.sp, fontWeight = FontWeight.Bold, color = lin.text,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        if (open != null) {
                            stringResource(R.string.favcol_detail_sub, open.entries.size)
                        } else {
                            stringResource(
                                R.string.favcol_sub,
                                ui.collections.size, ui.favorites.size,
                            )
                        },
                        fontSize = 11.5.sp, color = lin.textDim,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                if (open != null) {
                    val playable = open.entries.count { isPlayable(it.name) }
                    if (playable > 0) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(lin.primary.copy(alpha = 0.14f))
                                .clickable {
                                    Haptics.tap(view)
                                    playCollection(open)
                                }
                                .padding(horizontal = 13.dp, vertical = 7.dp),
                        ) {
                            Text(
                                stringResource(R.string.ui_play_all),
                                fontSize = 12.sp, fontWeight = FontWeight.Medium, color = lin.primary,
                            )
                        }
                    }
                } else {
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
            }
            if (open != null) {
                CollectionDetail(open)
                return@Column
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

    // ---------- 合集详情(页内) ----------

    @Composable
    private fun CollectionDetail(col: Collection) {
        if (col.entries.isEmpty()) {
            EmptyStateCard(
                EmptyKind.Media,
                stringResource(R.string.favcol_detail_empty),
                stringResource(R.string.favcol_detail_empty_hint),
            )
            return
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            gridItems(col.entries, key = { it.vpath }) { e ->
                CollectionTile(e) { openEntry(e) }
            }
        }
    }

    /** 合集里的一格:媒体走缩略图 + 角标名称;目录/其它文件走图标砖。 */
    @Composable
    private fun CollectionTile(e: CollectionEntry, onClick: () -> Unit) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        val interaction = rememberPressSource()
        val media = isImage(e.name) || isPlayable(e.name)
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(1f)
                .linPressScale(interaction, pressedScale = 0.96f, pressedAlpha = 0.9f)
                .clip(RoundedCornerShape(12.dp))
                .background(lin.surfaceHigh)
                .border(1.dp, lin.outline.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                .clickable(interactionSource = interaction, indication = null) {
                    Haptics.tap(view)
                    onClick()
                },
        ) {
            if (media) {
                Thumb(client.thumbUrl(e.vpath), Modifier.fillMaxSize())
                if (isPlayable(e.name)) {
                    Box(
                        Modifier.align(Alignment.Center).size(30.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(androidx.compose.ui.graphics.Color(0x66000000)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_play), null,
                            tint = androidx.compose.ui.graphics.Color.White,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
                // 底部名称带:整格压一层自上而下的暗渐变,名称始终可读
                Column(
                    Modifier.align(Alignment.BottomStart).fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    androidx.compose.ui.graphics.Color.Transparent,
                                    androidx.compose.ui.graphics.Color(0xCC000000),
                                ),
                            ),
                        )
                        .padding(horizontal = 6.dp, vertical = 5.dp),
                ) {
                    Text(
                        e.name, fontSize = 10.sp, color = androidx.compose.ui.graphics.Color.White,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Column(
                    Modifier.fillMaxSize().padding(8.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        painterResource(if (e.isDir) R.drawable.ic_folder else R.drawable.ic_file), null,
                        tint = lin.primary, modifier = Modifier.size(22.dp),
                    )
                    Text(
                        e.name, fontSize = 10.sp, color = lin.textDim, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.padding(top = 5.dp),
                    )
                }
            }
        }
    }

    /** Coil 缩略图(AndroidView 包 ImageView,与文件页同一写法,不引入 coil-compose)。 */
    @Composable
    private fun Thumb(url: String, modifier: Modifier) {
        AndroidView(
            factory = { ctx ->
                android.widget.ImageView(ctx).apply {
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    setBackgroundColor(0x22FFFFFF)
                }
            },
            update = { iv -> iv.load(url) },
            modifier = modifier,
        )
    }

    private fun isImage(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in FileKinds.IMAGE

    private fun isPlayable(name: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext in FileKinds.VIDEO || ext in FileKinds.AUDIO
    }

    /** 点击合集里的一条:图片进查看器(同组合集内图片可左右滑)、音视频进播放器、其余进详情页。 */
    private fun openEntry(e: CollectionEntry) {
        val col = ui.openCol ?: return
        when {
            e.isDir -> startActivity(
                Intent(this, MainActivity::class.java)
                    .putExtra("open_vpath", e.vpath)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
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

    /** 播放全部:从合集内第一条可播放项开始,整个合集当播放列表。 */
    private fun playCollection(col: Collection) {
        val first = col.entries.firstOrNull { !it.isDir && isPlayable(it.name) } ?: return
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

    /** 与播放页约定的一致:JSON 数组 [{name, vpath}],index 为当前项;单项返回 "[]" 与 -1。 */
    private fun playlistJson(col: Collection, currentVpath: String): Pair<String, Int> {
        val items = col.entries.filter { !it.isDir && isPlayable(it.name) }
        val idx = items.indexOfFirst { it.vpath == currentVpath }
        if (idx < 0 || items.size < 2) return "[]" to -1
        val sb = StringBuilder("[")
        items.forEachIndexed { i, e ->
            if (i > 0) sb.append(',')
            sb.append("{\"name\":\"").append(jsonEscape(e.name))
                .append("\",\"vpath\":\"").append(jsonEscape(e.vpath)).append("\"}")
        }
        sb.append(']')
        return sb.toString() to idx
    }

    private fun jsonEscape(v: String): String =
        v.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun openCollection(col: Collection) {
        ui.openCol = col
    }

    private fun openFavorite(ref: FavoritesStore.Ref) {
        if (ref.isDir) {
            // 目录收藏:回文件页定位(带 vpath 参数由文件页处理)
            startActivity(
                Intent(this, com.linnaspro.app.MainActivity::class.java)
                    .putExtra("open_vpath", ref.vpath)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            )
        } else if (isImage(ref.name)) {
            ImageActivity.start(
                this,
                arrayListOf(ref.vpath),
                arrayListOf(ref.name),
                arrayListOf(client.rawUrl(ref.vpath)),
                0,
            )
        } else {
            FileDetailActivity.start(this, ref.vpath, ref.name, 0)
        }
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
