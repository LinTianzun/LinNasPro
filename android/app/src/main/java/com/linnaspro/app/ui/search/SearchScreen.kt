package com.linnaspro.app.ui.search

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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.SearchHit
import com.linnaspro.app.share.ShareIntake
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 搜索结果排序方式。 */
enum class SearchSort { Name, Time, Size }

@Stable
class SearchScreenState {
    var query by mutableStateOf("")
    var type by mutableStateOf("all") // all | file | dir
    var sort by mutableStateOf(SearchSort.Name)
    var results by mutableStateOf<List<SearchHit>>(emptyList())
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var history by mutableStateOf<List<String>>(emptyList())
}

private fun kindTint(kind: String): Color = when (kind) {
    "video" -> Color(0xFF5EA0FF)
    "image" -> Color(0xFF4FC3A1)
    "audio" -> Color(0xFFEE86B5)
    "dir" -> Color(0xFFF2C879)
    else -> Color(0xFF9AA3B2)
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

/** 搜索页(V6 第 10 屏):搜索框 + 类型/排序筛选 + 历史 + 结果列表。 */
@Composable
fun SearchScreen(
    state: SearchScreenState,
    onBack: () -> Unit,
    onQuery: (String) -> Unit,
    onSort: (SearchSort) -> Unit,
    onType: (String) -> Unit,
    onOpen: (SearchHit) -> Unit,
    onClearHistory: () -> Unit,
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
                Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(R.drawable.ic_back), null, tint = lin.textDim, modifier = Modifier.size(20.dp))
            }
            Row(
                Modifier.weight(1f).height(42.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(lin.surface)
                    .border(1.dp, lin.outline, RoundedCornerShape(13.dp))
                    .padding(horizontal = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(R.drawable.ic_search), null, tint = lin.textDim, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (state.query.isEmpty()) {
                        Text(ctx.getString(R.string.search_hint), fontSize = 13.sp, color = lin.textDim.copy(alpha = 0.7f))
                    }
                    BasicTextField(
                        value = state.query,
                        onValueChange = onQuery,
                        singleLine = true,
                        textStyle = TextStyle(fontSize = 13.5.sp, color = lin.text),
                        cursorBrush = SolidColor(lin.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { kb?.hide() }),
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                }
                if (state.query.isNotEmpty()) {
                    Icon(
                        painterResource(R.drawable.ic_close), null, tint = lin.textDim,
                        modifier = Modifier.size(15.dp).clickable { onQuery("") },
                    )
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FilterPill(ctx.getString(R.string.search_type_all), state.type == "all") { onType("all") }
            Spacer(Modifier.width(6.dp))
            FilterPill(ctx.getString(R.string.search_type_file), state.type == "file") { onType("file") }
            Spacer(Modifier.width(6.dp))
            FilterPill(ctx.getString(R.string.search_type_dir), state.type == "dir") { onType("dir") }
            Spacer(Modifier.weight(1f))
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

        when {
            state.query.isBlank() -> HistoryPane(state.history, onPick = onQuery, onClear = onClearHistory)
            state.error != null -> ErrorPane(state.error!!) { onQuery(state.query) }
            state.loading && state.results.isEmpty() -> LoadingPane()
            state.results.isEmpty() -> EmptyPane(ctx.getString(R.string.search_empty, state.query))
            else -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(state.results, key = { it.vpath }) { hit ->
                    SearchRow(hit, state.query) { onOpen(hit) }
                }
                item {
                    Text(
                        ctx.getString(R.string.search_result_count, state.results.size),
                        fontSize = 10.5.sp,
                        color = lin.textDim.copy(alpha = 0.8f),
                        modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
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
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            label,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) lin.primary else lin.textDim,
        )
    }
}

@Composable
private fun SearchRow(hit: SearchHit, query: String, onClick: () -> Unit) {
    val lin = LocalLinNasColors.current
    val tint = kindTint(hit.kind)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(lin.surface)
            .border(1.dp, lin.outline, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(tint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(kindLabel(hit.kind), fontSize = 8.sp, fontWeight = FontWeight.Bold, color = tint)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                highlight(hit.name, query, lin.primary),
                fontSize = 13.sp,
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
            Text(meta, fontSize = 10.5.sp, color = lin.textDim.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(
            painterResource(R.drawable.ic_chevron), null, tint = lin.textDim.copy(alpha = 0.5f),
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun HistoryPane(history: List<String>, onPick: (String) -> Unit, onClear: () -> Unit) {
    val lin = LocalLinNasColors.current
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(ctx.getString(R.string.search_history), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = lin.text)
            Spacer(Modifier.weight(1f))
            if (history.isNotEmpty()) {
                TextButton(onClick = onClear) {
                    Text(ctx.getString(R.string.search_clear_history), fontSize = 11.sp, color = lin.textDim)
                }
            }
        }
        if (history.isEmpty()) {
            Text(
                ctx.getString(R.string.search_history_empty),
                fontSize = 11.sp, color = lin.textDim.copy(alpha = 0.7f),
                modifier = Modifier.padding(top = 6.dp),
            )
        } else {
            history.forEach { q ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { onPick(q) }
                        .padding(vertical = 9.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_history), null, tint = lin.textDim, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(q, fontSize = 12.5.sp, color = lin.text)
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Text(ctx.getString(R.string.search_tips_title), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = lin.text)
        Spacer(Modifier.height(6.dp))
        listOf(R.string.search_tip_1, R.string.search_tip_2, R.string.search_tip_3).forEach { r ->
            Text(
                ctx.getString(r), fontSize = 11.sp, color = lin.textDim.copy(alpha = 0.8f),
                modifier = Modifier.padding(vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun LoadingPane() {
    val lin = LocalLinNasColors.current
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        repeat(6) {
            Box(
                Modifier.fillMaxWidth().height(52.dp).padding(vertical = 3.dp)
                    .clip(RoundedCornerShape(14.dp)).background(lin.surfaceHigh.copy(alpha = 0.5f)),
            )
        }
    }
}

@Composable
private fun EmptyPane(text: String) {
    val lin = LocalLinNasColors.current
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(48.dp))
        Icon(painterResource(R.drawable.ic_search), null, tint = lin.textDim.copy(alpha = 0.4f), modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(10.dp))
        Text(text, fontSize = 12.sp, color = lin.textDim.copy(alpha = 0.85f), textAlign = TextAlign.Center)
    }
}

@Composable
private fun ErrorPane(message: String, onRetry: () -> Unit) {
    val lin = LocalLinNasColors.current
    val ctx = LocalContext.current
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(48.dp))
        Text(message, fontSize = 12.sp, color = lin.danger)
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = onRetry) {
            Text(ctx.getString(R.string.search_retry), fontSize = 12.sp, color = lin.primary)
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
