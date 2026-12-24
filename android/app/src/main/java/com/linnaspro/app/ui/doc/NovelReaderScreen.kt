package com.linnaspro.app.ui.doc

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import com.linnaspro.app.DocReadData
import com.linnaspro.app.Haptics
import com.linnaspro.app.R
import com.linnaspro.app.Snack
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.ui.errtext.ErrorText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** 音量键翻页通道:Activity 的 dispatchKeyEvent 转发到这里,由阅读器按偏好消费。 */
object NovelReaderKeys {
    /** 阅读器处于可翻页状态(无抽屉、正文已就绪)时才消费音量键,抽屉打开时交还系统音量。 */
    @Volatile
    var accepts: Boolean = false

    private val _turns = MutableSharedFlow<Int>(extraBufferCapacity = 2)
    val turns: Flow<Int> = _turns

    fun turn(delta: Int): Boolean = _turns.tryEmit(delta)
}

private fun Context.findReaderActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** 查找可顺畅朗读的相邻段:按方向扫描当前章,再跨章。 */
private fun nearestReadable(
    chapters: List<ReaderChapter>,
    chapterIndex: Int,
    paraIndex: Int,
    zhOnly: Boolean,
    direction: Int,
): Pair<Int, Int>? {
    if (chapters.isEmpty() || direction == 0) return null
    var c = chapterIndex.coerceIn(0, chapters.lastIndex)
    var idx = paraIndex
    while (c in chapters.indices) {
        val ps = DocPager.paragraphs(chapters[c].text)
        while (idx in ps.indices) {
            if (!EpubImageMarkers.isImageParagraph(ps[idx]) && (!zhOnly || NovelLogic.containsCjk(ps[idx]))) return c to idx
            idx += direction
        }
        c += direction
        if (c in chapters.indices) {
            idx = if (direction > 0) 0 else DocPager.paragraphs(chapters[c].text).size - 1
        } else {
            return null
        }
    }
    return null
}

private fun highlightReading(text: String, keyword: String, rc: NovelReaderColors): AnnotatedString {
    val k = keyword.trim()
    if (k.isEmpty()) return AnnotatedString(text)
    val lower = text.lowercase()
    val lk = k.lowercase()
    if (lk.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        var from = 0
        while (from < text.length) {
            val at = lower.indexOf(lk, from)
            if (at < 0) {
                append(text.substring(from))
                break
            }
            if (at > from) append(text.substring(from, at))
            val end = (at + k.length).coerceAtMost(text.length)
            withStyle(SpanStyle(background = rc.hit, color = rc.text, fontWeight = FontWeight.Bold)) {
                append(text.substring(at, end))
            }
            from = end
            if (k.isEmpty()) break
        }
    }
}

/** 滚动模式章尾:提供明确的「下一章 / 全书完」落点,不用再绕道目录。 */
@Composable
private fun ChapterFoot(
    nextTitle: String,
    hasNext: Boolean,
    rc: NovelReaderColors,
    onNext: () -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(top = 18.dp, bottom = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier
                .width(42.dp)
                .height(1.dp)
                .background(rc.border),
        )
        if (hasNext) {
            val shape = RoundedCornerShape(50)
            Row(
                Modifier
                    .widthIn(max = 280.dp)
                    .clip(shape)
                    .background(rc.surface)
                    .border(1.dp, rc.border, shape)
                    .clickable { onNext() }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = stringResource(R.string.novel_next_chapter, nextTitle),
                    color = rc.accent,
                    fontSize = LinNasType.CAPTION.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(
                    painter = painterResource(R.drawable.ic_chevron),
                    contentDescription = null,
                    tint = rc.accent,
                    modifier = Modifier.size(13.dp),
                )
            }
        } else {
            Text(
                text = stringResource(R.string.novel_book_end),
                color = rc.sub,
                fontSize = LinNasType.CAPTION.sp,
            )
        }
    }
}

/** 滚动模式章首:提供「上一章」入口,和章尾「下一章」对称。 */
@Composable
private fun ChapterHeadPrev(
    prevTitle: String,
    rc: NovelReaderColors,
    onPrev: () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    Row(
        Modifier.padding(bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier
                .clip(shape)
                .background(rc.surface)
                .border(1.dp, rc.border, shape)
                .clickable { onPrev() }
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_chevron),
                contentDescription = null,
                tint = rc.accent,
                modifier = Modifier
                    .size(12.dp)
                    .graphicsLayer { rotationZ = 180f },
            )
            Text(
                text = stringResource(R.string.novel_prev_chapter, prevTitle),
                color = rc.accent,
                fontSize = LinNasType.CAPTION.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 260.dp),
            )
        }
    }
}

/** 正文段落:支持查找命中底色 / 当前命中高亮 / 听书段浅紫底 / 书签左侧强调条。 */
@Composable
private fun ParagraphText(
    text: String,
    style: TextStyle,
    rc: NovelReaderColors,
    gap: Int,
    keyword: String,
    isHit: Boolean,
    isTts: Boolean,
    isBookmarked: Boolean,
) {
    val shape = RoundedCornerShape(6.dp)
    val bg = when {
        isTts -> rc.tts
        isHit -> rc.hitCurrent
        else -> Color.Transparent
    }
    val padH = if (bg != Color.Transparent) 6.dp else 0.dp
    // 用 drawBehind 画书签左侧强调条,避免 Row + IntrinsicSize.Min 在长列表里双重测量导致滚动卡顿。
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (bg != Color.Transparent) Modifier.background(bg, shape) else Modifier)
            .drawBehind {
                if (isBookmarked) {
                    val vPad = 3.dp.toPx()
                    drawRoundRect(
                        color = rc.accent,
                        topLeft = Offset(2.dp.toPx(), vPad),
                        size = Size(3.dp.toPx(), (size.height - vPad * 2).coerceAtLeast(0f)),
                        cornerRadius = CornerRadius(1.5.dp.toPx()),
                    )
                }
            }
            .padding(vertical = (gap / 2f).dp, horizontal = padH)
            .padding(start = if (isBookmarked) 6.dp else 0.dp),
    ) {
        Text(
            text = highlightReading(text, keyword, rc),
            style = style,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = if (isBookmarked) 3.dp else 0.dp),
        )
    }
}

@Composable
private fun PageContent(
    vpath: String,
    page: DocPageData,
    pageStart: Int,
    chapterIndexFiltered: Int,
    chapterTitle: String,
    prefs: NovelReaderPrefs,
    rc: NovelReaderColors,
    style: TextStyle,
    chromeHidden: Boolean,
    keyword: String,
    hitChapter: Int,
    hitPara: Int,
    ttsChapter: Int,
    ttsPara: Int,
    bookmarkParas: Map<Int, Set<Int>>,
    modifier: Modifier = Modifier,
    onParaBounds: ((Int, Int, Rect) -> Unit)? = null,
) {
    val paras = remember(page.text) { DocPager.paragraphs(page.text) }
    val start = pageStart
    val ci = chapterIndexFiltered
    val title = chapterTitle.ifBlank { page.chapter }
    val topPad = if (chromeHidden) 10.dp else 92.dp
    val bottomPad = if (chromeHidden) 20.dp else 140.dp
    Column(
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = prefs.pageMargin.dp)
            .padding(top = topPad, bottom = bottomPad),
    ) {
        if (title.isNotBlank()) {
            Text(
                text = title,
                color = rc.sub,
                fontSize = LinNasType.CAPTION.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 12.dp),
            )
        }
        paras.forEachIndexed { i, p ->
            val absPara = start + i
            // 记录段落位置,供分页模式长按按落点定位书签段落(不影响点击/滚动手势)。
            val boundsModifier = if (onParaBounds != null) {
                Modifier.onGloballyPositioned { coords ->
                    onParaBounds(ci, absPara, coords.boundsInRoot())
                }
            } else {
                Modifier
            }
            Box(boundsModifier.fillMaxWidth()) {
                val imageId = EpubImageMarkers.assetId(p)
                if (imageId != null) {
                    EpubImageBlock(
                        assetId = imageId,
                        vpath = vpath,
                        rc = rc,
                        modifier = Modifier.padding(vertical = (prefs.paragraphGap / 2f).dp),
                    )
                } else {
                    ParagraphText(
                        text = p,
                        style = style,
                        rc = rc,
                        gap = prefs.paragraphGap,
                        keyword = keyword,
                        isHit = ci >= 0 && hitChapter == ci && hitPara == absPara,
                        isTts = ci >= 0 && ttsChapter == ci && ttsPara == absPara,
                        isBookmarked = ci >= 0 && bookmarkParas[ci]?.contains(absPara) == true,
                    )
                }
            }
        }
    }
}

@Composable
private fun RowScope.DockItem(
    iconRes: Int,
    label: String,
    active: Boolean,
    rc: NovelReaderColors,
    onClick: () -> Unit,
) {
    val interaction = rememberPressSource()
    val view = LocalView.current
    val tint = if (active) rc.accent else rc.text
    Column(
        modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .linPressScale(interaction, pressedScale = 0.9f)
            .clip(RoundedCornerShape(18.dp))
            .clickable(interactionSource = interaction, indication = null) {
                Haptics.tap(view)
                onClick()
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(19.dp),
        )
        Text(
            text = label,
            color = tint,
            fontSize = LinNasType.OVERLINE.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}

@Composable
private fun ReaderStatePage(
    title: String,
    rc: NovelReaderColors,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(rc.bg)
            .statusBarsPadding()
            .padding(horizontal = 16.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(52.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            NovelCircleButton(
                iconRes = R.drawable.ic_back,
                contentDescription = stringResource(R.string.action_back),
                onClick = onBack,
                size = 38.dp,
                container = rc.surface,
                tint = rc.text,
                borderColor = rc.border,
                iconSize = 17.dp,
            )
            Text(
                text = title,
                color = rc.text,
                fontSize = LinNasType.SUBTITLE.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        Box(
            Modifier
                .fillMaxSize()
                .navigationBarsPadding(),
            contentAlignment = Alignment.Center,
        ) {
            content()
        }
    }
}

/**
 * 小说阅读器:四主题、滚动/横排/竖排、悬浮进度条、6 项 dock 与统一底部抽屉。
 * [rows] / [initialIndex] 与旧文档阅读器一致;从书单打开时通常只有一本书。
 */
@Composable
fun NovelReaderScreen(
    rows: List<DocRow>,
    initialIndex: Int,
    load: suspend (String) -> DocReadData,
    onBack: () -> Unit,
    pushProgress: (String, NovelBookMeta) -> Unit = { _, _ -> },
    onSavedChanged: () -> Unit = {},
) {
    if (rows.isEmpty()) {
        onBack()
        return
    }
    val ctx = LocalContext.current
    val view = LocalView.current
    val res = ctx.resources
    val scope = rememberCoroutineScope()
    val store = remember { NovelStore(ctx, onSavedChanged) }
    val row = rows[initialIndex.coerceIn(0, rows.lastIndex)]
    val vpath = row.vpath
    val bookName = row.name
    val bookTitle = remember(bookName) { NovelLogic.titleOf(bookName) }
    val bookFormat = remember(bookName) { NovelLogic.formatOf(bookName) }
    val coverSeed = remember(vpath) { abs(vpath.hashCode()) }

    var prefs by remember { mutableStateOf(store.loadPrefs()) }
    val updatePrefs: (NovelReaderPrefs) -> Unit = { next ->
        prefs = next
        store.savePrefs(next)
    }
    val toast: (String) -> Unit = { msg ->
        Snack.show(ctx, msg)
    }

    var doc by remember { mutableStateOf<DocReadData?>(null) }
    var loading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    var unsupportedMsg by remember { mutableStateOf<String?>(null) }
    var reloadTick by remember { mutableIntStateOf(0) }
    var chapters by remember { mutableStateOf<List<ReaderChapter>>(emptyList()) }
    var pages by remember { mutableStateOf<List<DocPageData>>(emptyList()) }
    // 大文档的 chapters / pages / doc 不宜作为 remember/LaunchedEffect 的 key(数据类 equals 会比较整本书文本),
    // 统一用一个小版本号驱动依赖刷新。
    var dataVersion by remember { mutableIntStateOf(0) }
    var pageStarts by remember { mutableStateOf(IntArray(0)) }
    var currentChapter by remember { mutableIntStateOf(0) }
    var currentPara by remember { mutableIntStateOf(0) }
    var pageIndex by remember { mutableIntStateOf(0) }
    var chromeHidden by remember { mutableStateOf(false) }
    // 根容器在窗口内的位置 + 当前屏段落边界(键为 chapterIndex<<32 | para),用于分页长按定位段落。
    var rootOriginX by remember { mutableFloatStateOf(0f) }
    var rootOriginY by remember { mutableFloatStateOf(0f) }
    val paraBounds = remember { HashMap<Long, Rect>() }
    var drawer by remember { mutableStateOf<ReaderDrawer?>(null) }
    var appearanceSub by remember { mutableStateOf<AppearanceSub?>(null) }
    var autoScrolling by remember { mutableStateOf(false) }
    var bookmarks by remember { mutableStateOf<List<NovelBookmark>>(emptyList()) }
    var searchScopeBook by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchHits by remember { mutableStateOf<List<NovelSearchHit>>(emptyList()) }
    var hitChapter by remember { mutableIntStateOf(-1) }
    var hitPara by remember { mutableIntStateOf(-1) }
    var highlightKey by remember { mutableStateOf("") }
    var lastSaveAt by remember { mutableLongStateOf(0L) }
    var lastPct by remember { mutableIntStateOf(-1) }
    var lastLightTheme by remember {
        mutableStateOf(if (prefs.theme == NovelThemePref.Night) NovelThemePref.Paper else prefs.theme)
    }
    var gapJob by remember { mutableStateOf<Job?>(null) }
    var resumed by remember {
        mutableStateOf(
            (ctx.findReaderActivity() as? LifecycleOwner)?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) ?: true,
        )
    }

    // ---- 听书(系统 TTS)状态 ----
    val tts = remember { NovelTtsEngine(ctx) }
    var ttsChapter by remember { mutableIntStateOf(-1) }
    var ttsPara by remember { mutableIntStateOf(-1) }
    var ttsPlaying by remember { mutableStateOf(false) }
    // 听书定时关闭:audioSleepEnd 为 0 表示未开启;audioSleepLeft 仅用于倒计时展示。
    var audioSleepMinutes by remember { mutableIntStateOf(0) }
    var audioSleepEnd by remember { mutableLongStateOf(0L) }
    var audioSleepLeft by remember { mutableLongStateOf(0L) }

    val prefsRef by rememberUpdatedState(prefs)
    val chaptersRef by rememberUpdatedState(chapters)

    val systemDark = isSystemInDarkTheme()
    val effectiveTheme = if (prefs.themeFollowSystem) {
        if (systemDark) NovelThemePref.Night else NovelThemePref.Paper
    } else {
        prefs.theme
    }
    val rc = readerColors(effectiveTheme)

    // 让阅读主题同步到系统栏,避免纸白/夜间主题下状态栏割裂。
    SideEffect {
        val window = ctx.findReaderActivity()?.window
        if (window != null) {
            window.statusBarColor = rc.bg.toArgb()
            window.navigationBarColor = rc.bg.toArgb()
            val controller = WindowCompat.getInsetsController(window, view)
            val light = effectiveTheme != NovelThemePref.Night
            controller.isAppearanceLightStatusBars = light
            controller.isAppearanceLightNavigationBars = light
        }
    }

    DisposableEffect(vpath) {
        tts.start()
        onDispose {
            gapJob?.cancel()
            tts.stop()
            tts.shutdown()
        }
    }

    // 阅读常亮:仅在阅读页生效,退出时恢复系统默认熄屏策略。
    DisposableEffect(prefs.keepScreenOn) {
        view.keepScreenOn = prefs.keepScreenOn
        onDispose { view.keepScreenOn = false }
    }

    // 初次加载 / 重试:并行计算章节与分页,避免主线程卡顿。
    LaunchedEffect(vpath, reloadTick) {
        loading = true
        errorMsg = null
        unsupportedMsg = null
        doc = null
        chapters = emptyList()
        pages = emptyList()
        autoScrolling = false
        ttsPlaying = false
        ttsChapter = -1
        ttsPara = -1
        searchHits = emptyList()
        hitChapter = -1
        hitPara = -1
        highlightKey = ""
        try {
            val d = load(vpath)
            if (!d.supported) {
                unsupportedMsg = d.reason.ifBlank { res.getString(R.string.novel_reader_unsupported) }
                doc = d
                loading = false
                return@LaunchedEffect
            }
            val metaMap = store.loadMetas()
            val legacyMap = store.legacyProgress()
            // 章节 / 分页 / 页起始段落只依赖文档内容:命中缓存直接复用,大书再次进入不再重算。
            val paged = withContext(Dispatchers.Default) {
                DocPageCache.getOrBuild(DocPageCache.keyOf(vpath, d)) {
                    val ch = NovelLogic.readerChapters(d)
                    val pg = DocPager.pages(d)
                    // 一次遍历算出每页在所属章节内的起始段落下标,避免分页模式下反复重排章节段落。
                    val st = IntArray(pg.size)
                    var accPara = 0
                    var prevSrc = Int.MIN_VALUE
                    for (i in pg.indices) {
                        val item = pg[i]
                        if (item.chapterIndex != prevSrc) {
                            prevSrc = item.chapterIndex
                            accPara = 0
                        }
                        st[i] = accPara
                        accPara += DocPager.paragraphs(item.text).size.coerceAtLeast(1)
                    }
                    DocPagedDoc(ch, pg, st)
                }
            }
            val chs = paged.chapters
            val pgs = paged.pages
            val starts = paged.pageStarts
            paraBounds.clear()
            store.migrateLegacyBookmark(vpath, row.name)
            bookmarks = store.loadBookmarks().filter { it.vpath == vpath }

            val chapterMap = HashMap<Int, Int>()
            chs.forEachIndexed { i, ch -> chapterMap[ch.sourceIndex] = i }
            var ci = 0
            var para = 0
            var pgIdx = 0
            val meta = metaMap[vpath]
            if (meta != null && chs.isNotEmpty()) {
                val pos = NovelLogic.resolvePosition(
                    chapters = chs,
                    pages = pgs,
                    pageStarts = starts,
                    chapterBySource = chapterMap,
                    savedChapter = meta.chapter,
                    savedPara = meta.para,
                    savedMode = meta.mode,
                    targetPaged = prefs.readMode != NovelReadMode.Scroll,
                    savedPct = meta.pct,
                )
                ci = pos.chapter
                para = pos.para
                pgIdx = pos.page
            } else if (chs.isNotEmpty()) {
                val fallback = legacyMap[vpath]
                val pct = fallback?.pct ?: 0
                if (pct > 0) {
                    ci = ((pct.toFloat() / 100f) * chs.size).toInt().coerceIn(0, chs.lastIndex)
                }
                val maxPara = (DocPager.paragraphs(chs.getOrNull(ci)?.text.orEmpty()).size - 1).coerceAtLeast(0)
                para = 0.coerceIn(0, maxPara)
                if (pgs.isNotEmpty()) {
                    pgIdx = NovelLogic.pageForChapter(pgs, chs.getOrNull(ci)?.sourceIndex ?: 0, 0)
                    val pg = pgs[pgIdx]
                    val found = chs.indexOfFirst { it.sourceIndex == pg.chapterIndex }
                    if (found >= 0) ci = found
                }
            }
            doc = d
            chapters = chs
            pages = pgs
            pageStarts = starts
            currentChapter = ci
            currentPara = para
            pageIndex = pgIdx
            lastSaveAt = System.currentTimeMillis()
            lastPct = -1
            dataVersion += 1
            loading = false
        } catch (e: Exception) {
            // 统一错误文案层:超时 / 断网 / 服务端异常给出可读提示,原始异常只进日志。
            errorMsg = ErrorText.reason(ctx, e)
            loading = false
        }
    }

    val readerConf = LocalConfiguration.current
    // 平板 / 折叠屏展开态横屏:横排模式自动双页,避免单栏长行撑满整块屏幕;手机仍由用户设置决定。
    val doublePaged = prefs.readMode == NovelReadMode.Horizontal && NovelLogic.autoDoublePage(
        isTablet = readerConf.smallestScreenWidthDp >= 600,
        landscape = readerConf.orientation == Configuration.ORIENTATION_LANDSCAPE,
        preferDouble = prefs.doublePage,
    )
    val spreadCount = if (doublePaged) (pages.size + 1) / 2 else pages.size
    val pagerState = rememberPagerState(initialPage = 0) { spreadCount }
    /** 实际页下标 → Pager 页下标(双页时一屏两页)。 */
    val spreadOf: (Int) -> Int = { pg -> if (doublePaged) (pg.coerceAtLeast(0) / 2) else pg }
    /** 双页时把实际页下标对齐到所在屏的起始页(偶数页)。 */
    val spreadBaseOf: (Int) -> Int = { pg ->
        val safe = pg.coerceIn(0, max(0, pages.lastIndex))
        if (doublePaged) safe - (safe % 2) else safe
    }
    // 滚动模式在首段前插入「上一章」项,列表下标需整体后移一位。
    val chapterHeadOffset = if (currentChapter > 0) 1 else 0
    val listState = remember(currentChapter, dataVersion) {
        LazyListState((currentPara + chapterHeadOffset).coerceAtLeast(0))
    }
    val paras = remember(currentChapter, dataVersion) {
        DocPager.paragraphs(chapters.getOrNull(currentChapter)?.text.orEmpty())
    }
    val pageStartPara = pageStarts.getOrElse(pageIndex) { 0 }
    val chapterBySource = remember(dataVersion) {
        val m = HashMap<Int, Int>()
        chapters.forEachIndexed { i, ch -> m[ch.sourceIndex] = i }
        m
    }
    val chapterFirstPage = remember(dataVersion) {
        val m = HashMap<Int, Int>()
        pages.forEachIndexed { i, pg -> if (pg.chapterIndex !in m) m[pg.chapterIndex] = i }
        m
    }
    val pagedChapter = pages.getOrNull(pageIndex)?.let { chapterBySource[it.chapterIndex] } ?: -1
    val readableChapter = if (prefs.readMode == NovelReadMode.Scroll) currentChapter else {
        if (pagedChapter >= 0) pagedChapter else currentChapter
    }
    val readablePara = if (prefs.readMode == NovelReadMode.Scroll) currentPara else pageStartPara
    val currentPct = if (prefs.readMode == NovelReadMode.Scroll) {
        NovelLogic.progressPercent(currentChapter, chapters.size, currentPara, paras.size.coerceAtLeast(1))
    } else {
        NovelLogic.pagePercent(pageIndex, pages.size)
    }
    val bookmarkParas: Map<Int, Set<Int>> = remember(bookmarks, dataVersion) {
        val map = HashMap<Int, MutableSet<Int>>()
        bookmarks.forEach { bm ->
            val ci = NovelLogic.bookmarkChapterIndex(chapters, bm)
            if (ci >= 0) map.getOrPut(ci) { HashSet() }.add(bm.para)
        }
        map
    }
    // 分页模式下切换页面时,同时同步当前章节与页内起始段落。
    val applyPage: (Int) -> Unit = { rawPg ->
        val pg = spreadBaseOf(rawPg)
        if (pg in pages.indices) {
            pageIndex = pg
            val page = pages[pg]
            chapterBySource[page.chapterIndex]?.let { currentChapter = it }
            currentPara = pageStarts.getOrElse(pg) { 0 }
            paraBounds.clear()
        }
    }

    // ---- 进度持久化 ----
    val persistProgress: () -> Unit = {
        val d = doc
        if (d != null && chapters.isNotEmpty() && !loading) {
            val now = System.currentTimeMillis()
            val pct = currentPct
            val savedPara = if (prefs.readMode == NovelReadMode.Scroll) currentPara else pageIndex
            val meta = NovelBookMeta(
                chapter = currentChapter,
                para = savedPara,
                pct = pct,
                chapterTitle = chapters.getOrNull(currentChapter)?.title.orEmpty(),
                at = now,
                words = d.words,
                chapterCount = chapters.size,
                mode = prefs.readMode.name,
            )
            store.saveMeta(vpath, meta)
            // 同步到服务端(失败静默,本机进度不受影响);下次打开 / 返回书架会再合并远端更新。
            pushProgress(vpath, meta)
            if (lastPct >= 0 && resumed) {
                val secs = ((now - lastSaveAt) / 1000L).coerceAtLeast(0L)
                if (secs > 0L) store.recordReading(lastPct, pct, d.words, secs, now)
            }
            lastSaveAt = now
            lastPct = pct
        }
    }
    val latestPersist by rememberUpdatedState(persistProgress)

    LaunchedEffect(currentChapter, currentPara, pageIndex, prefs.readMode, dataVersion) {
        if (doc == null || chapters.isEmpty()) return@LaunchedEffect
        delay(500)
        latestPersist()
    }
    LaunchedEffect(dataVersion, resumed) {
        if (doc == null || chapters.isEmpty() || !resumed) return@LaunchedEffect
        while (isActive) {
            delay(15000)
            latestPersist()
        }
    }
    LaunchedEffect(resumed) {
        if (resumed) {
            // 回到前台重新计时,后台停留不会被算进阅读时长。
            lastSaveAt = System.currentTimeMillis()
        }
    }
    DisposableEffect(vpath) {
        val obs = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> resumed = true
                Lifecycle.Event.ON_PAUSE -> {
                    // 退到后台或跳到其它 Activity:先落盘进度并暂停听书/自动滚动,后台时间不计入阅读时长。
                    latestPersist()
                    autoScrolling = false
                    if (ttsPlaying) {
                        gapJob?.cancel()
                        tts.stop()
                        ttsPlaying = false
                    }
                    resumed = false
                }
                else -> Unit
            }
        }
        val activity = ctx.findReaderActivity() as? LifecycleOwner
        activity?.lifecycle?.addObserver(obs)
        onDispose { activity?.lifecycle?.removeObserver(obs) }
    }
    DisposableEffect(vpath) {
        onDispose { latestPersist() }
    }
    DisposableEffect(drawer, loading, dataVersion, chapters.isEmpty()) {
        NovelReaderKeys.accepts = drawer == null && !loading && dataVersion > 0 && chapters.isNotEmpty()
        onDispose { NovelReaderKeys.accepts = false }
    }

    // ---- 章节入场淡入 ----
    val chapterAnim = remember { Animatable(1f) }
    LaunchedEffect(currentChapter, prefs.chapterAnim) {
        if (prefs.chapterAnim) {
            chapterAnim.snapTo(0f)
            chapterAnim.animateTo(1f, tween(240))
        } else {
            chapterAnim.snapTo(1f)
        }
    }

    // ---- 翻页 / 跳转动作 ----
    val changeMode: (NovelReadMode) -> Unit = { mode ->
        if (mode != prefs.readMode) {
            autoScrolling = false
            if (chapters.isNotEmpty() && pages.isNotEmpty()) {
                if (mode == NovelReadMode.Scroll) {
                    val pg = pages.getOrNull(pageIndex)
                    if (pg != null) {
                        val ci = chapterBySource[pg.chapterIndex]
                        if (ci != null) currentChapter = ci
                    }
                    currentPara = pageStartPara
                    val targetPara = currentPara
                    scope.launch { listState.scrollToItem((targetPara + chapterHeadOffset).coerceAtLeast(0)) }
                } else {
                    val src = chapters.getOrNull(currentChapter)?.sourceIndex ?: 0
                    val target = NovelLogic.pageForChapter(pages, src, currentPara)
                        .coerceIn(0, max(0, pages.lastIndex))
                    applyPage(target)
                    scope.launch { pagerState.scrollToPage(spreadOf(target)) }
                }
            }
            updatePrefs(prefs.copy(readMode = mode))
        }
    }

    val goToChapter: (Int) -> Unit = go@{ raw ->
        if (chapters.isEmpty()) return@go
        val target = raw.coerceIn(0, chapters.lastIndex)
        val same = target == currentChapter
        hitChapter = -1
        hitPara = -1
        highlightKey = ""
        currentChapter = target
        currentPara = 0
        if (prefs.readMode == NovelReadMode.Scroll && same) {
            scope.launch { listState.scrollToItem(chapterHeadOffset) }
        }
        if (prefs.readMode != NovelReadMode.Scroll) {
            val src = chapters.getOrNull(target)?.sourceIndex ?: 0
            val pg = chapterFirstPage[src] ?: NovelLogic.pageForChapter(pages, src, 0)
            val clamped = pg.coerceIn(0, max(0, pages.lastIndex))
            applyPage(clamped)
            if (pages.isNotEmpty()) scope.launch { pagerState.scrollToPage(spreadOf(clamped)) }
        }
    }

    val goToPosition: (Int, Int) -> Unit = pos@{ ci, para ->
        if (chapters.isEmpty()) return@pos
        val targetC = ci.coerceIn(0, chapters.lastIndex)
        val maxPara = (DocPager.paragraphs(chapters[targetC].text).size - 1).coerceAtLeast(0)
        val targetP = para.coerceIn(0, maxPara)
        if (targetC == currentChapter) {
            currentPara = targetP
            if (prefs.readMode == NovelReadMode.Scroll) {
                scope.launch { listState.scrollToItem((targetP + chapterHeadOffset).coerceAtLeast(0)) }
            }
        } else {
            currentChapter = targetC
            currentPara = targetP
        }
        if (prefs.readMode != NovelReadMode.Scroll && pages.isNotEmpty()) {
            val pg = NovelLogic.pageForChapter(pages, chapters[targetC].sourceIndex, targetP)
                .coerceIn(0, pages.lastIndex)
            applyPage(pg)
            currentPara = targetP
            scope.launch { pagerState.scrollToPage(spreadOf(pg)) }
        }
    }
    // 给 TTS 回调使用的最新版定位函数(朗读自动跟随)。
    val goToPositionRef by rememberUpdatedState(goToPosition)

    val turnPage: (Int) -> Unit = turn@{ delta ->
        if (delta == 0 || chapters.isEmpty()) return@turn
        if (prefs.readMode == NovelReadMode.Scroll) {
            scope.launch {
                val viewport = listState.layoutInfo.viewportSize.height.coerceAtLeast(1)
                val consumed = listState.scrollBy(viewport * 0.86f * delta)
                if (delta > 0 && abs(consumed) < 4f) {
                    if (currentChapter < chapters.lastIndex) goToChapter(currentChapter + 1)
                } else if (delta < 0 && abs(consumed) < 4f) {
                    if (currentChapter > 0) goToChapter(currentChapter - 1)
                }
            }
        } else {
            val target = if (doublePaged) {
                spreadBaseOf(pageIndex) + delta * 2
            } else {
                pageIndex + delta
            }
            if (target in pages.indices) {
                applyPage(target)
                scope.launch { pagerState.scrollToPage(spreadOf(target)) }
            } else if (chapters.isNotEmpty()) {
                // 只在确实还有相邻章节时跳转,首尾页不再触发无意义重载。
                val nextCh = currentChapter + delta
                if (nextCh in chapters.indices) goToChapter(nextCh)
            }
        }
    }

    // ---- 分页状态同步(横排 / 竖排,双页按屏映射) ----
    LaunchedEffect(pagerState, dataVersion, prefs.readMode, doublePaged) {
        if (prefs.readMode == NovelReadMode.Scroll || pages.isEmpty()) return@LaunchedEffect
        val target = spreadOf(pageIndex.coerceIn(0, pages.lastIndex)).coerceIn(0, max(0, spreadCount - 1))
        if (pagerState.currentPage != target) pagerState.scrollToPage(target)
        snapshotFlow { pagerState.currentPage }.collect { spread ->
            val base = if (doublePaged) (spread * 2).coerceIn(0, pages.lastIndex) else spread
            if (doublePaged) {
                // 同屏两页视作同一页,不重复 applyPage。
                if (pageIndex / 2 != base / 2) applyPage(base)
            } else if (base != pageIndex) {
                applyPage(base)
            }
        }
    }

    // ---- 滚动位置 → 当前段落下标 ----
    LaunchedEffect(listState, currentChapter, prefs.readMode, dataVersion) {
        if (prefs.readMode != NovelReadMode.Scroll) return@LaunchedEffect
        val maxIdx = (DocPager.paragraphs(chapters.getOrNull(currentChapter)?.text.orEmpty()).size - 1).coerceAtLeast(0)
        snapshotFlow { listState.firstVisibleItemIndex }.collect { idx ->
            val v = (idx - chapterHeadOffset).coerceIn(0, maxIdx)
            if (v != currentPara) currentPara = v
        }
    }

    // ---- 自动滚动(打开抽屉时暂停,关闭后继续) ----
    LaunchedEffect(autoScrolling, drawer, prefs.readMode, prefs.autoScrollSpeed, currentChapter, resumed) {
        if (!autoScrolling || drawer != null || !resumed || prefs.readMode != NovelReadMode.Scroll) return@LaunchedEffect
        while (isActive) {
            delay(32)
            val speed = prefsRef.autoScrollSpeed.coerceIn(NovelReaderPrefs.SPEED_MIN, NovelReaderPrefs.SPEED_MAX)
            listState.scrollBy(speed * 0.032f)
            if (listState.layoutInfo.totalItemsCount > 0 && !listState.canScrollForward) {
                if (currentChapter < chaptersRef.lastIndex) {
                    goToChapter(currentChapter + 1)
                } else {
                    autoScrolling = false
                }
                return@LaunchedEffect
            }
        }
    }

    // ---- 书签动作 ----
    val addBookmarkAt: (Int, Int) -> Boolean = { ci, para ->
        if (chapters.isEmpty() || ci !in chapters.indices) {
            false
        } else {
            val title = chapters[ci].title
            val pCount = DocPager.paragraphs(chapters[ci].text).size.coerceAtLeast(1)
            val safePara = para.coerceIn(0, pCount - 1)
            val pct = if (prefs.readMode == NovelReadMode.Scroll) {
                NovelLogic.progressPercent(ci, chapters.size, safePara, pCount)
            } else {
                currentPct
            }
            val added = store.addBookmark(
                vpath = vpath,
                bookName = row.name,
                chapter = title,
                snippet = NovelLogic.snippetAt(chapters, ci, safePara),
                para = safePara,
                pct = pct,
                chapterIndex = ci,
            )
            bookmarks = store.loadBookmarks().filter { it.vpath == vpath }
            toast(res.getString(if (added != null) R.string.novel_bookmark_added else R.string.novel_bookmark_exists))
            added != null
        }
    }
    val toggleBookmarkAt: (Int, Int) -> Unit = toggleAt@{ rawCi, rawPara ->
        if (chapters.isEmpty() || rawCi !in chapters.indices) return@toggleAt
        val pCount = DocPager.paragraphs(chapters[rawCi].text).size.coerceAtLeast(1)
        val para = rawPara.coerceIn(0, pCount - 1)
        val existing = store.loadBookmarks().firstOrNull {
            it.vpath == vpath && NovelLogic.bookmarkChapterIndex(chapters, it) == rawCi && it.para == para
        }
        if (existing != null) {
            store.removeBookmark(existing.id)
            bookmarks = store.loadBookmarks().filter { it.vpath == vpath }
            toast(res.getString(R.string.novel_bookmark_removed))
        } else {
            addBookmarkAt(rawCi, para)
        }
    }
    val toggleBookmarkCurrent: () -> Unit = {
        toggleBookmarkAt(readableChapter, readablePara)
    }
    /** 长按:滚动模式用当前段落;分页模式按按压纵坐标命中最近段落(双页也能区分左右页章节)。 */
    val longPressAt: (Offset) -> Unit = lp@{ off ->
        if (chapters.isEmpty()) return@lp
        if (prefs.readMode == NovelReadMode.Scroll || paraBounds.isEmpty()) {
            toggleBookmarkCurrent()
            return@lp
        }
        val x = off.x + rootOriginX
        val y = off.y + rootOriginY
        var bestKey = 0L
        var bestDist = Float.MAX_VALUE
        var found = false
        // 优先在与按压点同列(双页分左右页、Pager 预组合的邻页)的段落里找纵向最近项。
        for ((k, r) in paraBounds) {
            if (x < r.left - 24f || x > r.right + 24f) continue
            val d = when {
                y < r.top -> r.top - y
                y > r.bottom -> y - r.bottom
                else -> 0f
            }
            if (d < bestDist) {
                bestDist = d
                bestKey = k
                found = true
            }
        }
        if (!found) {
            for ((k, r) in paraBounds) {
                val d = when {
                    y < r.top -> r.top - y
                    y > r.bottom -> y - r.bottom
                    else -> 0f
                }
                if (d < bestDist) {
                    bestDist = d
                    bestKey = k
                    found = true
                }
            }
        }
        if (found) {
            val ci = (bestKey ushr 32).toInt()
            val para = bestKey.toInt()
            if (ci in chapters.indices) {
                toggleBookmarkAt(ci, para)
                return@lp
            }
        }
        toggleBookmarkCurrent()
    }
    val jumpToBookmark: (NovelBookmark) -> Unit = jump@{ bm ->
        if (chapters.isEmpty()) return@jump
        // Web 来源书签没有章节下标记号(只有 pct):优先按百分比换算到对应页,再落到章节 / 段。
        val hasAnchor = bm.chapterIndex in chapters.indices || bm.chapter.isNotBlank()
        var targetC: Int
        var targetP: Int
        var pctPage = -1
        if (!hasAnchor && pages.isNotEmpty()) {
            pctPage = NovelLogic.pageForPercent(pages, bm.pct)
            val page = pages[pctPage]
            targetC = (chapterBySource[page.chapterIndex] ?: 0).coerceIn(0, chapters.lastIndex)
            val pCount = DocPager.paragraphs(chapters[targetC].text).size.coerceAtLeast(1)
            targetP = pageStarts.getOrElse(pctPage) { 0 }.coerceIn(0, pCount - 1)
        } else {
            val found = NovelLogic.bookmarkChapterIndex(chapters, bm)
            targetC = found.coerceIn(0, chapters.lastIndex)
            val pCount = DocPager.paragraphs(chapters[targetC].text).size.coerceAtLeast(1)
            targetP = bm.para.coerceIn(0, pCount - 1)
        }
        hitChapter = targetC
        hitPara = targetP
        highlightKey = ""
        if (prefs.readMode == NovelReadMode.Scroll) {
            goToPosition(targetC, targetP)
        } else {
            val pg = if (pages.isNotEmpty()) {
                if (pctPage >= 0) {
                    pctPage.coerceIn(0, pages.lastIndex)
                } else if (targetP == 0 && bm.pct > 0) {
                    // 从书架创建的书签只有百分比(para=0):分页模式下按百分比反算页码更准确。
                    ((bm.pct.toLong() * pages.size - 1L) / 100L).toInt().coerceIn(0, pages.lastIndex)
                } else {
                    NovelLogic.pageForChapter(pages, chapters[targetC].sourceIndex, targetP)
                        .coerceIn(0, pages.lastIndex)
                }
            } else 0
            applyPage(pg)
            currentPara = targetP
            if (pages.isNotEmpty()) scope.launch { pagerState.scrollToPage(spreadOf(pg)) }
        }
    }

    // ---- 查找 ----
    val jumpToHit: (NovelSearchHit, String) -> Unit = { hit, kw ->
        if (chapters.isNotEmpty()) {
            val ci = hit.chapterIndex.coerceIn(0, chapters.lastIndex)
            highlightKey = kw
            hitChapter = ci
            hitPara = hit.paraIndex
            if (prefs.readMode == NovelReadMode.Scroll) {
                if (ci != currentChapter) {
                    currentChapter = ci
                    currentPara = hit.paraIndex.coerceAtLeast(0)
                } else {
                    currentPara = hit.paraIndex.coerceAtLeast(0)
                    scope.launch { listState.scrollToItem((hit.paraIndex.coerceAtLeast(0) + chapterHeadOffset).coerceAtLeast(0)) }
                }
            } else if (pages.isNotEmpty()) {
                val pg = NovelLogic.pageForChapter(pages, chapters[ci].sourceIndex, hit.paraIndex)
                    .coerceIn(0, pages.lastIndex)
                applyPage(pg)
                currentPara = hit.paraIndex.coerceAtLeast(0)
                scope.launch { pagerState.scrollToPage(spreadOf(pg)) }
            }
        }
        drawer = null
        chromeHidden = false
    }
    LaunchedEffect(searchScopeBook, searchQuery, drawer, dataVersion, currentChapter) {
        if (drawer != ReaderDrawer.Search) return@LaunchedEffect
        val q = searchQuery
        if (q.trim().isEmpty()) {
            searchHits = emptyList()
            return@LaunchedEffect
        }
        delay(220)
        val chs = chapters
        val ci = currentChapter
        val hits = withContext(Dispatchers.Default) {
            if (searchScopeBook) {
                NovelLogic.searchBook(chs, q)
            } else {
                NovelLogic.searchChapter(
                    chs.getOrNull(ci)?.text.orEmpty(),
                    q,
                    ci,
                    chs.getOrNull(ci)?.title.orEmpty(),
                )
            }
        }
        if (searchQuery == q && drawer == ReaderDrawer.Search) searchHits = hits
    }

    // ---- 进度条拖动 ----
    var dragPct by remember { mutableStateOf<Float?>(null) }
    val seekTo: (Float) -> Unit = seek@{ raw ->
        val f = raw.coerceIn(0f, 1f)
        if (prefs.readMode == NovelReadMode.Scroll) {
            if (chapters.isEmpty()) return@seek
            val pos = f * chapters.size
            val ci = pos.toInt().coerceIn(0, chapters.lastIndex)
            val inner = (pos - ci).coerceIn(0f, 1f)
            val pCount = DocPager.paragraphs(chapters[ci].text).size.coerceAtLeast(1)
            val para = ((pCount - 1) * inner).roundToInt().coerceIn(0, pCount - 1)
            hitChapter = -1
            hitPara = -1
            highlightKey = ""
            goToPosition(ci, para)
        } else {
            if (pages.isEmpty()) return@seek
            val idx = ((pages.size - 1) * f).roundToInt().coerceIn(0, pages.lastIndex)
            applyPage(idx)
            scope.launch { pagerState.scrollToPage(spreadOf(idx)) }
        }
    }

    // ---- 听书动作 ----
    /** 从指定章节 / 段落 / 段内字符偏移开始朗读(用于暂停续播与 ±15 秒跳转)。 */
    val speakAt: (Int, Int, Int) -> Unit = speakAt@{ ci, pi, offset ->
        val p = prefs
        if (chapters.isEmpty() || ci !in chapters.indices) return@speakAt
        if (tts.state != NovelTtsState.Ready) {
            toast(res.getString(R.string.novel_audio_unavailable_playing))
            return@speakAt
        }
        val ps = DocPager.paragraphs(chapters[ci].text)
        var usePi = pi
        while (usePi in ps.indices && EpubImageMarkers.isImageParagraph(ps[usePi])) usePi++
        if (usePi !in ps.indices) {
            ttsPlaying = false
            return@speakAt
        }
        val text = ps.getOrNull(usePi).orEmpty()
        if (text.isBlank()) {
            ttsPlaying = false
            return@speakAt
        }
        val off = if (usePi == pi) offset.coerceIn(0, max(0, text.length - 1)) else 0
        gapJob?.cancel()
        val ok = tts.speak(text.substring(off), p.audioRate, p.audioZhOnly, startOffset = off)
        if (ok) {
            ttsChapter = ci
            ttsPara = usePi
            ttsPlaying = true
            if (p.audioAutoFollow) goToPositionRef(ci, usePi)
        } else {
            ttsPlaying = false
            toast(res.getString(R.string.novel_audio_unavailable_playing))
        }
    }
    val startSpeaking: (Int, Int) -> Unit = speak@{ ci, pi ->
        val p = prefs
        if (chapters.isEmpty()) return@speak
        if (tts.state != NovelTtsState.Ready) {
            toast(res.getString(R.string.novel_audio_unavailable_playing))
            return@speak
        }
        val target = nearestReadable(chapters, ci, pi, p.audioZhOnly, 1)
        if (target == null) {
            ttsPlaying = false
            return@speak
        }
        speakAt(target.first, target.second, 0)
    }
    val stopSpeaking: () -> Unit = {
        gapJob?.cancel()
        tts.stop()
        tts.resetPosition()
        ttsPlaying = false
        ttsPara = -1
        ttsChapter = -1
        audioSleepMinutes = 0
        audioSleepEnd = 0L
        audioSleepLeft = 0L
    }
    val stopSpeakingRef by rememberUpdatedState(stopSpeaking)
    val setAudioSleep: (Int) -> Unit = sleep@{ minutes ->
        if (minutes <= 0) {
            audioSleepMinutes = 0
            audioSleepEnd = 0L
            audioSleepLeft = 0L
            return@sleep
        }
        val ms = minutes * 60_000L
        audioSleepMinutes = minutes
        audioSleepEnd = System.currentTimeMillis() + ms
        audioSleepLeft = ms
    }
    // 听书定时:每分钟仅更新倒计时文案,到点自动停止。
    LaunchedEffect(audioSleepEnd) {
        while (audioSleepEnd > 0L) {
            val remain = audioSleepEnd - System.currentTimeMillis()
            if (remain <= 0L) {
                audioSleepLeft = 0L
                audioSleepEnd = 0L
                audioSleepMinutes = 0
                stopSpeakingRef()
                toast(res.getString(R.string.novel_audio_sleep_done))
                break
            }
            audioSleepLeft = remain
            delay(500)
        }
    }
    SideEffect {
        tts.onDone = done@{
            val p = prefsRef
            val c = ttsChapter
            val pi = ttsPara
            if (c < 0 || pi < 0) {
                ttsPlaying = false
                return@done
            }
            val nxt = nearestReadable(chaptersRef, c, pi + 1, p.audioZhOnly, 1)
            if (nxt == null) {
                ttsPlaying = false
                tts.resetPosition()
                ttsChapter = -1
                ttsPara = -1
                audioSleepMinutes = 0
                audioSleepEnd = 0L
                audioSleepLeft = 0L
                return@done
            }
            gapJob?.cancel()
            gapJob = scope.launch {
                val gapMs = p.audioGap * 500L
                if (gapMs > 0) delay(gapMs)
                val ps = DocPager.paragraphs(chaptersRef.getOrNull(nxt.first)?.text.orEmpty())
                val text = ps.getOrNull(nxt.second).orEmpty()
                if (text.isBlank() || tts.state != NovelTtsState.Ready) {
                    ttsPlaying = false
                    return@launch
                }
                val ok = tts.speak(text, p.audioRate, p.audioZhOnly)
                if (ok) {
                    ttsChapter = nxt.first
                    ttsPara = nxt.second
                    ttsPlaying = true
                    if (p.audioAutoFollow) goToPositionRef(nxt.first, nxt.second)
                } else {
                    ttsPlaying = false
                }
            }
        }
        tts.onError = {
            gapJob?.cancel()
            ttsPlaying = false
            toast(res.getString(R.string.novel_audio_unavailable_playing))
        }
    }
    val audioBase: () -> Pair<Int, Int> = {
        val c = if (ttsChapter >= 0) ttsChapter else readableChapter
        val p = if (ttsPara >= 0) ttsPara else readablePara
        c to p
    }
    val audioPrev: () -> Unit = {
        if (chapters.isNotEmpty()) {
            val (c, p) = audioBase()
            val target = nearestReadable(chapters, c, p - 1, prefs.audioZhOnly, -1)
            if (target != null) startSpeaking(target.first, target.second)
        }
    }
    val audioNext: () -> Unit = {
        if (chapters.isNotEmpty()) {
            val (c, p) = audioBase()
            val target = nearestReadable(chapters, c, p + 1, prefs.audioZhOnly, 1)
            if (target != null) startSpeaking(target.first, target.second)
        }
    }
    val audioSeekSeconds: (Int) -> Unit = { dir ->
        if (chapters.isNotEmpty()) {
            val (c, p) = audioBase()
            val ps = DocPager.paragraphs(chapters.getOrNull(c)?.text.orEmpty())
            if (ps.isNotEmpty()) {
                val safeP = p.coerceIn(0, ps.lastIndex)
                val curLen = ps[safeP].length
                val curOff = if (ttsChapter == c && ttsPara == safeP) {
                    tts.charOffset.coerceIn(0, max(0, curLen - 1))
                } else {
                    0
                }
                val target = NovelLogic.seekInChapter(ps, safeP, curOff, 15 * dir, prefs.audioRate)
                if (target == null) {
                    // 没有可跳转的位置:保持现状。
                } else {
                    var tp = target.first.coerceIn(0, ps.lastIndex)
                    var toff = target.second
                    val tlen = ps.getOrNull(tp)?.length ?: 0
                    // 正好落在段落末尾且后面还有段落:归到下一段开头,避免只剩最后一个字。
                    if (toff >= tlen && tp < ps.lastIndex) {
                        tp += 1
                        toff = 0
                    }
                    if (dir > 0 && tp == ps.lastIndex && toff >= tlen) {
                        // 超出本章末尾:进入下一章第一个可读段落。
                        val nxt = nearestReadable(chapters, c, ps.lastIndex + 1, prefs.audioZhOnly, 1)
                        if (nxt != null) speakAt(nxt.first, nxt.second, 0) else {
                            stopSpeaking()
                        }
                    } else if (dir < 0 && tp == 0 && toff <= 0) {
                        // 超出本章开头:落到上一章最后一个可读段落的相应位置(约 15 秒前)。
                        val prv = nearestReadable(chapters, c, -1, prefs.audioZhOnly, -1)
                        if (prv != null) {
                            val pps = DocPager.paragraphs(chapters.getOrNull(prv.first)?.text.orEmpty())
                            val plen = pps.getOrNull(prv.second)?.length ?: 0
                            val backChars = (5f * prefs.audioRate * 15f).toInt()
                            speakAt(prv.first, prv.second, max(0, plen - backChars))
                        }
                    } else {
                        speakAt(c, tp, toff.coerceAtMost(max(0, ps[tp].length - 1)))
                    }
                }
            }
        }
    }
    val audioPlayPause: () -> Unit = {
        if (ttsPlaying) {
            gapJob?.cancel()
            tts.stop()
            ttsPlaying = false
        } else if (ttsChapter >= 0 && ttsPara >= 0) {
            // 从暂停时的实际朗读位置继续,而不是从头重读整段。
            speakAt(ttsChapter, ttsPara, tts.charOffset)
        } else {
            startSpeaking(readableChapter, readablePara)
        }
    }

    // ---- 分区点按 / 长按加书签 ----
    val handleTap: (Float, Int) -> Unit = { x, width ->
        val w = width.coerceAtLeast(1)
        val ratio = x / w
        if (!prefs.zoneTap) {
            chromeHidden = !chromeHidden
        } else if (ratio < 0.28f) {
            turnPage(-1)
        } else if (ratio > 0.72f) {
            turnPage(1)
        } else {
            chromeHidden = !chromeHidden
        }
    }
    val tapRef by rememberUpdatedState(handleTap)
    val longPressRef by rememberUpdatedState(longPressAt)

    // ---- 音量键翻页 ----
    val turnRef by rememberUpdatedState(turnPage)
    val drawerRef by rememberUpdatedState(drawer)
    val autoRef by rememberUpdatedState(autoScrolling)
    LaunchedEffect(Unit) {
        NovelReaderKeys.turns.collect { delta ->
            if (drawerRef == null) {
                if (autoRef) autoScrolling = false
                turnRef(delta)
            }
        }
    }

    BackHandler(enabled = drawer != null) {
        drawer = null
        appearanceSub = null
    }

    val exitReader: () -> Unit = {
        latestPersist()
        onBack()
    }

    // ---- 状态页 ----
    if (loading) {
        ReaderStatePage(title = bookTitle, rc = rc, onBack = exitReader) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(color = rc.accent, strokeWidth = 2.5.dp, modifier = Modifier.size(28.dp))
                Text(
                    text = stringResource(R.string.novel_reader_loading),
                    color = rc.sub,
                    fontSize = LinNasType.CAPTION.sp,
                )
            }
        }
        return
    }
    val loadError = errorMsg
    if (loadError != null) {
        ReaderStatePage(title = bookTitle, rc = rc, onBack = exitReader) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.novel_reader_load_error),
                    color = rc.text,
                    fontSize = LinNasType.BODY.sp,
                    fontWeight = FontWeight.Bold,
                )
                if (loadError.isNotBlank()) {
                    Text(
                        text = loadError,
                        color = rc.sub,
                        fontSize = LinNasType.CAPTION.sp,
                        textAlign = TextAlign.Center,
                    )
                }
                Box(
                    Modifier
                        .clip(RoundedCornerShape(50))
                        .background(rc.accent)
                        .clickable { reloadTick++ }
                        .padding(horizontal = 22.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.novel_reader_retry),
                        color = rc.onAccent,
                        fontSize = LinNasType.BODY_SMALL.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        return
    }
    val unsupported = unsupportedMsg
    if (unsupported != null) {
        ReaderStatePage(title = bookTitle, rc = rc, onBack = exitReader) {
            Text(
                text = unsupported,
                color = rc.sub,
                fontSize = LinNasType.BODY_SMALL.sp,
                textAlign = TextAlign.Center,
                lineHeight = LinNasType.BODY_SMALL.sp * 1.6f,
            )
        }
        return
    }
    if (chapters.isEmpty()) {
        ReaderStatePage(title = bookTitle, rc = rc, onBack = exitReader) {
            Text(
                text = stringResource(R.string.novel_reader_empty),
                color = rc.sub,
                fontSize = LinNasType.BODY_SMALL.sp,
            )
        }
        return
    }

    val fontFamily = if (prefs.font == NovelFont.Serif) FontFamily.Serif else FontFamily.SansSerif
    val bodyStyle = TextStyle(
        color = rc.text,
        fontSize = prefs.fontSize.sp,
        lineHeight = (prefs.fontSize * prefs.lineHeight).sp,
        fontFamily = fontFamily,
        fontWeight = if (prefs.bold) FontWeight.Bold else FontWeight.Normal,
        letterSpacing = prefs.letterSpacing.em,
        textAlign = if (prefs.justifyText) TextAlign.Justify else TextAlign.Start,
        textIndent = TextIndent(
            firstLine = if (prefs.firstLineIndent) (prefs.fontSize * 2).sp else 0.sp,
        ),
    )
    val contentTop: Dp = when {
        chromeHidden -> 8.dp
        prefs.showReadingInfo -> 96.dp
        else -> 66.dp
    }
    val contentBottom: Dp = if (chromeHidden) 14.dp else if (prefs.showReadingInfo) 136.dp else 90.dp
    val shapePill = RoundedCornerShape(50)
    val shapeDock = RoundedCornerShape(24.dp)
    val progressFloat = dragPct ?: (currentPct / 100f)
    val recordParaBounds: (Int, Int, Rect) -> Unit = { bci, bpara, rect ->
        val bk = (bci.toLong() shl 32) or (bpara.toLong() and 0xffffffffL)
        paraBounds[bk] = rect
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(rc.bg)
            .onGloballyPositioned { coords ->
                val pos = coords.positionInRoot()
                rootOriginX = pos.x
                rootOriginY = pos.y
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { off -> tapRef(off.x, size.width) },
                    onLongPress = { off -> if (drawerRef == null) longPressRef(off) },
                )
            },
    ) {
        // ---- 正文区 ----
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = chapterAnim.value },
        ) {
            when (prefs.readMode) {
                NovelReadMode.Scroll -> {
                    Column(
                        Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .navigationBarsPadding()
                            .padding(horizontal = prefs.pageMargin.dp)
                            .padding(top = contentTop, bottom = contentBottom),
                    ) {
                        val chTitle = chapters.getOrNull(currentChapter)?.title.orEmpty()
                        if (chTitle.isNotBlank()) {
                            Text(
                                text = chTitle,
                                color = rc.sub,
                                fontSize = LinNasType.CAPTION.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(bottom = 10.dp),
                            )
                        }
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            contentPadding = PaddingValues(bottom = 8.dp),
                        ) {
                            if (currentChapter > 0) {
                                item(key = "chapter-head") {
                                    val prevTitle = chapters.getOrNull(currentChapter - 1)?.title?.ifBlank { null }
                                        ?: stringResource(R.string.novel_reader_prev)
                                    ChapterHeadPrev(
                                        prevTitle = prevTitle,
                                        rc = rc,
                                        onPrev = { goToChapter(currentChapter - 1) },
                                    )
                                }
                            }
                            itemsIndexed(paras, key = { idx, _ -> idx }) { idx, p ->
                                val imageId = EpubImageMarkers.assetId(p)
                                if (imageId != null) {
                                    EpubImageBlock(
                                        assetId = imageId,
                                        vpath = vpath,
                                        rc = rc,
                                        modifier = Modifier.padding(vertical = (prefs.paragraphGap / 2f).dp),
                                    )
                                } else {
                                    ParagraphText(
                                        text = p,
                                        style = bodyStyle,
                                        rc = rc,
                                        gap = prefs.paragraphGap,
                                        keyword = highlightKey,
                                        isHit = hitChapter == currentChapter && hitPara == idx,
                                        isTts = ttsChapter == currentChapter && ttsPara == idx,
                                        isBookmarked = bookmarkParas[currentChapter]?.contains(idx) == true,
                                    )
                                }
                            }
                            item(key = "chapter-foot") {
                                ChapterFoot(
                                    nextTitle = chapters.getOrNull(currentChapter + 1)?.title?.ifBlank { null }
                                        ?: stringResource(R.string.novel_reader_next),
                                    hasNext = currentChapter < chapters.lastIndex,
                                    rc = rc,
                                    onNext = { goToChapter(currentChapter + 1) },
                                )
                            }
                        }
                    }
                }
                NovelReadMode.Horizontal -> {
                    if (pages.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = stringResource(R.string.novel_reader_empty),
                                color = rc.sub,
                                fontSize = LinNasType.BODY_SMALL.sp,
                            )
                        }
                    } else {
                        HorizontalPager(
                            state = pagerState,
                            modifier = Modifier.fillMaxSize(),
                        ) { spreadIdx ->
                            if (doublePaged) {
                                val first = spreadIdx * 2
                                Row(Modifier.fillMaxSize()) {
                                    for (offset in 0..1) {
                                        val pgIdx = first + offset
                                        val page = pages.getOrNull(pgIdx) ?: continue
                                        val ci = chapterBySource[page.chapterIndex] ?: -1
                                        key(dataVersion, pgIdx) {
                                            PageContent(
                                                vpath = vpath,
                                                page = page,
                                                pageStart = pageStarts.getOrElse(pgIdx) { 0 },
                                                chapterIndexFiltered = ci,
                                                // 同章跨页时右页不再重复显示章节标题。
                                                chapterTitle = if (offset == 0 ||
                                                    page.chapterIndex != pages.getOrNull(first)?.chapterIndex
                                                ) {
                                                    chapters.getOrNull(ci)?.title.orEmpty()
                                                } else {
                                                    ""
                                                },
                                                prefs = prefs,
                                                rc = rc,
                                                style = bodyStyle,
                                                chromeHidden = chromeHidden,
                                                keyword = highlightKey,
                                                hitChapter = hitChapter,
                                                hitPara = hitPara,
                                                ttsChapter = ttsChapter,
                                                ttsPara = ttsPara,
                                                bookmarkParas = bookmarkParas,
                                                modifier = Modifier.weight(1f),
                                                onParaBounds = recordParaBounds,
                                            )
                                        }
                                    }
                                }
                            } else {
                                val page = pages.getOrNull(spreadIdx)
                                if (page != null) {
                                    val ci = chapterBySource[page.chapterIndex] ?: -1
                                    key(dataVersion, spreadIdx) {
                                        // 平板竖屏 / 宽屏单页时限制正文最大宽度并居中,避免一行过长。
                                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                            PageContent(
                                                vpath = vpath,
                                                page = page,
                                                pageStart = pageStarts.getOrElse(spreadIdx) { 0 },
                                                chapterIndexFiltered = ci,
                                                chapterTitle = chapters.getOrNull(ci)?.title.orEmpty(),
                                                prefs = prefs,
                                                rc = rc,
                                                style = bodyStyle,
                                                chromeHidden = chromeHidden,
                                                keyword = highlightKey,
                                                hitChapter = hitChapter,
                                                hitPara = hitPara,
                                                ttsChapter = ttsChapter,
                                                ttsPara = ttsPara,
                                                bookmarkParas = bookmarkParas,
                                                modifier = Modifier.widthIn(max = NovelLogic.NOVEL_PAGE_MAX_WIDTH_DP.dp),
                                                onParaBounds = recordParaBounds,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                NovelReadMode.Vertical -> {
                    if (pages.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                text = stringResource(R.string.novel_reader_empty),
                                color = rc.sub,
                                fontSize = LinNasType.BODY_SMALL.sp,
                            )
                        }
                    } else {
                        VerticalPager(
                            state = pagerState,
                            modifier = Modifier.fillMaxSize(),
                        ) { pgIdx ->
                            val page = pages.getOrNull(pgIdx)
                            if (page != null) {
                                val ci = chapterBySource[page.chapterIndex] ?: -1
                                key(dataVersion, pgIdx) {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        PageContent(
                                            vpath = vpath,
                                            page = page,
                                            pageStart = pageStarts.getOrElse(pgIdx) { 0 },
                                            chapterIndexFiltered = ci,
                                            chapterTitle = chapters.getOrNull(ci)?.title.orEmpty(),
                                            prefs = prefs,
                                            rc = rc,
                                            style = bodyStyle,
                                            chromeHidden = chromeHidden,
                                            keyword = highlightKey,
                                            hitChapter = hitChapter,
                                            hitPara = hitPara,
                                            ttsChapter = ttsChapter,
                                            ttsPara = ttsPara,
                                            bookmarkParas = bookmarkParas,
                                            modifier = Modifier.widthIn(max = NovelLogic.NOVEL_PAGE_MAX_WIDTH_DP.dp),
                                            onParaBounds = recordParaBounds,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // ---- 顶栏 + 续读胶囊 ----
        if (!chromeHidden) {
            Column(
                Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = NovelLogic.NOVEL_PAGE_MAX_WIDTH_DP.dp)
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 14.dp)
                    .padding(top = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    NovelCircleButton(
                        iconRes = R.drawable.ic_back,
                        contentDescription = stringResource(R.string.action_back),
                        onClick = exitReader,
                        size = 40.dp,
                        container = rc.surface.copy(alpha = 0.94f),
                        tint = rc.text,
                        borderColor = rc.border,
                        iconSize = 17.dp,
                    )
                    Text(
                        text = bookTitle,
                        color = rc.text,
                        fontSize = LinNasType.SUBTITLE.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 8.dp),
                    )
                    NovelCircleButton(
                        iconRes = R.drawable.ic_headphones,
                        contentDescription = stringResource(R.string.novel_audio_title),
                        onClick = {
                            chromeHidden = false
                            drawer = ReaderDrawer.Audio
                        },
                        size = 40.dp,
                        container = rc.surface.copy(alpha = 0.94f),
                        tint = rc.accent,
                        borderColor = rc.border,
                        iconSize = 18.dp,
                    )
                }
                if (prefs.showReadingInfo) {
                    Spacer(Modifier.height(8.dp))
                    // 本机自动保存状态:只展示真实状态,不做点了只弹“暂未接入”的伪同步入口。
                    Row(
                        Modifier
                            .clip(shapePill)
                            .background(rc.surface.copy(alpha = 0.92f))
                            .border(1.dp, rc.border, shapePill)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_sheet_check),
                            contentDescription = null,
                            tint = rc.accent,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = stringResource(R.string.novel_reader_progress_saved),
                            color = rc.text,
                            fontSize = LinNasType.OVERLINE.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        // ---- 悬浮进度条 ----
        if (!chromeHidden && prefs.showReadingInfo) {
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .widthIn(max = NovelLogic.NOVEL_PAGE_MAX_WIDTH_DP.dp)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp)
                    .padding(bottom = 78.dp)
                    .height(48.dp)
                    .clip(shapePill)
                    .background(rc.surface.copy(alpha = 0.96f))
                    .border(1.dp, rc.border, shapePill)
                    .padding(horizontal = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NovelCircleButton(
                    iconRes = R.drawable.ic_skip_prev,
                    contentDescription = stringResource(R.string.novel_reader_prev),
                    onClick = { turnPage(-1) },
                    size = 34.dp,
                    container = Color.Transparent,
                    tint = rc.text,
                    iconSize = 15.dp,
                )
                Slider(
                    value = progressFloat.coerceIn(0f, 1f),
                    onValueChange = { dragPct = it },
                    onValueChangeFinished = {
                        dragPct?.let { seekTo(it) }
                        dragPct = null
                    },
                    valueRange = 0f..1f,
                    colors = SliderDefaults.colors(
                        thumbColor = rc.accent,
                        activeTrackColor = rc.accent,
                        inactiveTrackColor = rc.border,
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 2.dp),
                )
                Text(
                    text = "$currentPct%",
                    color = rc.sub,
                    fontSize = LinNasType.OVERLINE.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    modifier = Modifier.width(38.dp),
                )
                NovelCircleButton(
                    iconRes = R.drawable.ic_skip_next,
                    contentDescription = stringResource(R.string.novel_reader_next),
                    onClick = { turnPage(1) },
                    size = 34.dp,
                    container = Color.Transparent,
                    tint = rc.text,
                    iconSize = 15.dp,
                )
            }
        }

        // ---- 底部 6 项 dock ----
        if (!chromeHidden) {
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .widthIn(max = NovelLogic.NOVEL_PAGE_MAX_WIDTH_DP.dp)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 14.dp)
                    .padding(bottom = 14.dp)
                    .height(58.dp)
                    .clip(shapeDock)
                    .background(rc.surface.copy(alpha = 0.97f))
                    .border(1.dp, rc.border, shapeDock)
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DockItem(
                    iconRes = R.drawable.ic_list,
                    label = stringResource(R.string.novel_dock_toc),
                    active = drawer == ReaderDrawer.Toc,
                    rc = rc,
                    onClick = {
                        chromeHidden = false
                        drawer = ReaderDrawer.Toc
                    },
                )
                DockItem(
                    iconRes = R.drawable.ic_bookmark,
                    label = stringResource(R.string.novel_dock_bookmark),
                    active = drawer == ReaderDrawer.Bookmarks,
                    rc = rc,
                    onClick = {
                        chromeHidden = false
                        drawer = ReaderDrawer.Bookmarks
                    },
                )
                DockItem(
                    iconRes = R.drawable.ic_tune,
                    label = stringResource(R.string.novel_dock_appearance),
                    active = drawer == ReaderDrawer.Appearance,
                    rc = rc,
                    onClick = {
                        chromeHidden = false
                        appearanceSub = null
                        drawer = ReaderDrawer.Appearance
                    },
                )
                DockItem(
                    iconRes = R.drawable.ic_more,
                    label = stringResource(R.string.novel_dock_operation),
                    active = drawer == ReaderDrawer.Operation,
                    rc = rc,
                    onClick = {
                        chromeHidden = false
                        drawer = ReaderDrawer.Operation
                    },
                )
                DockItem(
                    iconRes = R.drawable.ic_search,
                    label = stringResource(R.string.novel_dock_search),
                    active = drawer == ReaderDrawer.Search,
                    rc = rc,
                    onClick = {
                        chromeHidden = false
                        drawer = ReaderDrawer.Search
                    },
                )
                val night = effectiveTheme == NovelThemePref.Night
                DockItem(
                    iconRes = if (night) R.drawable.ic_sun else R.drawable.ic_moon,
                    label = stringResource(if (night) R.string.novel_dock_day else R.string.novel_dock_night),
                    active = false,
                    rc = rc,
                    onClick = {
                        if (night) {
                            updatePrefs(prefs.copy(theme = lastLightTheme, themeFollowSystem = false))
                        } else {
                            lastLightTheme = effectiveTheme.takeIf { it != NovelThemePref.Night } ?: NovelThemePref.Paper
                            updatePrefs(prefs.copy(theme = NovelThemePref.Night, themeFollowSystem = false))
                        }
                    },
                )
            }
        }
    }

    // ---- 统一底部抽屉 ----
    when (drawer) {
        ReaderDrawer.Toc -> NovelTocSheet(
            bookName = bookTitle,
            chapters = chapters,
            version = dataVersion,
            currentChapter = currentChapter,
            warnings = doc?.warnings.orEmpty(),
            rc = rc,
            onDismiss = { drawer = null },
            onPick = { idx ->
                drawer = null
                goToChapter(idx)
            },
        )
        ReaderDrawer.Bookmarks -> NovelBookmarksSheet(
            bookName = bookTitle,
            bookmarks = bookmarks,
            rc = rc,
            onDismiss = { drawer = null },
            onAddCurrent = {
                if (chapters.isNotEmpty()) addBookmarkAt(readableChapter, readablePara)
            },
            onDelete = { bm ->
                store.removeBookmark(bm.id)
                bookmarks = store.loadBookmarks().filter { it.vpath == vpath }
                toast(res.getString(R.string.novel_bookmark_removed))
            },
            onJump = { bm ->
                drawer = null
                jumpToBookmark(bm)
            },
        )
        ReaderDrawer.Appearance -> NovelAppearanceSheet(
            prefs = prefs,
            sub = appearanceSub,
            rc = rc,
            onDismiss = {
                drawer = null
                appearanceSub = null
            },
            onSub = { appearanceSub = it },
            onPrefs = updatePrefs,
        )
        ReaderDrawer.Operation -> NovelOperationSheet(
            prefs = prefs,
            autoScrolling = autoScrolling,
            rc = rc,
            onDismiss = { drawer = null },
            onPrefs = { next ->
                if (next.readMode != NovelReadMode.Scroll) autoScrolling = false
                updatePrefs(next)
            },
            onMode = changeMode,
            onToggleAuto = {
                if (prefs.readMode == NovelReadMode.Scroll) {
                    val next = !autoScrolling
                    autoScrolling = next
                    if (next) {
                        chromeHidden = true
                        // 开始自动滚动时收起操作抽屉,避免抽屉打开期间一直处于暂停状态。
                        drawer = null
                    }
                }
            },
        )
        ReaderDrawer.Search -> NovelSearchSheet(
            scopeBook = searchScopeBook,
            query = searchQuery,
            hits = searchHits,
            currentChapter = hitChapter,
            currentPara = hitPara,
            rc = rc,
            onDismiss = { drawer = null },
            onScope = { searchScopeBook = it },
            onQuery = { searchQuery = it },
            onHit = { hit -> jumpToHit(hit, searchQuery) },
        )
        ReaderDrawer.Audio -> NovelAudioSheet(
            bookTitle = bookTitle,
            bookFormat = bookFormat,
            coverSeed = coverSeed,
            currentChapter = currentChapter,
            prefs = prefs,
            ttsState = tts.state,
            ttsChapter = ttsChapter,
            ttsPara = ttsPara,
            ttsPlaying = ttsPlaying,
            rc = rc,
            onDismiss = { drawer = null },
            onPrev = audioPrev,
            onNext = audioNext,
            onBack15 = { audioSeekSeconds(-1) },
            onForward15 = { audioSeekSeconds(1) },
            onPlayPause = audioPlayPause,
            onStop = stopSpeaking,
            onFromHere = {
                if (chapters.isNotEmpty()) startSpeaking(readableChapter, readablePara)
            },
            sleepMinutes = audioSleepMinutes,
            sleepLeftMs = audioSleepLeft,
            onSleep = setAudioSleep,
            onPrefs = updatePrefs,
        )
        null -> Unit
    }
}