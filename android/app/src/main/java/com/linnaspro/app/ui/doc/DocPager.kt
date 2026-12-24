package com.linnaspro.app.ui.doc

import com.linnaspro.app.DocChapterData
import com.linnaspro.app.DocReadData

/** 阅读器的一页(分页 / 竖屏滚动共用)。 */
data class DocPageData(
    val chapter: String,
    val title: String,
    val text: String,
    val page: Int,
    /** 所属章节在 chapters 中的下标(同名章节也能准确回查目录)。 */
    val chapterIndex: Int = 0,
)

/**
 * 文档阅读的纯逻辑:章节兜底 / 分页 / 关键词匹配计数 / 对话段落判定。
 * 不依赖 Android 框架,便于 JVM 单测(与 Web 端 DocReader 同一套分页口径)。
 */
/** 阅读器一次计算出的章节/分页/页起始段落,可跨次进入复用。 */
class DocPagedDoc(
    val chapters: List<ReaderChapter>,
    val pages: List<DocPageData>,
    val pageStarts: IntArray,
)

/**
 * 大书分页缓存:分页结果只依赖文档内容,与字体字号屏宽无关。
 * 仅保留最近 2 本,避免长时间阅读占用过多内存;文档大小或修改时间变化时缓存键自动失效。
 */
object DocPageCache {
    private const val MAX_ENTRIES = 2
    private val entries = object : LinkedHashMap<String, DocPagedDoc>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, DocPagedDoc>?): Boolean = size > MAX_ENTRIES
    }

    fun keyOf(vpath: String, doc: DocReadData): String =
        "$vpath|${doc.size}|${doc.modTime}|${doc.text.length}|${doc.chapters.size}"

    @Synchronized
    fun get(key: String): DocPagedDoc? = entries[key]

    @Synchronized
    fun put(key: String, value: DocPagedDoc) {
        entries[key] = value
    }

    /** 缓存命中直接复用;未命中则执行 [compute] 并写入缓存。 */
    fun getOrBuild(key: String, compute: () -> DocPagedDoc): DocPagedDoc {
        get(key)?.let { return it }
        val built = compute()
        put(key, built)
        return built
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }
}

object DocPager {
    const val MAX_PAGES = 300
    const val MIN_CHARS_PER_PAGE = 1200
    const val MAX_CHARS_PER_PAGE = 6000
    /** 单章上限:和服务端 24000 字一致,旧服务端未拆分时客户端再兜底,避免小说模式一次渲染整本书。 */
    const val MAX_CHAPTER_CHARS = 24000

    /** 全篇正文:超大纯文本文档服务端只下发 chapters,这里按章节拼回全文。 */
    fun fullText(doc: DocReadData): String =
        doc.text.ifBlank { chapters(doc).joinToString("\n\n") { it.text } }

    /** 没有 chapters 时整篇作为一章;标题取文件名去扩展名。 */
    fun chapters(doc: DocReadData): List<DocChapterData> {
        if (doc.chapters.isNotEmpty()) return boundChapters(doc.chapters)
        val title = doc.name.substringBeforeLast('.')
        return listOf(DocChapterData(title, doc.text))
    }

    /** 超长章节按段落 / 硬切拆成多段(标题加 " · N" 后缀),防止小说模式单个 LazyColumn item 过重。 */
    private fun boundChapters(chs: List<DocChapterData>): List<DocChapterData> {
        if (chs.none { it.text.length > MAX_CHAPTER_CHARS }) return chs
        val out = ArrayList<DocChapterData>(chs.size + 4)
        chs.forEachIndexed { ci, ch ->
            if (ch.text.length <= MAX_CHAPTER_CHARS) {
                out += ch
                return@forEachIndexed
            }
            val base = ch.title.ifEmpty { (ci + 1).toString() }
            var start = 0
            var part = 1
            while (start < ch.text.length) {
                var end = minOf(start + MAX_CHAPTER_CHARS, ch.text.length)
                if (end < ch.text.length) {
                    val nl = ch.text.lastIndexOf('\n', end)
                    if (nl > start + MAX_CHAPTER_CHARS / 2) end = nl
                }
                val name = if (part == 1) ch.title else "$base · $part"
                out += ch.copy(title = name, text = ch.text.substring(start, end))
                start = end
                part++
            }
        }
        return out
    }

    fun paragraphs(text: String): List<String> =
        text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }

    /** 按段落边界切页:每页 1200–6000 字(按全书长度动态放大并设上限,超大 TXT 不会出现超长单页)。 */
    fun pages(doc: DocReadData): List<DocPageData> {
        val chs = chapters(doc)
        if (chs.all { it.text.isBlank() }) return emptyList()
        // 只按章节文本统计长度,不先 join 成几十 MB 的全文,避免大文档分页时内存翻倍。
        val totalLen = chs.sumOf { it.text.length }
        val per = minOf(MAX_CHARS_PER_PAGE, maxOf(MIN_CHARS_PER_PAGE, (totalLen + MAX_PAGES - 1) / MAX_PAGES))
        val out = mutableListOf<DocPageData>()
        val title = doc.name.substringBeforeLast('.')
        chs.forEachIndexed { ci, ch ->
            val paras = paragraphs(ch.text)
            var buf = StringBuilder()
            fun flush() {
                val body = buf.toString().trim()
                if (body.isNotEmpty()) {
                    out += DocPageData(
                        chapter = ch.title.ifEmpty { (ci + 1).toString() },
                        title = title,
                        text = body,
                        page = out.size + 1,
                        chapterIndex = ci,
                    )
                }
                buf = StringBuilder()
            }
            for (p in paras) {
                if (p.length > per) {
                    // 超长单段(例如没有换行的 TXT)按上限硬切,避免生成几万字的巨型页。
                    flush()
                    var s = 0
                    while (s < p.length) {
                        val e = minOf(s + per, p.length)
                        out += DocPageData(
                            chapter = ch.title.ifEmpty { (ci + 1).toString() },
                            title = title,
                            text = p.substring(s, e),
                            page = out.size + 1,
                            chapterIndex = ci,
                        )
                        s = e
                    }
                    continue
                }
                if (buf.isNotEmpty() && buf.length + p.length + 1 > per) flush()
                if (buf.isNotEmpty()) buf.append("\n\n")
                buf.append(p)
            }
            flush()
        }
        return out
    }

    /** 全文命中数:直接按章累加,不拼全文副本(超大 TXT 搜索时省一半内存)。 */
    fun countDocMatches(doc: DocReadData, keyword: String): Int {
        val chs = doc.chapters
        if (chs.isNotEmpty()) return chs.sumOf { countMatches(it.text, keyword) }
        return countMatches(doc.text, keyword)
    }

    /** 每个目录项对应的起始页下标(0-based);空卷 / 空章指向后面最近的正文页,-1 表示后面没有正文。 */
    fun chapterStarts(pages: List<DocPageData>, chapterCount: Int): IntArray {
        val starts = IntArray(chapterCount) { -1 }
        for (p in pages) {
            val ci = p.chapterIndex
            if (ci in starts.indices && starts[ci] < 0) starts[ci] = (p.page - 1).coerceAtLeast(0)
        }
        var next = -1
        for (i in starts.indices.reversed()) {
            if (starts[i] >= 0) next = starts[i] else if (next >= 0) starts[i] = next
        }
        return starts
    }

    fun countMatches(text: String, keyword: String): Int {
        val k = keyword.trim().lowercase()
        if (k.isEmpty() || text.isEmpty()) return 0
        val lower = text.lowercase()
        var n = 0
        var from = 0
        while (from <= lower.length) {
            val at = lower.indexOf(k, from)
            if (at < 0) break
            n++
            from = at + k.length
        }
        return n
    }

    /** 小说模式:以引号开头的段落按对话处理(不缩进)。 */
    fun isDialog(para: String): Boolean {
        val first = para.trimStart().firstOrNull()?.code ?: return false
        // “(0x201C) / 「(0x300C) / 『(0x300E) / "(0x22)
        return first == 0x201C || first == 0x300C || first == 0x300E || first == 0x22
    }

    /** 阅读进度(0..100)。 */
    fun progress(index: Int, total: Int): Int {
        if (total <= 0) return 0
        return ((index + 1) * 100 / total).coerceIn(0, 100)
    }
}