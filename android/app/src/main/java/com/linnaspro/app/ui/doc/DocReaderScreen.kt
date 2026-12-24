package com.linnaspro.app.ui.doc

import androidx.compose.runtime.mutableFloatStateOf

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.DocChapterData
import com.linnaspro.app.DocReadData
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.compose.LinAlertDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 同批文档的一行(路径 + 文件名)。 */
data class DocRow(val vpath: String, val name: String)

private enum class ReaderMode { Scroll, Novel, Paged }

private enum class PaperTheme { Paper, Green, Sepia, Night }

private fun extOf(name: String) = name.substringAfterLast('.', "").lowercase()

private fun fmtSize(s: Long): String = when {
    s >= 1L shl 30 -> "%.1f GB".format(s / (1L shl 30).toDouble())
    s >= 1L shl 20 -> "%.1f MB".format(s / (1L shl 20).toDouble())
    s >= 1L shl 10 -> "%.1f KB".format(s / (1L shl 10).toDouble())
    else -> "$s B"
}

/**
 * 文档阅读器:竖屏滚动 / 小说模式 / 分页 + 字号、行距、字体、底色、
 * 文内搜索高亮、目录、书签、同批文档。整屏 Column,内容区 weight(1f) 自适应,
 * 与视频播放页一样占满可用高度,不依赖整页滚动。
 */
@Composable
fun DocReaderScreen(
    rows: List<DocRow>,
    initialIndex: Int,
    load: suspend (String) -> DocReadData,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val store = remember { DocReaderStore(ctx) }
    val startIndex = initialIndex.coerceIn(0, rows.lastIndex)
    var index by remember { mutableIntStateOf(startIndex) }
    var row by remember { mutableStateOf(rows[startIndex]) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var doc by remember { mutableStateOf<DocReadData?>(null) }
    var pages by remember { mutableStateOf<List<DocPageData>>(emptyList()) }
    var chapters by remember { mutableStateOf<List<DocChapterData>>(emptyList()) }
    var matches by remember { mutableIntStateOf(0) }
    var matchPages by remember { mutableStateOf<List<Int>>(emptyList()) }
    var matchCursor by remember { mutableIntStateOf(0) }
    var restoring by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var mode by remember { mutableStateOf(ReaderMode.Scroll) }
    var fontScale by remember { mutableFloatStateOf(1f) }
    var lineIdx by remember { mutableIntStateOf(1) }
    var serif by remember { mutableStateOf(true) }
    var theme by remember { mutableStateOf(PaperTheme.Paper) }
    var keyword by remember { mutableStateOf("") }
    var searchOpen by remember { mutableStateOf(false) }
    val wideScreen = LocalConfiguration.current.screenWidthDp >= 600
    var catalogOpen by remember { mutableStateOf(wideScreen) }
    var panelOpen by remember { mutableStateOf(false) }
    var panelTab by remember { mutableIntStateOf(0) }
    var page by remember { mutableIntStateOf(0) }
    var doublePage by remember { mutableStateOf(false) }
    var bookmarks by remember { mutableStateOf(store.loadBookmarks()) }
    var bookLists by remember { mutableStateOf(store.loadBookLists()) }
    var activeListId by remember { mutableStateOf<String?>(null) }
    var booklistOpen by remember { mutableStateOf(false) }
    var newListName by remember { mutableStateOf("") }
    var deleteCandidate by remember { mutableStateOf<DocBookList?>(null) }
    val listState = rememberLazyListState()
    val lineHs = listOf(1.6f, 1.9f, 2.2f)
    val bookmarked = bookmarks.any { it.vpath == row.vpath }
    val currentLists = DocBookLists.containing(bookLists, row.vpath)
    val inShelf = currentLists.isNotEmpty()
    val activeList = bookLists.firstOrNull { it.id == activeListId }

    fun reload(i: Int) {
        if (i in rows.indices) {
            index = i
            row = rows[i]
        }
        // index 可能为 -1(从书单 / 书签打开批外文档):重试时仍要递增 reloadTick 重新加载。
        reloadTick++
    }

    fun openSaved(saved: DocSaved) {
        panelOpen = false
        val i = rows.indexOfFirst { it.vpath == saved.vpath }
        if (i >= 0) {
            reload(i)
        } else {
            index = -1
            row = DocRow(saved.vpath, saved.name)
            reloadTick++
        }
    }

    fun toggleBookmark() {
        val old = bookmarks.firstOrNull { it.vpath == row.vpath }
        val total = pages.size.coerceAtLeast(1)
        bookmarks = if (old != null) {
            bookmarks.filter { it.vpath != row.vpath }
        } else {
            listOf(DocSaved(row.vpath, row.name, page, DocPager.progress(page, total))) + bookmarks
        }
        store.saveBookmarks(bookmarks)
    }

    fun toast(msg: String) {
        com.linnaspro.app.Snack.show(msg)
    }

    fun savedEntry(): DocSaved {
        val total = pages.size.coerceAtLeast(1)
        return DocSaved(row.vpath, row.name, page, DocPager.progress(page, total))
    }

    fun persistLists(next: List<DocBookList>) {
        bookLists = next
        store.saveBookLists(next)
    }

    fun createBooklist() {
        val res = DocBookLists.create(bookLists, newListName, System.currentTimeMillis())
        if (res == null) {
            toast(ctx.getString(R.string.doc_booklist_invalid))
            return
        }
        val entry = savedEntry()
        persistLists(DocBookLists.add(res.first, res.second.id, entry))
        newListName = ""
        toast(ctx.getString(R.string.doc_booklist_created, res.second.name))
    }

    fun addCurrentToList(list: DocBookList) {
        persistLists(DocBookLists.add(bookLists, list.id, savedEntry()))
        toast(ctx.getString(R.string.doc_booklist_added, list.name))
    }

    fun removeCurrentFromList(list: DocBookList) {
        persistLists(DocBookLists.remove(bookLists, list.id, row.vpath))
        toast(ctx.getString(R.string.doc_booklist_removed, list.name))
    }

    fun confirmDeleteList(list: DocBookList) {
        deleteCandidate = null
        if (activeListId == list.id) activeListId = null
        persistLists(DocBookLists.delete(bookLists, list.id))
        toast(ctx.getString(R.string.doc_booklist_deleted, list.name))
    }

    androidx.compose.runtime.LaunchedEffect(row.vpath, reloadTick) {
        val path = row.vpath
        doc = null
        pages = emptyList()
        chapters = emptyList()
        matches = 0
        restoring = false
        error = ""
        page = 0
        loading = true
        try {
            val d = load(path)
            // 大文档分页 / 章节拆分放到 Default 线程,避免阻塞主线程导致 ANR / 转圈卡死。
            val parsed = withContext(Dispatchers.Default) { DocPager.pages(d) to DocPager.chapters(d) }
            if (row.vpath != path) return@LaunchedEffect
            val ps = parsed.first
            val chs = parsed.second
            doc = d
            pages = ps
            chapters = chs
            if (d.format.equals("EPUB", ignoreCase = true)) mode = ReaderMode.Novel else if (mode == ReaderMode.Novel) mode = ReaderMode.Scroll
            // 先结束 loading,让正文 LazyColumn 真正进入组合;否则 scrollToItem 会一直等首次布局而转圈。
            loading = false
            val saved = store.pageFor(path).coerceIn(0, (ps.size - 1).coerceAtLeast(0))
            if (ps.isNotEmpty() && saved > 0) {
                if (mode == ReaderMode.Paged) {
                    page = saved
                } else {
                    val target = if (mode == ReaderMode.Novel) {
                        val ci = ps.getOrNull(saved)?.chapterIndex ?: 0
                        ci.coerceIn(0, (chs.size - 1).coerceAtLeast(0))
                    } else {
                        saved.coerceAtMost(ps.lastIndex)
                    }
                    // 续读滚动期间暂停用 firstVisible 回写 page,避免初始第 0 项把已保存的页码冲掉。
                    restoring = true
                    try {
                        runCatching { listState.scrollToItem(target) }
                    } finally {
                        restoring = false
                    }
                    page = saved
                }
            }
        } catch (e: OutOfMemoryError) {
            if (row.vpath == path) {
                doc = null
                pages = emptyList()
                chapters = emptyList()
                error = ctx.getString(R.string.doc_too_large)
            }
        } catch (e: Exception) {
            if (row.vpath == path) {
                error = e.message?.takeIf { it.isNotBlank() } ?: ctx.getString(R.string.doc_error)
            }
        } finally {
            if (row.vpath == path) loading = false
        }
    }

    // 页码 / 滚动位置变化时把进度写入本地,下次打开自动续读。
    androidx.compose.runtime.LaunchedEffect(page, mode, loading) {
        if (!loading && doc != null && pages.isNotEmpty()) {
            val total = pages.size
            store.saveProgress(row.vpath, page, DocPager.progress(page, total))
            val synced = DocBookLists.syncProgress(bookLists, row.vpath, page, DocPager.progress(page, total))
            if (synced != bookLists) persistLists(synced)
        }
    }
    val firstVisible = listState.firstVisibleItemIndex
    androidx.compose.runtime.LaunchedEffect(firstVisible, loading, restoring, mode, pages.size) {
        if (!loading && !restoring && doc != null && mode != ReaderMode.Paged && firstVisible >= 0) {
            if (mode == ReaderMode.Novel) {
                // 小说模式 LazyColumn 的 item 是章节:映射到该章(或后面最近一章)的起始页。
                val pg = pages.indexOfFirst { it.chapterIndex >= firstVisible }
                if (pg >= 0 && pg != page) page = pg
            } else if (firstVisible != page) {
                page = firstVisible.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
            }
        }
    }

    // 文内搜索计数放到后台线程并直接按章累加,不拼整本全文副本;输入时不卡主线程。
    val currentKeyword = keyword
    androidx.compose.runtime.LaunchedEffect(doc, currentKeyword) {
        val d = doc
        if (d == null || currentKeyword.isBlank()) {
            matches = 0
            matchPages = emptyList()
            matchCursor = 0
            return@LaunchedEffect
        }
        val ps = pages
        val (count, hits) = withContext(Dispatchers.Default) {
            val needle = currentKeyword.trim()
            DocPager.countDocMatches(d, currentKeyword) to
                ps.indices.filter { i -> ps[i].text.contains(needle, ignoreCase = true) }
        }
        matches = count
        matchPages = hits
        matchCursor = 0
    }

    /** 跳到下一处命中所在的页 / 章节,循环查找,避免长文档搜索只显示计数却到不了命中位置。 */
    fun jumpMatch() {
        val hits = matchPages
        if (hits.isEmpty() || pages.isEmpty()) return
        val next = ((matchCursor % hits.size) + hits.size) % hits.size
        matchCursor = (next + 1) % hits.size
        val target = hits[next].coerceIn(0, pages.lastIndex)
        page = target
        if (mode != ReaderMode.Paged) {
            scope.launch {
                runCatching {
                    if (mode == ReaderMode.Novel) {
                        listState.scrollToItem(pages.getOrNull(target)?.chapterIndex ?: 0)
                    } else {
                        listState.scrollToItem(target)
                    }
                }
            }
        }
    }

    BackHandler {
        when {
            searchOpen -> searchOpen = false
            catalogOpen -> catalogOpen = false
            panelOpen -> panelOpen = false
            else -> onBack()
        }
    }

    val chapterStarts = remember(pages, chapters.size) { DocPager.chapterStarts(pages, chapters.size) }
    val activeChapterIndex = if (mode == ReaderMode.Novel) {
        firstVisible.coerceIn(0, (chapters.size - 1).coerceAtLeast(0))
    } else {
        pages.getOrNull(page.coerceIn(0, (pages.size - 1).coerceAtLeast(0)))?.chapterIndex ?: -1
    }
    val highlight = colors.primary.copy(alpha = 0.24f)
    val bodyFamily = if (serif) FontFamily.Serif else FontFamily.SansSerif
    val bodySize = (LinNasType.BODY * fontScale).sp
    val lineMul = lineHs[lineIdx.coerceIn(0, 2)]
    val progress = DocPager.progress(page.coerceIn(0, (pages.size - 1).coerceAtLeast(0)), pages.size)

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.ink)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // 顶部:返回 + 标题 + 书签 / 同批 / 搜索
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_back), stringResource(R.string.action_back), tint = colors.text, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(row.name, color = colors.text, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    stringResource(R.string.doc_reader) + " · " + (doc?.format ?: extOf(row.name).uppercase()) +
                        if (pages.isNotEmpty()) " · " + stringResource(R.string.doc_pages, pages.size) else "",
                    color = colors.textDim, fontSize = LinNasType.OVERLINE.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { toggleBookmark() }) {
                Icon(
                    painterResource(R.drawable.ic_star),
                    stringResource(if (bookmarked) R.string.doc_bookmarked else R.string.doc_bookmark),
                    tint = if (bookmarked) colors.primary else colors.textDim,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = { booklistOpen = true; newListName = ""; panelOpen = false }) {
                Icon(
                    painterResource(R.drawable.ic_library),
                    stringResource(if (inShelf) R.string.doc_in_shelf else R.string.doc_add_shelf) +
                        if (currentLists.isNotEmpty()) " · ${currentLists.size}" else "",
                    tint = if (inShelf) colors.primary else colors.textDim,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = { panelOpen = !panelOpen; catalogOpen = false; if (panelOpen) panelTab = 0 }) {
                Icon(painterResource(R.drawable.ic_list), stringResource(R.string.doc_siblings), tint = if (panelOpen && panelTab == 0) colors.primary else colors.textDim, modifier = Modifier.size(20.dp))
            }
            IconButton(onClick = { searchOpen = !searchOpen; catalogOpen = false }) {
                Icon(painterResource(R.drawable.ic_search), stringResource(R.string.doc_search), tint = if (searchOpen) colors.primary else colors.textDim, modifier = Modifier.size(20.dp))
            }
        }

        // 工具条:横向滚动,不挤占正文高度
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ToolChip(stringResource(R.string.doc_mode_scroll), mode == ReaderMode.Scroll) { mode = ReaderMode.Scroll }
            ToolChip(stringResource(R.string.doc_mode_novel), mode == ReaderMode.Novel) { mode = ReaderMode.Novel }
            ToolChip(stringResource(R.string.doc_mode_paged), mode == ReaderMode.Paged) { mode = ReaderMode.Paged }
            ToolChip("A-", false) { fontScale = (fontScale - 0.1f).coerceAtLeast(0.8f) }
            ToolChip("A+", false) { fontScale = (fontScale + 0.1f).coerceAtMost(1.7f) }
            ToolChip("${stringResource(R.string.doc_line_height)} ${"%.1f".format(lineMul)}", false) { lineIdx = (lineIdx + 1) % 3 }
            ToolChip(stringResource(if (serif) R.string.doc_font_serif else R.string.doc_font_sans), false) { serif = !serif }
            ToolChip(
                stringResource(
                    when (theme) {
                        PaperTheme.Paper -> R.string.doc_theme_paper
                        PaperTheme.Green -> R.string.doc_theme_green
                        PaperTheme.Sepia -> R.string.doc_theme_sepia
                        PaperTheme.Night -> R.string.doc_theme_night
                    },
                ),
                false,
            ) { theme = PaperTheme.values()[(theme.ordinal + 1) % PaperTheme.values().size] }
            ToolChip(stringResource(R.string.doc_catalog), catalogOpen) { catalogOpen = !catalogOpen }
            if (mode == ReaderMode.Paged) {
                ToolChip(stringResource(if (doublePage) R.string.doc_double_page else R.string.doc_single_page), doublePage) {
                    doublePage = !doublePage
                    page = page - (page % 2)
                }
            }
        }

        if (searchOpen) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.text.BasicTextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(color = colors.text, fontSize = LinNasType.BODY_SMALL.sp),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.primary),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(colors.surface)
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    decorationBox = { inner ->
                        if (keyword.isEmpty()) Text(stringResource(R.string.doc_search_hint), color = colors.textDim, fontSize = LinNasType.BODY_SMALL.sp)
                        inner()
                    },
                )
                if (keyword.isNotBlank()) {
                    Text(
                        if (matches > 0) stringResource(R.string.doc_matches, matches) else stringResource(R.string.doc_no_matches),
                        color = if (matches > 0) colors.primary else colors.textDim,
                        fontSize = LinNasType.OVERLINE.sp,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                    if (matchPages.isNotEmpty()) {
                        TextButton(onClick = { jumpMatch() }) {
                            Text(stringResource(R.string.doc_next_match), fontSize = LinNasType.OVERLINE.sp)
                        }
                    }
                }
            }
        }

        if (panelOpen) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).heightIn(max = 220.dp).clip(RoundedCornerShape(12.dp)).background(colors.surface)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ToolChip(stringResource(R.string.doc_siblings) + " " + rows.size, panelTab == 0) { panelTab = 0 }
                    ToolChip(stringResource(R.string.doc_shelf) + " " + bookLists.size, panelTab == 1) { panelTab = 1 }
                    ToolChip(stringResource(R.string.doc_bookmarks) + " " + bookmarks.size, panelTab == 2) { panelTab = 2 }
                }
                if (panelTab == 0) {
                    LazyColumn(Modifier.padding(bottom = 4.dp)) {
                        items(rows.size) { ri ->
                            val r = rows[ri]
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (ri == index) colors.surfaceHigh else colors.surface)
                                    .clickable { panelOpen = false; if (ri != index) reload(ri) }
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(extOf(r.name).uppercase(), color = colors.primary, fontSize = LinNasType.OVERLINE.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    r.name,
                                    color = colors.text, fontSize = LinNasType.CAPTION.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                                )
                            }
                        }
                    }
                } else if (panelTab == 1) {
                    if (activeList != null) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ToolChip(stringResource(R.string.doc_shelf), false) { activeListId = null }
                            Text(
                                activeList.name, color = colors.text, fontSize = LinNasType.CAPTION.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(start = 6.dp),
                            )
                            Text(
                                stringResource(R.string.doc_booklist_items, activeList.items.size),
                                color = colors.textDim, fontSize = LinNasType.OVERLINE.sp,
                            )
                        }
                        if (activeList.items.isEmpty()) {
                            Text(
                                stringResource(R.string.doc_booklist_empty),
                                color = colors.textDim, fontSize = LinNasType.CAPTION.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            )
                        } else {
                            LazyColumn(Modifier.padding(bottom = 4.dp)) {
                                items(activeList.items.size) { si ->
                                    val it = activeList.items[si]
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 4.dp, vertical = 1.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(if (it.vpath == row.vpath) colors.surfaceHigh else colors.surface)
                                            .clickable { openSaved(it) }
                                            .padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(it.name, color = colors.text, fontSize = LinNasType.CAPTION.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(
                                                stringResource(R.string.doc_progress, it.pct),
                                                color = colors.textDim, fontSize = LinNasType.OVERLINE.sp, maxLines = 1,
                                            )
                                        }
                                        IconButton(onClick = {
                                            persistLists(DocBookLists.remove(bookLists, activeList.id, it.vpath))
                                        }) {
                                            Icon(painterResource(R.drawable.ic_close), stringResource(R.string.doc_booklist_remove), tint = colors.textDim, modifier = Modifier.size(16.dp))
                                        }
                                    }
                                }
                            }
                        }
                    } else if (bookLists.isEmpty()) {
                        Text(
                            stringResource(R.string.doc_booklist_empty),
                            color = colors.textDim, fontSize = LinNasType.CAPTION.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                        )
                    } else {
                        LazyColumn(Modifier.padding(bottom = 4.dp)) {
                            items(bookLists.size) { li ->
                                val l = bookLists[li]
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp, vertical = 1.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (l.id == activeListId) colors.surfaceHigh else colors.surface)
                                        .clickable { activeListId = l.id }
                                        .padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(l.name, color = colors.text, fontSize = LinNasType.CAPTION.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            stringResource(R.string.doc_booklist_items, l.items.size) +
                                                if (DocBookLists.contains(l, row.vpath)) " · " + stringResource(R.string.doc_in_shelf) else "",
                                            color = if (DocBookLists.contains(l, row.vpath)) colors.primary else colors.textDim,
                                            fontSize = LinNasType.OVERLINE.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    IconButton(onClick = { deleteCandidate = l }) {
                                        Icon(painterResource(R.drawable.ic_trash_bin), stringResource(R.string.doc_booklist_delete), tint = colors.textDim, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                } else {
                    if (bookmarks.isEmpty()) {
                        Text(
                            stringResource(R.string.doc_empty_bookmarks),
                            color = colors.textDim, fontSize = LinNasType.CAPTION.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                        )
                    } else {
                        LazyColumn(Modifier.padding(bottom = 4.dp)) {
                            items(bookmarks.size) { si ->
                                val it = bookmarks[si]
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp, vertical = 1.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (it.vpath == row.vpath) colors.surfaceHigh else colors.surface)
                                        .clickable { openSaved(it) }
                                        .padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(it.name, color = colors.text, fontSize = LinNasType.CAPTION.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            stringResource(R.string.doc_progress, it.pct),
                                            color = colors.textDim, fontSize = LinNasType.OVERLINE.sp, maxLines = 1,
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            bookmarks = bookmarks.filter { x -> x.vpath != it.vpath }
                                            store.saveBookmarks(bookmarks)
                                        },
                                    ) {
                                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_close), tint = colors.textDim, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 正文区:左侧目录(窄屏可收起) + 右侧正文
        Row(Modifier.fillMaxWidth().weight(1f)) {
            if (catalogOpen) {
                DocTocSidebar(
                    chapters = chapters,
                    pages = pages,
                    chapterStarts = chapterStarts,
                    activeChapterIndex = activeChapterIndex,
                    mode = mode,
                    page = page,
                    progress = progress,
                    colors = colors,
                    onClose = { catalogOpen = false },
                    onJump = { ci, target ->
                        if (target >= 0) {
                            page = target
                            scope.launch {
                                if (mode == ReaderMode.Novel) {
                                    val chapterIdx = pages.getOrNull(target)?.chapterIndex ?: ci
                                    runCatching { listState.scrollToItem(chapterIdx) }
                                } else {
                                    runCatching { listState.scrollToItem(target) }
                                }
                            }
                        }
                    },
                )
            }
            Box(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 10.dp, vertical = 6.dp)) {
            when {
                loading -> CircularProgressIndicator(color = colors.primary, modifier = Modifier.align(Alignment.Center))
                error.isNotEmpty() -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.doc_error), color = colors.text, fontSize = LinNasType.BODY.sp, fontWeight = FontWeight.SemiBold)
                    Text(error, color = colors.textDim, fontSize = LinNasType.CAPTION.sp, modifier = Modifier.padding(top = 4.dp))
                    TextButton(onClick = { reload(index) }) { Text(stringResource(R.string.doc_retry)) }
                }
                doc != null && !doc!!.supported -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(painterResource(R.drawable.ic_doc), null, tint = colors.textDim, modifier = Modifier.size(34.dp))
                    Text(stringResource(R.string.doc_unsupported), color = colors.text, fontSize = LinNasType.BODY.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
                    Text(stringResource(R.string.doc_unsupported_hint), color = colors.textDim, fontSize = LinNasType.CAPTION.sp, modifier = Modifier.padding(top = 4.dp))
                }
                pages.isEmpty() -> Text(stringResource(R.string.doc_empty), color = colors.textDim, fontSize = LinNasType.BODY_SMALL.sp, modifier = Modifier.align(Alignment.Center))

                mode == ReaderMode.Paged -> {
                    val safe = page.coerceIn(0, pages.lastIndex)
                    val step = if (doublePage) 2 else 1
                    val shown = if (doublePage) listOfNotNull(pages.getOrNull(safe), pages.getOrNull(safe + 1)) else listOf(pages[safe])
                    Column(Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            shown.forEach { pg ->
                                Column(
                                    modifier = Modifier
                                        .weight(1f).fillMaxHeight()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(pageBg(theme, colors.surface, colors.surfaceHigh, colors.primary))
                                        .verticalScroll(rememberScrollState())
                                        .padding(horizontal = if (doublePage) 12.dp else 18.dp, vertical = 16.dp),
                                ) {
                                    PaperHead(doc!!, pg.page, pages.size)
                                    PaperPage(pg.title, pg.chapter, pg.text, keyword, highlight, bodySize, lineMul, bodyFamily, colors.text)
                                }
                            }
                        }
                        // 分页缩略条:只按需渲染可见页,几千页的长篇 TXT 也不卡。
                        LazyRow(
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            items(pages.size) { pi ->
                                val on = pi == safe || (doublePage && pi == safe + 1)
                                Column(
                                    modifier = Modifier
                                        .width(42.dp)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(if (on) colors.primary.copy(alpha = 0.16f) else colors.surface)
                                        .clickable { page = pi }
                                        .padding(vertical = 5.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Box(Modifier.width(24.dp).height(2.dp).background(if (on) colors.primary else colors.textDim.copy(alpha = 0.45f)))
                                    Spacer(Modifier.height(3.dp))
                                    Box(Modifier.width(20.dp).height(2.dp).background(if (on) colors.primary else colors.textDim.copy(alpha = 0.3f)))
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        "${pi + 1}",
                                        color = if (on) colors.primary else colors.textDim,
                                        fontSize = LinNasType.OVERLINE.sp,
                                        fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            TextButton(enabled = safe > 0, onClick = { page = (safe - step).coerceAtLeast(0) }) { Text(stringResource(R.string.doc_prev)) }
                            Text(
                                if (doublePage) stringResource(R.string.doc_double_page_of, safe + 1, safe + shown.size, pages.size)
                                else stringResource(R.string.doc_page_of, safe + 1, pages.size),
                                color = colors.text, fontSize = LinNasType.CAPTION.sp, fontWeight = FontWeight.SemiBold,
                            )
                            TextButton(enabled = safe + step <= pages.lastIndex, onClick = { page = (safe + step).coerceAtMost(pages.lastIndex) }) { Text(stringResource(R.string.doc_next)) }
                        }
                    }
                }

                mode == ReaderMode.Novel -> {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(chapters.size) { ci ->
                            val ch = chapters[ci]
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(pageBg(theme, colors.surface, colors.surfaceHigh, colors.primary))
                                    .padding(horizontal = 18.dp, vertical = 16.dp),
                            ) {
                                Text(
                                    ch.title.ifEmpty { "${ci + 1}" },
                                    color = colors.text, fontSize = (LinNasType.SUBTITLE * fontScale).sp, fontWeight = FontWeight.Bold, fontFamily = bodyFamily,
                                    modifier = Modifier.padding(bottom = 10.dp),
                                )
                                DocPager.paragraphs(ch.text).forEach { para ->
                                    Text(
                                        highlightText(para, keyword, highlight),
                                        color = colors.text,
                                        fontSize = bodySize,
                                        fontFamily = bodyFamily,
                                        lineHeight = (bodySize.value * lineMul).sp,
                                        modifier = Modifier.padding(bottom = 10.dp).then(if (DocPager.isDialog(para)) Modifier else Modifier.padding(start = 0.dp)),
                                    )
                                }
                            }
                        }
                    }
                }

                else -> {
                    LazyColumn(state = listState, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(pages.size, key = { pages[it].page }) { pi ->
                            val p = pages[pi]
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(pageBg(theme, colors.surface, colors.surfaceHigh, colors.primary))
                                    .padding(horizontal = 18.dp, vertical = 16.dp),
                            ) {
                                PaperHead(doc!!, p.page, pages.size)
                                PaperPage(p.title, p.chapter, p.text, keyword, highlight, bodySize, lineMul, bodyFamily, colors.text)
                            }
                        }
                        item { Spacer(Modifier.height(28.dp)) }
                    }
                }
            }
            }
        }

        // 底部:阅读进度文案 + 页码 + 细进度条
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.doc_progress_short),
                    color = colors.textDim,
                    fontSize = LinNasType.OVERLINE.sp,
                    maxLines = 1,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    if (mode == ReaderMode.Paged && pages.isNotEmpty()) {
                        stringResource(R.string.doc_page_of, page.coerceIn(0, pages.lastIndex) + 1, pages.size) + " · " + stringResource(R.string.doc_progress, progress)
                    } else {
                        stringResource(R.string.doc_progress, progress)
                    },
                    color = colors.textDim,
                    fontSize = LinNasType.OVERLINE.sp,
                    maxLines = 1,
                )
            }
            Box(Modifier.fillMaxWidth().padding(vertical = 3.dp).height(3.dp).clip(RoundedCornerShape(999.dp)).background(colors.surfaceHigh)) {
                Box(Modifier.fillMaxWidth(progress / 100f).height(3.dp).background(colors.primary))
            }
        }
    }

    if (booklistOpen) {
        LinAlertDialog(
            onDismissRequest = { booklistOpen = false },
            title = {
                Text(
                    stringResource(R.string.doc_booklist_manage),
                    color = colors.text,
                    fontSize = LinNasType.SUBTITLE.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        androidx.compose.foundation.text.BasicTextField(
                            value = newListName,
                            onValueChange = { if (it.length <= DocBookLists.NAME_MAX) newListName = it },
                            singleLine = true,
                            textStyle = androidx.compose.ui.text.TextStyle(color = colors.text, fontSize = LinNasType.BODY_SMALL.sp),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.primary),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(colors.surface)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            decorationBox = { inner ->
                                if (newListName.isEmpty()) {
                                    Text(
                                        stringResource(R.string.doc_booklist_new_hint),
                                        color = colors.textDim,
                                        fontSize = LinNasType.CAPTION.sp,
                                    )
                                }
                                inner()
                            },
                        )
                        TextButton(onClick = { createBooklist() }) {
                            Text(
                                stringResource(R.string.doc_booklist_create),
                                color = if (newListName.isBlank()) colors.textDim else colors.primary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    if (bookLists.isEmpty()) {
                        Text(
                            stringResource(R.string.doc_booklist_empty),
                            color = colors.textDim,
                            fontSize = LinNasType.CAPTION.sp,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    } else {
                        Column(
                            modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            bookLists.forEach { l ->
                                val joined = DocBookLists.contains(l, row.vpath)
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (joined) colors.primary.copy(alpha = 0.10f) else colors.surface)
                                        .padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            l.name,
                                            color = colors.text,
                                            fontSize = LinNasType.BODY_SMALL.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            stringResource(R.string.doc_booklist_items, l.items.size),
                                            color = colors.textDim,
                                            fontSize = LinNasType.OVERLINE.sp,
                                            maxLines = 1,
                                        )
                                    }
                                    TextButton(onClick = {
                                        if (joined) removeCurrentFromList(l) else addCurrentToList(l)
                                    }) {
                                        Text(
                                            stringResource(if (joined) R.string.doc_booklist_remove else R.string.doc_booklist_add),
                                            color = if (joined) colors.textDim else colors.primary,
                                            fontSize = LinNasType.CAPTION.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { booklistOpen = false }) {
                    Text(stringResource(R.string.action_close), color = colors.primary)
                }
            },
        )
    }

    deleteCandidate?.let { target ->
        LinAlertDialog(
            onDismissRequest = { deleteCandidate = null },
            title = {
                Text(
                    stringResource(R.string.doc_booklist_delete),
                    color = colors.text,
                    fontSize = LinNasType.SUBTITLE.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            },
            text = {
                Text(
                    stringResource(R.string.doc_booklist_delete_confirm, target.name),
                    color = colors.text,
                    fontSize = LinNasType.BODY_SMALL.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = { confirmDeleteList(target) }) {
                    Text(stringResource(R.string.doc_booklist_delete_ok), color = colors.primary, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteCandidate = null }) {
                    Text(stringResource(R.string.doc_booklist_cancel), color = colors.textDim)
                }
            },
        )
    }
}

/** 左侧目录侧栏:章节列表 + 底部阅读进度与页码(分页模式)。 */
@Composable
private fun DocTocSidebar(
    chapters: List<DocChapterData>,
    pages: List<DocPageData>,
    chapterStarts: IntArray,
    activeChapterIndex: Int,
    mode: ReaderMode,
    page: Int,
    progress: Int,
    colors: com.linnaspro.app.compose.LinNasColors,
    onClose: () -> Unit,
    onJump: (chapterIndex: Int, targetPage: Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .width(118.dp)
            .fillMaxHeight()
            .padding(start = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(colors.surface)
            .padding(vertical = 8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.doc_catalog),
                    color = colors.text,
                    fontSize = LinNasType.BODY_SMALL.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                Text(
                    stringResource(R.string.doc_catalog_count, chapters.size, pages.size),
                    color = colors.textDim,
                    fontSize = LinNasType.OVERLINE.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = onClose) {
                Icon(
                    painterResource(R.drawable.ic_close),
                    stringResource(R.string.doc_catalog),
                    tint = colors.textDim,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        if (chapters.isEmpty()) {
            Text(
                stringResource(R.string.doc_catalog_empty),
                color = colors.textDim,
                fontSize = LinNasType.OVERLINE.sp,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            )
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(chapters.size) { ci ->
                    val ch = chapters[ci]
                    val title = ch.title.ifEmpty { "${ci + 1}" }
                    val target = chapterStarts.getOrElse(ci) { -1 }
                    val on = ci == activeChapterIndex
                    val isVol = ch.level == 1
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                when {
                                    on -> colors.primary.copy(alpha = 0.14f)
                                    isVol -> colors.surfaceHigh
                                    else -> colors.surface
                                },
                            )
                            .clickable { onJump(ci, target) }
                            .padding(horizontal = 7.dp, vertical = 6.dp),
                    ) {
                        Text(
                            if (isVol) "◆ $title" else title,
                            color = if (on) colors.primary else colors.text,
                            fontSize = LinNasType.CAPTION.sp,
                            fontWeight = if (on || isVol) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (target >= 0) {
                            Text(
                                stringResource(R.string.doc_page_of, target + 1, pages.size),
                                color = colors.textDim,
                                fontSize = LinNasType.OVERLINE.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 2.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.doc_progress_short),
                    color = colors.textDim,
                    fontSize = LinNasType.OVERLINE.sp,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "$progress%",
                    color = colors.primary,
                    fontSize = LinNasType.OVERLINE.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.height(3.dp))
            Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(999.dp)).background(colors.surfaceHigh)) {
                Box(Modifier.fillMaxWidth(progress / 100f).height(3.dp).background(colors.primary))
            }
            if (mode == ReaderMode.Paged && pages.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    stringResource(R.string.doc_page_of, page.coerceIn(0, pages.lastIndex) + 1, pages.size),
                    color = colors.textDim,
                    fontSize = LinNasType.OVERLINE.sp,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun ToolChip(label: String, active: Boolean, onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (active) colors.primary.copy(alpha = 0.18f) else colors.surface)
            .clickable { onClick() }
            .padding(horizontal = 11.dp, vertical = 6.dp),
    ) {
        Text(
            label,
            color = if (active) colors.primary else colors.textDim,
            fontSize = LinNasType.CAPTION.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

private fun pageBg(theme: PaperTheme, surface: Color, surfaceHigh: Color, primary: Color): Color = when (theme) {
    PaperTheme.Paper -> surfaceHigh
    PaperTheme.Green -> primary.copy(alpha = 0.10f).compositeOver(surfaceHigh)
    PaperTheme.Sepia -> primary.copy(alpha = 0.18f).compositeOver(surfaceHigh)
    PaperTheme.Night -> surfaceHigh.copy(alpha = 0.55f).compositeOver(surface)
}

private fun Color.compositeOver(bg: Color): Color {
    val a = alpha
    return Color(
        red = red * a + bg.red * (1 - a),
        green = green * a + bg.green * (1 - a),
        blue = blue * a + bg.blue * (1 - a),
        alpha = 1f,
    )
}

@Composable
private fun PaperHead(doc: DocReadData, page: Int, total: Int) {
    val colors = LocalLinNasColors.current
    Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("LinNasPro", color = colors.textDim, fontSize = LinNasType.OVERLINE.sp, maxLines = 1)
        Text("${doc.format} · P.$page/$total", color = colors.textDim, fontSize = LinNasType.OVERLINE.sp, maxLines = 1)
    }
}

@Composable
private fun PaperPage(
    title: String,
    chapter: String,
    text: String,
    keyword: String,
    highlight: Color,
    bodySize: androidx.compose.ui.unit.TextUnit,
    lineMul: Float,
    family: FontFamily,
    textColor: Color,
) {
    val colors = LocalLinNasColors.current
    Text(title, color = textColor, fontSize = (bodySize.value * 1.4f).sp, fontWeight = FontWeight.Bold, fontFamily = family, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text(chapter, color = colors.textDim, fontSize = LinNasType.CAPTION.sp, modifier = Modifier.padding(top = 2.dp, bottom = 12.dp))
    DocPager.paragraphs(text).forEach { para ->
        Text(
            highlightText(para, keyword, highlight),
            color = textColor,
            fontSize = bodySize,
            fontFamily = family,
            lineHeight = (bodySize.value * lineMul).sp,
            modifier = Modifier.padding(bottom = 10.dp),
        )
    }
}

private fun highlightText(text: String, keyword: String, bg: Color): AnnotatedString {
    val k = keyword.trim()
    if (k.isEmpty()) return AnnotatedString(text)
    val lower = text.lowercase()
    val lk = k.lowercase()
    return buildAnnotatedString {
        append(text)
        var from = 0
        while (from <= lower.length) {
            val at = lower.indexOf(lk, from)
            if (at < 0) break
            addStyle(SpanStyle(background = bg), at, (at + k.length).coerceAtMost(text.length))
            from = at + k.length
        }
    }
}