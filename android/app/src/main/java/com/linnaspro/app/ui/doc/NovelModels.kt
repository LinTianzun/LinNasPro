package com.linnaspro.app.ui.doc

import com.linnaspro.app.DocReadData
import com.linnaspro.app.Entry
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/** 书籍的轻量本地元数据(进度 / 字数 / 章数);按 vpath 持久化,不依赖服务端。 */
data class NovelBookMeta(
    val chapter: Int = 0,
    val para: Int = 0,
    val pct: Int = 0,
    val chapterTitle: String = "",
    val at: Long = 0L,
    val words: Int = 0,
    val chapterCount: Int = 0,
    val seconds: Long = 0L,
    /** 保存进度时的阅读模式(Scroll / Horizontal / Vertical);空串表示旧版本数据。 */
    val mode: String = "",
)

/** 阅读器的恢复位置:过滤后章节下标、章内段落下标、分页下标。 */
data class NovelPosition(
    val chapter: Int = 0,
    val para: Int = 0,
    val page: Int = 0,
)

/** 旧版 progress JSON 里的快照(只用于没有新 meta 时兜底)。 */
data class NovelProgress(
    val page: Int = 0,
    val pct: Int = 0,
    val at: Long = 0L,
)

/** 小说书架上的一本书(由媒体库文档条目 + 本地元数据合成)。 */
data class NovelBook(
    val vpath: String,
    val fileName: String,
    val title: String,
    val format: String,
    val size: Long,
    val modTime: Long,
    val pct: Int,
    val chapter: Int,
    val para: Int,
    val chapterTitle: String,
    val lastReadAt: Long,
    val words: Int,
    val chapterCount: Int,
    val pinned: Boolean,
    val bookmarked: Boolean,
    val finished: Boolean,
    val booklistIds: List<String>,
    val addedAt: Long,
) {
    val coverSeed: Int get() = abs(vpath.hashCode())
    val hasProgress: Boolean get() = pct > 0 || lastReadAt > 0L
    val done: Boolean get() = finished || pct >= 98

    /** 转成旧书单结构,复用 DocBookLists 的加入 / 移出逻辑。 */
    fun toSaved(): DocSaved = DocSaved(
        vpath = vpath,
        name = fileName,
        page = para,
        pct = pct,
        size = size,
        modTime = modTime,
        at = lastReadAt.coerceAtLeast(0L),
    )
}

/** 书架页顶部的三个统计数字(全部来自本机真实记录)。 */
data class NovelStats(
    val todaySeconds: Long = 0L,
    val weekSeconds: Long = 0L,
    val totalWords: Int = 0,
    val streakDays: Int = 0,
)

/** 一条小说书签(同一本书可有多条,按章节/段落定位)。 */
data class NovelBookmark(
    val id: String,
    val vpath: String,
    val bookName: String,
    val chapter: String,
    val snippet: String,
    val para: Int,
    val pct: Int,
    val at: Long,
    /** 过滤后的章节下标;旧书签为 -1(仅按标题匹配)。 */
    val chapterIndex: Int = -1,
)

/** 阅读器里可读的一章(卷标题 / 空正文已过滤),保留原始章节下标用于目录定位。 */
data class ReaderChapter(
    val sourceIndex: Int,
    val title: String,
    val text: String,
    val volume: String = "",
    val kind: String = "",
    val level: Int = 0,
)

/** 章内 / 整书查找命中。 */
data class NovelSearchHit(
    val chapterIndex: Int,
    val chapterTitle: String,
    val paraIndex: Int,
    val snippet: String,
    val matchStart: Int = 0,
    val matchLength: Int = 0,
)

enum class NovelReadMode { Scroll, Horizontal, Vertical }

enum class NovelFont { Sans, Serif }

enum class NovelThemePref { Paper, Sepia, Green, Night }

/** 书架排序。 */
enum class ShelfSort { Recent, Added, Name }

/** 书架筛选(与参考稿的五个胶囊一致)。 */
enum class ShelfFilter { All, Recent, Bookmarked, Finished, Serial }

/** 阅读器外观 / 操作偏好,整包 JSON 持久化,缺字段都有默认值以兼容旧版本。 */
data class NovelReaderPrefs(
    val theme: NovelThemePref = NovelThemePref.Paper,
    val themeFollowSystem: Boolean = false,
    val fontSize: Int = 19,
    val bold: Boolean = false,
    val font: NovelFont = NovelFont.Sans,
    val lineHeight: Float = 1.72f,
    val paragraphGap: Int = 20,
    val pageMargin: Int = 18,
    val readMode: NovelReadMode = NovelReadMode.Scroll,
    val chapterAnim: Boolean = true,
    val zoneTap: Boolean = true,
    val volumeKeyPage: Boolean = false,
    val autoScrollSpeed: Int = 24,
    val doublePage: Boolean = false,
    val audioRate: Float = 1.2f,
    val audioGap: Int = 0,
    val audioZhOnly: Boolean = true,
    val audioAutoFollow: Boolean = true,
    val showReadingInfo: Boolean = true,
    val letterSpacing: Float = 0f,
    val firstLineIndent: Boolean = true,
    val justifyText: Boolean = false,
    val keepScreenOn: Boolean = false,
) {
    companion object {
        const val FONT_MIN = 14
        const val FONT_MAX = 26
        const val LINE_MIN = 1.3f
        const val LINE_MAX = 2.4f
        const val LINE_STEP = 0.02f
        const val GAP_MIN = 8
        const val GAP_MAX = 36
        const val GAP_STEP = 2
        const val MARGIN_MIN = 0
        const val MARGIN_MAX = 36
        const val MARGIN_STEP = 2
        const val SPEED_MIN = 10
        const val SPEED_MAX = 80
        const val SPEED_STEP = 2
        const val RATE_MIN = 0.6f
        const val RATE_MAX = 2.4f
        const val RATE_STEP = 0.05f
        const val AUDIO_GAP_MAX = 4
        const val LETTER_MIN = 0f
        const val LETTER_MAX = 0.12f
        const val LETTER_STEP = 0.02f

        /** 字号快捷档位。 */
        val FONT_PRESETS = intArrayOf(15, 19, 22, 25)

        /** 行距快捷档位。 */
        val LINE_PRESETS = floatArrayOf(1.45f, 1.72f, 2.05f)

        /** 页边距快捷档位。 */
        val MARGIN_PRESETS = intArrayOf(8, 18, 30)
    }
}

/** 书架页排序 / 筛选持久化状态。 */
data class NovelShelfState(
    val view: String = "grid",
    val filter: ShelfFilter = ShelfFilter.All,
    val sort: ShelfSort = ShelfSort.Recent,
)

/**
 * 小说阅读空间的纯逻辑:书架过滤、章节过滤、搜索片段、进度百分比、阅读统计。
 * 不依赖 Android 框架,全部走 JVM 单测。
 */
object NovelLogic {
    const val MAX_SEARCH_HITS = 80
    /** 宽屏(平板 / 折叠屏展开态)下书单与操作抽屉的最大宽度,避免底部抽屉铺满整屏。 */
    const val NOVEL_DRAWER_MAX_WIDTH_DP = 640
    /** 宽屏下单页正文的最大宽度,避免整行过长影响阅读。 */
    const val NOVEL_PAGE_MAX_WIDTH_DP = 720

    /** 书架网格列数:手机 3 列,折叠屏 / 平板按可用宽度递增。 */
    fun shelfColumns(widthDp: Int): Int = when {
        widthDp >= 1200 -> 6
        widthDp >= 900 -> 5
        widthDp >= 720 -> 4
        else -> 3
    }

    /** 平板 / 折叠屏展开态横屏时横排模式自动双页;手机保持用户的单双页设置。 */
    fun autoDoublePage(isTablet: Boolean, landscape: Boolean, preferDouble: Boolean): Boolean =
        preferDouble || (isTablet && landscape)

    fun titleOf(fileName: String): String {
        val base = fileName.substringBeforeLast('.').trim()
        return base.ifEmpty { fileName.trim() }
    }

    fun formatOf(fileName: String): String =
        fileName.substringAfterLast('.', "").uppercase(Locale.US)

    /** 文档条目 + 本地状态 → 书架列表(自动包含未移出书架的文档)。 */
    fun books(
        entries: List<Entry>,
        metas: Map<String, NovelBookMeta>,
        legacyProgress: Map<String, NovelProgress>,
        removed: Set<String>,
        pinned: Set<String>,
        finished: Set<String>,
        bookmarked: Set<String>,
        booklists: List<DocBookList>,
    ): List<NovelBook> = entries.mapNotNull { e ->
        val vp = e.vpath ?: return@mapNotNull null
        if (vp in removed) return@mapNotNull null
        val meta = metas[vp]
        val legacy = legacyProgress[vp]
        val pct = (meta?.pct ?: legacy?.pct ?: 0).coerceIn(0, 100)
        // 新 meta 存在时完全以它为准:重置进度会把 at 归零,legacy 里旧的时间戳不能把书顶回「继续阅读」。
        val at = if (meta != null) meta.at else (legacy?.at ?: 0L)
        val listIds = booklists.filter { DocBookLists.contains(it, vp) }.map { it.id }
        NovelBook(
            vpath = vp,
            fileName = e.name,
            title = titleOf(e.name),
            format = formatOf(e.name),
            size = e.size,
            modTime = e.modTime,
            pct = pct,
            chapter = meta?.chapter ?: 0,
            para = meta?.para ?: 0,
            chapterTitle = meta?.chapterTitle.orEmpty(),
            lastReadAt = at,
            words = meta?.words ?: 0,
            chapterCount = meta?.chapterCount ?: 0,
            pinned = vp in pinned,
            bookmarked = vp in bookmarked,
            finished = vp in finished || pct >= 98,
            booklistIds = listIds,
            // 「最近加入」按文档入库时间排序,不能被阅读时间覆盖成「最近阅读」的重复项。
            addedAt = e.modTime,
        )
    }.sortedWith(compareByDescending<NovelBook> { it.pinned }.thenByDescending { it.lastReadAt }.thenBy { it.title })

    /** 按书名/文件名过滤 + 筛选胶囊 + 排序。 */
    fun visibleBooks(
        books: List<NovelBook>,
        query: String,
        filter: ShelfFilter,
        sort: ShelfSort,
        restrictTo: Set<String>? = null,
    ): List<NovelBook> {
        val q = query.trim().lowercase(Locale.ROOT)
        val filtered = books.filter { b ->
            if (restrictTo != null && b.vpath !in restrictTo) return@filter false
            if (q.isNotEmpty() && !b.title.lowercase(Locale.ROOT).contains(q) &&
                !b.fileName.lowercase(Locale.ROOT).contains(q)
            ) return@filter false
            when (filter) {
                ShelfFilter.All -> true
                ShelfFilter.Recent -> b.lastReadAt > 0L
                ShelfFilter.Bookmarked -> b.bookmarked
                ShelfFilter.Finished -> b.done
                ShelfFilter.Serial -> !b.done
            }
        }
        val sorted = when (sort) {
            ShelfSort.Recent -> filtered.sortedWith(
                compareByDescending<NovelBook> { it.lastReadAt }.thenBy { it.title },
            )
            ShelfSort.Added -> filtered.sortedWith(
                compareByDescending<NovelBook> { it.addedAt }.thenBy { it.title },
            )
            ShelfSort.Name -> filtered.sortedBy { it.title.lowercase(Locale.ROOT) }
        }
        return sorted.sortedByDescending { it.pinned }
    }

    /** 继续阅读卡:优先最近在读且未读完的一本。 */
    fun continueBook(books: List<NovelBook>): NovelBook? =
        books.filter { it.lastReadAt > 0L && !it.done }
            .maxByOrNull { it.lastReadAt }
            ?: books.filter { it.lastReadAt > 0L }.maxByOrNull { it.lastReadAt }

    /** 过滤卷标题 / 空章节;保留原始下标给目录跳转与分页映射。 */
    fun readerChapters(doc: DocReadData): List<ReaderChapter> {
        val raw = DocPager.chapters(doc)
        val out = ArrayList<ReaderChapter>(raw.size)
        var volume = ""
        raw.forEachIndexed { idx, ch ->
            val kind = ch.kind.lowercase(Locale.ROOT)
            val isVolume = kind == "volume" || (ch.text.isBlank() && ch.level == 1)
            if (isVolume) {
                if (ch.title.isNotBlank()) volume = ch.title.trim()
                return@forEachIndexed
            }
            if (ch.text.isBlank()) return@forEachIndexed
            val vol = ch.volume.trim().ifEmpty { volume }
            out += ReaderChapter(
                sourceIndex = idx,
                title = ch.title.trim().ifEmpty { (idx + 1).toString() },
                text = ch.text,
                volume = vol,
                kind = kind,
                level = ch.level,
            )
        }
        if (out.isEmpty()) {
            raw.forEachIndexed { idx, ch ->
                if (ch.text.isNotBlank()) {
                    out += ReaderChapter(idx, ch.title.ifBlank { (idx + 1).toString() }, ch.text)
                }
            }
        }
        return out
    }

    /**
     * 目录展示:把卷标题作为分组标题插入(仅用于目录抽屉,不参与正文索引)。
     * [query] 非空时按章名或卷名不区分大小写匹配(卷名命中保留该卷全部章节);
     * [desc] 为 true 时章节倒序,卷标题仍位于所属分组的组首。
     */
    fun tocRows(
        chapters: List<ReaderChapter>,
        query: String = "",
        desc: Boolean = false,
    ): List<TocRow> {
        val q = query.trim()
        val hasQuery = q.isNotEmpty()
        val order = if (desc) chapters.indices.reversed() else chapters.indices
        val out = ArrayList<TocRow>()
        var lastVolume = ""
        for (i in order) {
            val ch = chapters[i]
            val vol = ch.volume.trim()
            val volHit = hasQuery && vol.isNotEmpty() && vol.contains(q, ignoreCase = true)
            val titleHit = !hasQuery || ch.title.contains(q, ignoreCase = true)
            if (hasQuery && !titleHit && !volHit) continue
            if (vol.isNotEmpty() && vol != lastVolume) {
                out += TocRow.Volume(vol)
                lastVolume = vol
            }
            out += TocRow.Chapter(i, ch.title)
        }
        return out
    }

    /** 目录匹配结果里的章节数(不含卷标题),用于「匹配 N 章」提示。 */
    fun tocChapterCount(rows: List<TocRow>): Int = rows.count { it is TocRow.Chapter }

    fun chapterLabel(book: NovelBook, chapters: List<ReaderChapter>, chapterIndex: Int): String {
        val ch = chapters.getOrNull(chapterIndex.coerceIn(0, max(0, chapters.lastIndex))) ?: return ""
        val vol = ch.volume.trim()
        return if (vol.isNotEmpty() && !ch.title.contains(vol)) "$vol · ${ch.title}" else ch.title
    }

    /** 整章查找:逐段定位,保留段落下标用于跳转与命中高亮。 */
    fun searchChapter(
        text: String,
        keyword: String,
        chapterIndex: Int = 0,
        chapterTitle: String = "",
        limit: Int = MAX_SEARCH_HITS,
    ): List<NovelSearchHit> {
        val k = keyword.trim()
        if (k.isEmpty() || text.isEmpty()) return emptyList()
        val paras = DocPager.paragraphs(text)
        val out = ArrayList<NovelSearchHit>()
        val lowerKey = k.lowercase(Locale.ROOT)
        paras.forEachIndexed { pi, p ->
            val lower = p.lowercase(Locale.ROOT)
            var from = 0
            while (from <= lower.length && out.size < limit) {
                val at = lower.indexOf(lowerKey, from)
                if (at < 0) break
                out += NovelSearchHit(
                    chapterIndex = chapterIndex,
                    chapterTitle = chapterTitle,
                    paraIndex = pi,
                    snippet = snippet(p, at, k.length),
                    matchStart = at,
                    matchLength = k.length,
                )
                from = at + k.length
            }
            if (out.size >= limit) return out
        }
        return out
    }

    /** 整书查找:按章节拼接结果,最多 [limit] 条。 */
    fun searchBook(
        chapters: List<ReaderChapter>,
        keyword: String,
        limit: Int = MAX_SEARCH_HITS,
    ): List<NovelSearchHit> {
        if (keyword.trim().isEmpty()) return emptyList()
        val out = ArrayList<NovelSearchHit>()
        chapters.forEachIndexed { ci, ch ->
            if (out.size >= limit) return out
            val hits = searchChapter(ch.text, keyword, ci, ch.title, limit - out.size)
            out += hits
        }
        return out
    }

    fun snippet(text: String, matchStart: Int, matchLength: Int, radius: Int = 24): String {
        val start = (matchStart - radius).coerceAtLeast(0)
        val end = (matchStart + matchLength + radius).coerceAtMost(text.length)
        val prefix = if (start > 0) "…" else ""
        val suffix = if (end < text.length) "…" else ""
        return prefix + text.substring(start, end).replace('\n', ' ') + suffix
    }

    /** 总进度:按「已读章节 + 章内段落比例」估算,0..100。 */
    fun progressPercent(chapterIndex: Int, chapterCount: Int, paraIndex: Int = 0, paraCount: Int = 1, pagePct: Int = -1): Int {
        if (pagePct in 0..100) return pagePct
        if (chapterCount <= 0) return 0
        val ci = chapterIndex.coerceIn(0, chapterCount - 1)
        val within = if (paraCount <= 1) 1f else (paraIndex.toFloat() / (paraCount - 1)).coerceIn(0f, 1f)
        val total = (ci + within) / chapterCount
        return (total * 100f).toInt().coerceIn(0, 100)
    }

    /** 分页模式下的一页 → 0..100 总进度(末页 100)。 */
    fun pagePercent(pageIndex: Int, pageCount: Int): Int {
        if (pageCount <= 0) return 0
        if (pageCount == 1) return 100
        return ((pageIndex + 1) * 100 / pageCount).coerceIn(0, 100)
    }

    /**
     * 把本地保存的进度换算成当前阅读模式下的位置。
     * 滚动模式保存段落下标,分页模式保存页下标;切换模式或旧版本数据(blank)需要折算,
     * 否则会出现「分页存下的页号被当成段落下标」的错位。
     */
    fun resolvePosition(
        chapters: List<ReaderChapter>,
        pages: List<DocPageData>,
        pageStarts: IntArray,
        chapterBySource: Map<Int, Int>,
        savedChapter: Int,
        savedPara: Int,
        savedMode: String,
        targetPaged: Boolean,
        savedPct: Int = 0,
    ): NovelPosition {
        if (chapters.isEmpty()) return NovelPosition()
        val maxCh = chapters.lastIndex
        // 来自 Web 的进度按百分比恢复:两边分页/章节索引口径不同,pct 是唯一稳定锚点。
        if (savedMode == "Pct" && pages.isNotEmpty()) {
            val pg = pageForPercent(pages, savedPct)
            val page = pages[pg]
            val ci = (chapterBySource[page.chapterIndex] ?: 0).coerceIn(0, maxCh)
            return NovelPosition(ci, pageStarts.getOrElse(pg) { 0 }, pg)
        }
        val asPage = savedMode == NovelReadMode.Horizontal.name || savedMode == NovelReadMode.Vertical.name
        if (asPage && pages.isNotEmpty()) {
            val pg = savedPara.coerceIn(0, pages.lastIndex)
            val page = pages[pg]
            val ci = (chapterBySource[page.chapterIndex] ?: savedChapter).coerceIn(0, maxCh)
            return NovelPosition(ci, pageStarts.getOrElse(pg) { 0 }, pg)
        }
        val ci = savedChapter.coerceIn(0, maxCh)
        val maxPara = (DocPager.paragraphs(chapters[ci].text).size - 1).coerceAtLeast(0)
        if (targetPaged && pages.isNotEmpty()) {
            if (savedMode.isBlank()) {
                // 旧版分页进度把页号存在 para 字段里。
                val pg = savedPara.coerceIn(0, pages.lastIndex)
                val page = pages[pg]
                val pc = (chapterBySource[page.chapterIndex] ?: ci).coerceIn(0, maxCh)
                return NovelPosition(pc, pageStarts.getOrElse(pg) { 0 }, pg)
            }
            val pg = pageForChapter(pages, chapters[ci].sourceIndex, savedPara.coerceIn(0, maxPara))
                .coerceIn(0, pages.lastIndex)
            return NovelPosition(ci, savedPara.coerceIn(0, maxPara), pg)
        }
        val para = savedPara.coerceIn(0, maxPara)
        val pg = if (pages.isEmpty()) 0 else {
            pageForChapter(pages, chapters[ci].sourceIndex, para).coerceIn(0, pages.lastIndex)
        }
        return NovelPosition(ci, para, pg)
    }

    /** 百分比 → 分页下标(0-based,四舍五入),用于跨端进度换算。 */
    fun pageForPercent(pages: List<DocPageData>, pct: Int): Int {
        if (pages.isEmpty()) return 0
        if (pages.size == 1) return 0
        val p = pct.coerceIn(0, 100)
        if (p <= 0) return 0
        if (p >= 100) return pages.lastIndex
        return ((p * (pages.size - 1) + 50) / 100).coerceIn(0, pages.lastIndex)
    }

    /** 章内段落位置 → 对应的分页下标(用于上下滚动 ↔ 横排/竖排翻页切换)。 */
    fun pageForChapter(pages: List<DocPageData>, sourceIndex: Int, para: Int): Int {
        if (pages.isEmpty()) return 0
        var first = -1
        var acc = 0
        pages.forEachIndexed { idx, page ->
            if (page.chapterIndex != sourceIndex) return@forEachIndexed
            if (first < 0) first = idx
            val count = DocPager.paragraphs(page.text).size.coerceAtLeast(1)
            if (para in acc until (acc + count)) return idx
            acc += count
        }
        if (first >= 0) return first
        return pages.indexOfFirst { it.chapterIndex >= sourceIndex }.takeIf { it >= 0 } ?: pages.lastIndex
    }

    /** 分页某一页的起始位置 → 所属章节内的段落下标。 */
    fun paraAtPageStart(pages: List<DocPageData>, pageIndex: Int): Int {
        val page = pages.getOrNull(pageIndex.coerceIn(0, max(0, pages.lastIndex))) ?: return 0
        var acc = 0
        for (i in 0 until pageIndex.coerceIn(0, pages.size)) {
            val p = pages[i]
            if (p.chapterIndex == page.chapterIndex) {
                acc += DocPager.paragraphs(p.text).size.coerceAtLeast(1)
            }
        }
        return acc
    }

    /** 页内文本按段落取第一段(用于长按正文加书签的片段)。 */
    fun snippetAt(chapters: List<ReaderChapter>, chapterIndex: Int, para: Int, maxLen: Int = 80): String {
        val text = chapters.getOrNull(chapterIndex.coerceIn(0, max(0, chapters.lastIndex)))?.text ?: return ""
        val paras = DocPager.paragraphs(text)
        val p = paras.getOrNull(para.coerceIn(0, max(0, paras.lastIndex))).orEmpty()
        return p.take(maxLen)
    }

    /** 书签按章下标优先匹配,并校验标题未被重新解析改变;否则退回按标题查找。 */
    fun bookmarkChapterIndex(chapters: List<ReaderChapter>, bookmark: NovelBookmark): Int {
        val idx = bookmark.chapterIndex
        if (idx in chapters.indices) {
            if (bookmark.chapter.isBlank() || chapters[idx].title == bookmark.chapter) return idx
        }
        if (bookmark.chapter.isBlank()) return if (chapters.isEmpty()) -1 else 0
        return chapters.indexOfFirst { it.title == bookmark.chapter }
    }

    fun containsCjk(text: String): Boolean {
        for (ch in text) {
            if (ch in '\u4e00'..'\u9fff') return true
        }
        return false
    }

    /** 15 秒换算成段落步长:按平均每秒约 5 字 × 语速估算,至少 1 段。 */
    fun paragraphsForSeconds(chapters: List<String>, from: Int, rate: Float, seconds: Int = 15): Int {
        if (chapters.isEmpty()) return 0
        val targetChars = max(1, (5f * rate * seconds).toInt())
        var sum = 0
        var n = 0
        var i = from
        while (i in chapters.indices && sum < targetChars) {
            sum += chapters[i].length.coerceAtLeast(1)
            n++
            i++
        }
        return max(1, n)
    }

    /**
     * 听书快进/快退:按当前已朗读字符位置换算 ±秒后的 (段落下标, 段内字符偏移)。
     * 每秒约 5 字 × 语速;结果限制在当前章节内,由调用方判断是否跨章。
     */
    fun seekInChapter(paragraphs: List<String>, para: Int, charOffset: Int, deltaSeconds: Int, rate: Float): Pair<Int, Int>? {
        if (paragraphs.isEmpty() || deltaSeconds == 0) return null
        var p = para.coerceIn(0, paragraphs.lastIndex)
        var off = charOffset.coerceIn(0, paragraphs[p].length)
        val delta = (5f * rate.coerceIn(0.5f, 3f) * deltaSeconds).toInt()
        var remaining = if (delta < 0) -delta else delta
        if (remaining <= 0) return p to off
        val dir = if (delta < 0) -1 else 1
        while (remaining > 0) {
            val len = paragraphs[p].length.coerceAtLeast(1)
            if (dir > 0) {
                val avail = (len - off).coerceAtLeast(0)
                if (remaining < avail) {
                    off += remaining
                    remaining = 0
                } else {
                    remaining -= avail
                    if (p >= paragraphs.lastIndex) {
                        off = paragraphs[p].length
                        remaining = 0
                    } else {
                        p++
                        off = 0
                    }
                }
            } else {
                val avail = off.coerceAtLeast(0)
                if (remaining < avail) {
                    off -= remaining
                    remaining = 0
                } else {
                    remaining -= avail
                    if (p <= 0) {
                        off = 0
                        remaining = 0
                    } else {
                        p--
                        off = paragraphs[p].length
                    }
                }
            }
        }
        return p to off
    }

    // ---------- 统计 ----------

    private fun dayFormat() = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }

    fun dayKey(ts: Long): String = dayFormat().format(Date(ts))

    fun shiftDay(dayKey: String, delta: Int): String? {
        return try {
            val cal = Calendar.getInstance()
            cal.time = dayFormat().parse(dayKey) ?: return null
            cal.add(Calendar.DAY_OF_YEAR, delta)
            dayFormat().format(cal.time)
        } catch (_: Exception) {
            null
        }
    }

    /** 连续打卡:从今天(或昨天)往前数连续有阅读记录的天数。 */
    fun streakDays(days: Set<String>, today: String): Int {
        var cursor = if (today in days) today else (shiftDay(today, -1) ?: return 0)
        if (cursor !in days) return 0
        var n = 0
        while (cursor in days) {
            n++
            cursor = shiftDay(cursor, -1) ?: break
        }
        return n
    }

    fun weekSeconds(daySeconds: Map<String, Long>, today: String): Long {
        var sum = 0L
        for (i in 0..6) {
            val k = shiftDay(today, -i) ?: continue
            sum += daySeconds[k] ?: 0L
        }
        return sum
    }
}

/** 目录抽屉的一行:卷分组标题或章节。 */
sealed interface TocRow {
    data class Volume(val title: String) : TocRow
    data class Chapter(val chapterIndex: Int, val title: String) : TocRow
}