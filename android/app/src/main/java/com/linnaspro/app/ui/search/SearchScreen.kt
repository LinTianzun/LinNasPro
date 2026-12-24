package com.linnaspro.app.ui.search
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LinNasAccents

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.ui.a11y.asButton
import com.linnaspro.app.Library
import com.linnaspro.app.Haptics
import com.linnaspro.app.R
import com.linnaspro.app.ContentHit
import com.linnaspro.app.SearchHit
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.EmptyIllustration
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.linShimmer
import com.linnaspro.app.share.ShareIntake
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 搜索结果排序方式。 */
enum class SearchSort { Name, Time, Size }

/** 服务端 GET /api/search 支持的 type 取值(见 server/index.go 的 SearchMode*)。 */
internal const val SEARCH_TYPE_ALL = "all"
internal const val SEARCH_TYPE_FILE = "file"
internal const val SEARCH_TYPE_DIR = "dir"

@Stable
class SearchScreenState {
    var query by mutableStateOf("")
    var scope by mutableStateOf(SearchScope.All)
    var type by mutableStateOf(SEARCH_TYPE_ALL) // all | file | dir
    var lib by mutableStateOf("") // 库 ID;空串 = 全部库
    var libs by mutableStateOf<List<Library>>(emptyList())
    var sort by mutableStateOf(SearchSort.Name)
    var results by mutableStateOf<List<SearchHit>>(emptyList())
    var contentHits by mutableStateOf<List<ContentHit>>(emptyList())
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var history by mutableStateOf<List<String>>(emptyList())
}

/** 结果分组:文件(文档 / 其它)/ 文件夹 / 媒体(video|image|audio)。 */
internal enum class SearchGroup { Files, Dirs, Media }

/** 把服务端返回的 kind 归到展示分组(dir=文件夹,video/image/audio=媒体,其余=文件)。 */
internal fun searchGroupOf(kind: String): SearchGroup = when (kind) {
    "dir" -> SearchGroup.Dirs
    "video", "image", "audio" -> SearchGroup.Media
    else -> SearchGroup.Files
}

/** LazyColumn 的一行:分组标题(带计数)、文件名命中、正文分组标题或正文命中。 */
internal sealed interface SearchListRow {
    data class Header(val group: SearchGroup, val count: Int) : SearchListRow
    data class Hit(val hit: SearchHit) : SearchListRow
    data class ContentHeader(val count: Int) : SearchListRow
    data class Content(val hit: ContentHit) : SearchListRow
}

/** 分组排序:文件 → 文件夹 → 媒体;组内保持服务端返回顺序,空组不产生标题;正文命中排在文件名分组之后。 */
internal fun searchListRows(hits: List<SearchHit>, contentHits: List<ContentHit> = emptyList()): List<SearchListRow> {
    val nameRows = SearchGroup.values().flatMap { group ->
        val inGroup = hits.filter { searchGroupOf(it.kind) == group }
        if (inGroup.isEmpty()) {
            emptyList()
        } else {
            listOf<SearchListRow>(SearchListRow.Header(group, inGroup.size)) + inGroup.map { SearchListRow.Hit(it) }
        }
    }
    val contentRows = if (contentHits.isEmpty()) {
        emptyList()
    } else {
        listOf<SearchListRow>(SearchListRow.ContentHeader(contentHits.size)) + contentHits.map { SearchListRow.Content(it) }
    }
    return nameRows + contentRows
}

/** LazyColumn 的稳定 key(标题按组名,命中按虚拟路径;正文命中另加前缀避免与同名文件冲突)。 */
private fun SearchListRow.key(): String = when (this) {
    is SearchListRow.Header -> "group:" + group.name
    is SearchListRow.Hit -> hit.vpath
    is SearchListRow.ContentHeader -> "group:content"
    is SearchListRow.Content -> "content:" + hit.vpath
}

@StringRes
private fun SearchGroup.labelRes(): Int = when (this) {
    SearchGroup.Files -> R.string.search_group_files
    SearchGroup.Dirs -> R.string.search_group_dirs
    SearchGroup.Media -> R.string.search_group_media
}

@Composable
private fun kindTint(kind: String): Color = when (kind) {
    "video" -> LinNasAccents.blue
    "image" -> LinNasAccents.green
    "audio" -> LinNasAccents.lilac
    "dir" -> LinNasAccents.amber
    else -> LocalLinNasColors.current.textDim
}

private fun kindLabel(kind: String): String = when (kind) {
    "video" -> "VIDEO"
    "image" -> "IMG"
    "audio" -> "AUDIO"
    "dir" -> "DIR"
    else -> "FILE"
}

private fun fmtTime(millis: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(millis * 1000L))

/**
 * 搜索页(V6 第 10 屏):搜索框 + 类型 / 库 / 排序筛选 + 历史 + 分组结果。
 *
 * 筛选与结果都走后端:`type` 只使用服务端支持的 all|file|dir,
 * `lib` 传库 ID(空串 = 全部库);回车或点键盘搜索键立即检索。
 */
@Composable
fun SearchScreen(
    state: SearchScreenState,
    onBack: () -> Unit,
    onQuery: (String) -> Unit,
    onSubmit: (String) -> Unit,
    onSort: (SearchSort) -> Unit,
    onScope: (SearchScope) -> Unit,
    onType: (String) -> Unit,
    onLib: (String) -> Unit,
    onOpen: (SearchHit) -> Unit,
    onContentOpen: (ContentHit) -> Unit,
    onRowMore: (SearchHit) -> Unit,
    onClearHistory: () -> Unit,
    onDeleteHistory: (String) -> Unit,
) {
    val lin = LocalLinNasColors.current
    val ctx = LocalContext.current
    val kb = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }

    Column(Modifier.fillMaxSize().background(lin.ink)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 6.dp, end = 14.dp, top = 8.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(48.dp).clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onBack).asButton(),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_back),
                    contentDescription = ctx.getString(R.string.action_back),
                    tint = lin.textDim,
                    modifier = Modifier.size(20.dp),
                )
            }
            Row(
                Modifier.weight(1f).height(42.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(lin.surface)
                    .border(1.dp, lin.outline, RoundedCornerShape(14.dp))
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_search), null, tint = lin.textDim, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (state.query.isEmpty()) {
                        Text(ctx.getString(R.string.search_hint), fontSize = LinNasType.BODY_SMALL.sp, color = lin.textDim.copy(alpha = 0.7f))
                    }
                    BasicTextField(
                        value = state.query,
                        onValueChange = onQuery,
                        singleLine = true,
                        textStyle = TextStyle(fontSize = LinNasType.BODY_SMALL.sp, color = lin.text),
                        cursorBrush = SolidColor(lin.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = {
                            kb?.hide()
                            onSubmit(state.query)
                        }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                }
                if (state.query.isNotEmpty()) {
                    // 清空按钮:点击区补到 40dp(原 15dp 图标直接可点,过小)
                    Box(
                        Modifier.size(48.dp).clip(RoundedCornerShape(999.dp)).clickable { onQuery("") },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_close),
                            contentDescription = ctx.getString(R.string.action_clear_search),
                            tint = lin.textDim,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }

        // 搜索范围:全部(文件名 + 正文) / 文件名 / 文件夹 / 内容。
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterLabel(ctx.getString(R.string.search_filter_scope))
            listOf(
                SearchScope.All to R.string.search_scope_all,
                SearchScope.Name to R.string.search_scope_name,
                SearchScope.Dir to R.string.search_scope_dir,
                SearchScope.Content to R.string.search_scope_content,
            ).forEachIndexed { i, (sc, labelRes) ->
                if (i > 0) Spacer(Modifier.width(6.dp))
                FilterPill(ctx.getString(labelRes), state.scope == sc) { onScope(sc) }
            }
        }

        // 类型(服务端支持的 all/file/dir)+ 排序;正文范围下不适用,文件夹范围下类型固定不再显示。
        if (state.scope != SearchScope.Content) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, bottom = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.scope != SearchScope.Dir) {
                    FilterLabel(ctx.getString(R.string.search_filter_type))
                    FilterPill(ctx.getString(R.string.search_type_all), state.type == SEARCH_TYPE_ALL) {
                        onType(SEARCH_TYPE_ALL)
                    }
                    Spacer(Modifier.width(6.dp))
                    FilterPill(ctx.getString(R.string.search_type_file), state.type == SEARCH_TYPE_FILE) {
                        onType(SEARCH_TYPE_FILE)
                    }
                    Spacer(Modifier.width(6.dp))
                    FilterPill(ctx.getString(R.string.search_type_dir), state.type == SEARCH_TYPE_DIR) {
                        onType(SEARCH_TYPE_DIR)
                    }
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.width(1.dp).height(13.dp).background(lin.outline))
                    Spacer(Modifier.width(10.dp))
                }
                FilterLabel(ctx.getString(R.string.search_filter_sort))
                SearchSort.values().forEach { s ->
                    val label = when (s) {
                        SearchSort.Name -> ctx.getString(R.string.search_sort_name)
                        SearchSort.Time -> ctx.getString(R.string.search_sort_time)
                        SearchSort.Size -> ctx.getString(R.string.search_sort_size)
                    }
                    FilterPill(label, s == state.sort) { onSort(s) }
                    if (s != SearchSort.Size) Spacer(Modifier.width(6.dp))
                }
            }
        }

        // 第二行:库筛选(全部 + 已启用存储库);库多时可横向滚动。
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                .padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterLabel(ctx.getString(R.string.search_filter_lib))
            FilterPill(ctx.getString(R.string.search_lib_all), state.lib.isEmpty()) { onLib("") }
            state.libs.forEach { lib ->
                Spacer(Modifier.width(6.dp))
                FilterPill(lib.name, state.lib == lib.id) { onLib(lib.id) }
            }
        }

        val hasAny = state.results.isNotEmpty() || state.contentHits.isNotEmpty()
        when {
            state.query.isBlank() -> HistoryPane(
                history = state.history,
                hotWords = remember { ctx.resources.getStringArray(R.array.search_hot_words).toList() },
                onPick = onSubmit,
                onClear = onClearHistory,
                onDelete = onDeleteHistory,
            )
            state.error != null && !hasAny -> ErrorPane(state.error!!) { onSubmit(state.query) }
            state.loading && !hasAny -> LoadingPane()
            !hasAny -> EmptyPane(
                title = ctx.getString(R.string.search_empty, state.query),
                hint = ctx.getString(R.string.search_hint_empty),
                sub = if (state.scope == SearchScope.Content) {
                    ctx.getString(R.string.search_content_empty_sub)
                } else {
                    ctx.getString(R.string.search_hint_empty_sub)
                },
            )
            else -> SearchResultList(
                rows = remember(state.results, state.contentHits) { searchListRows(state.results, state.contentHits) },
                query = state.query,
                onOpen = onOpen,
                onContentOpen = onContentOpen,
                onRowMore = onRowMore,
                error = state.error,
                onRetry = { onSubmit(state.query) },
            )
        }
    }
}

/** 筛选行的左侧小标签(类型 / 库)。 */
@Composable
private fun FilterLabel(text: String) {
    val lin = LocalLinNasColors.current
    Text(
        text,
        fontSize = LinNasType.CAPTION.sp,
        color = lin.textDim.copy(alpha = 0.7f),
        modifier = Modifier.padding(end = 6.dp),
    )
}

@Composable
private fun FilterPill(label: String, selected: Boolean, onClick: () -> Unit) {
    val lin = LocalLinNasColors.current
    Box(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) lin.primary.copy(alpha = 0.16f) else lin.surfaceHigh.copy(alpha = 0.45f))
            .border(1.dp, if (selected) lin.primary.copy(alpha = 0.34f) else lin.outline, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        Text(
            label,
            fontSize = LinNasType.OVERLINE.sp,
            maxLines = 1,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) lin.primary else lin.textDim,
        )
    }
}

/** 结果列表:文件名按「文件 / 文件夹 / 媒体」分组,正文命中单独成组并展示高亮片段。 */
@Composable
private fun SearchResultList(
    rows: List<SearchListRow>,
    query: String,
    onOpen: (SearchHit) -> Unit,
    onContentOpen: (ContentHit) -> Unit,
    onRowMore: (SearchHit) -> Unit,
    error: String?,
    onRetry: () -> Unit,
) {
    val lin = LocalLinNasColors.current
    val ctx = LocalContext.current
    val total = remember(rows) {
        searchResultTotal(
            rows.count { it is SearchListRow.Hit },
            rows.count { it is SearchListRow.Content },
        )
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items(rows, key = { it.key() }) { row ->
            when (row) {
                is SearchListRow.Header -> GroupHeader(ctx.getString(row.group.labelRes()), row.count)
                is SearchListRow.Hit -> SearchRow(
                    hit = row.hit,
                    query = query,
                    onClick = { onOpen(row.hit) },
                    onLongClick = { onRowMore(row.hit) },
                )
                is SearchListRow.ContentHeader -> GroupHeader(ctx.getString(R.string.search_group_content), row.count)
                is SearchListRow.Content -> ContentRow(
                    hit = row.hit,
                    query = query,
                    onClick = { onContentOpen(row.hit) },
                )
            }
        }
        if (error != null) {
            item {
                Row(
                    Modifier.fillMaxWidth().padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        error,
                        fontSize = LinNasType.CAPTION.sp,
                        color = lin.textDim,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onRetry) {
                        Text(ctx.getString(R.string.search_retry), fontSize = LinNasType.CAPTION.sp, color = lin.primary)
                    }
                }
            }
        }
        item {
            Text(
                ctx.getString(R.string.search_result_count, total),
                fontSize = LinNasType.CAPTION.sp,
                color = lin.textDim.copy(alpha = 0.8f),
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** 正文命中行:文件名 + 最多两段关键词高亮片段 + 路径 / 大小。 */
@Composable
private fun ContentRow(
    hit: ContentHit,
    query: String,
    onClick: () -> Unit,
) {
    val view = LocalView.current
    val lin = LocalLinNasColors.current
    val snippets = remember(hit) { searchSnippetLines(hit) }
    val parent = remember(hit) { hit.vpath.substringBeforeLast('/', "") }
    val tint = LinNasAccents.lilac
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(lin.surface)
            .border(1.dp, lin.outline, RoundedCornerShape(14.dp))
            .clickable { Haptics.tap(view); onClick() }
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Text("TXT", fontSize = LinNasType.OVERLINE.sp, fontWeight = FontWeight.Bold, color = tint)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    highlight(hit.name, query, lin.primary),
                    fontSize = LinNasType.BODY_SMALL.sp,
                    fontWeight = FontWeight.Medium,
                    color = lin.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val meta = listOfNotNull(parent.ifEmpty { null }, ShareIntake.humanSize(hit.size)).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(
                        meta,
                        fontSize = LinNasType.CAPTION.sp,
                        color = lin.textDim.copy(alpha = 0.8f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(
                painterResource(R.drawable.ic_chevron), null, tint = lin.textDim.copy(alpha = 0.5f),
                modifier = Modifier.size(18.dp),
            )
        }
        snippets.forEach { s ->
            Spacer(Modifier.height(5.dp))
            Text(
                highlight(s, query, lin.primary),
                fontSize = LinNasType.CAPTION.sp,
                color = lin.textDim,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun GroupHeader(title: String, count: Int) {
    val lin = LocalLinNasColors.current
    val ctx = LocalContext.current
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 1.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            ctx.getString(R.string.search_group_count, title, count),
            fontSize = LinNasType.CAPTION.sp,
            fontWeight = FontWeight.SemiBold,
            color = lin.textDim,
            maxLines = 1,
        )
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f).height(1.dp).background(lin.outline.copy(alpha = 0.7f)))
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun SearchRow(
    hit: SearchHit,
    query: String,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val view = LocalView.current
    val lin = LocalLinNasColors.current
    val tint = kindTint(hit.kind)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(lin.surface)
            .border(1.dp, lin.outline, RoundedCornerShape(14.dp))
            // A-06:长按直接给这个结果的动作用(与文件页同一套),不必先点开详情再返回。
            .combinedClickable(
                onClick = { Haptics.tap(view); onClick() },
                onLongClick = { Haptics.longPress(view); onLongClick() },
            )
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(kindLabel(hit.kind), fontSize = LinNasType.OVERLINE.sp, fontWeight = FontWeight.Bold, color = tint)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                highlight(hit.name, query, lin.primary),
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.Medium,
                color = lin.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            val parent = hit.vpath.substringBeforeLast('/', "")
            val meta = listOfNotNull(
                parent.ifEmpty { null },
                if (hit.isDir) null else ShareIntake.humanSize(hit.size),
                fmtTime(hit.modTime),
            ).joinToString(" · ")
            Text(meta, fontSize = LinNasType.CAPTION.sp, color = lin.textDim.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(
            painterResource(R.drawable.ic_chevron), null, tint = lin.textDim.copy(alpha = 0.5f),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun HistoryPane(
    history: List<String>,
    hotWords: List<String>,
    onPick: (String) -> Unit,
    onClear: () -> Unit,
    onDelete: (String) -> Unit,
) {
    val lin = LocalLinNasColors.current
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(ctx.getString(R.string.search_history), fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.SemiBold, color = lin.text)
            Spacer(Modifier.weight(1f))
            if (history.isNotEmpty()) {
                TextButton(onClick = onClear) {
                    Text(ctx.getString(R.string.search_clear_history), fontSize = LinNasType.CAPTION.sp, color = lin.textDim)
                }
            }
        }
        if (history.isEmpty()) {
            Text(
                ctx.getString(R.string.search_history_empty),
                fontSize = LinNasType.CAPTION.sp, color = lin.textDim.copy(alpha = 0.7f),
                modifier = Modifier.padding(top = 6.dp),
            )
        } else {
            history.forEach { q ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPick(q) }
                        .padding(vertical = 5.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_history), null, tint = lin.textDim, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        q, fontSize = LinNasType.BODY_SMALL.sp, color = lin.text,
                        modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Box(
                        Modifier.size(48.dp).clip(RoundedCornerShape(999.dp)).clickable { onDelete(q) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_close),
                            contentDescription = ctx.getString(R.string.search_delete_history),
                            tint = lin.textDim.copy(alpha = 0.7f),
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
        if (hotWords.isNotEmpty()) {
            Spacer(Modifier.height(16.dp))
            Text(ctx.getString(R.string.search_hot_title), fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.SemiBold, color = lin.text)
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                hotWords.forEachIndexed { i, w ->
                    if (i > 0) Spacer(Modifier.width(6.dp))
                    FilterPill(w, selected = false) { onPick(w) }
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Text(ctx.getString(R.string.search_tips_title), fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.SemiBold, color = lin.text)
        Spacer(Modifier.height(6.dp))
        listOf(R.string.search_tip_1, R.string.search_tip_2, R.string.search_tip_3).forEach { r ->
            Text(
                ctx.getString(r), fontSize = LinNasType.CAPTION.sp, color = lin.textDim.copy(alpha = 0.8f),
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun LoadingPane() {
    val lin = LocalLinNasColors.current
    val ctx = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Text(
            ctx.getString(R.string.search_loading),
            fontSize = LinNasType.CAPTION.sp, color = lin.textDim.copy(alpha = 0.8f),
            modifier = Modifier.padding(bottom = 6.dp),
        )
        repeat(6) {
            Box(
                Modifier.fillMaxWidth().height(52.dp).padding(vertical = 3.dp)
                    .linShimmer(RoundedCornerShape(14.dp)),
            )
        }
    }
}

@Composable
private fun EmptyPane(title: String, hint: String, sub: String) {
    val lin = LocalLinNasColors.current
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(48.dp))
        EmptyIllustration(EmptyKind.Search)
        Spacer(Modifier.height(10.dp))
        Text(title, fontSize = LinNasType.CAPTION.sp, color = lin.textDim.copy(alpha = 0.9f), textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(hint, fontSize = LinNasType.CAPTION.sp, fontWeight = FontWeight.Medium, color = lin.text.copy(alpha = 0.85f), textAlign = TextAlign.Center)
        Spacer(Modifier.height(4.dp))
        Text(sub, fontSize = LinNasType.CAPTION.sp, color = lin.textDim.copy(alpha = 0.7f), textAlign = TextAlign.Center)
    }
}

@Composable
private fun ErrorPane(message: String, onRetry: () -> Unit) {
    val lin = LocalLinNasColors.current
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(48.dp))
        Text(message, fontSize = LinNasType.CAPTION.sp, color = lin.danger)
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onRetry) {
            Text(ctx.getString(R.string.search_retry), fontSize = LinNasType.CAPTION.sp, color = lin.primary)
        }
    }
}

private fun highlight(text: String, q: String, accent: Color) = buildAnnotatedString {
    if (q.isBlank()) { append(text); return@buildAnnotatedString }
    var from = 0
    while (from < text.length) {
        val at = text.indexOf(q, from, ignoreCase = true)
        if (at < 0) { append(text.substring(from)); break }
        append(text.substring(from, at))
        withStyle(SpanStyle(color = accent, fontWeight = FontWeight.Bold)) {
            append(text.substring(at, at + q.length))
        }
        from = at + q.length
    }
}
