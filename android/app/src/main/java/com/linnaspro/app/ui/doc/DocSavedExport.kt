package com.linnaspro.app.ui.doc

import android.content.Context
import com.linnaspro.app.FileFormat
import com.linnaspro.app.R
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Markdown 导出用的本地化文案(全部来自 string 资源,避免硬编码中文)。 */
data class DocExportLabels(
    val title: String,
    val summaryFmt: String,
    val listHeading: String,
    val emptyLists: String,
    val listTitleFmt: String,
    val emptyItems: String,
    val pathLineFmt: String,
    val progressLineFmt: String,
    val bookmarkHeading: String,
    val emptyBookmarks: String,
    val docHeadingFmt: String,
    val bookmarkPathFmt: String,
    val progressDone: String,
    val progressPctPageFmt: String,
    val progressPctFmt: String,
    val progressPageFmt: String,
    val progressNotStarted: String,
    val bookmarkFallback: String,
)

/**
 * 书单 / 书签导出(与 Web `docExport.ts` 同形):
 *  - JSON:字段与 /api/doc/saved 协议一致(booklists / bookmarks),Web 端可直接导入合并;
 *  - Markdown:便于阅读 / 整理的人读稿。
 * 纯逻辑,不触碰文件,便于单测;文案经 [DocExportLabels] 注入。
 */
object DocSavedExport {
    fun labels(ctx: Context): DocExportLabels = DocExportLabels(
        title = ctx.getString(R.string.doc_export_md_title),
        summaryFmt = ctx.getString(R.string.doc_export_md_summary),
        listHeading = ctx.getString(R.string.doc_export_md_list_heading),
        emptyLists = ctx.getString(R.string.doc_export_md_list_empty),
        listTitleFmt = ctx.getString(R.string.doc_export_md_list_title),
        emptyItems = ctx.getString(R.string.doc_export_md_list_items_empty),
        pathLineFmt = ctx.getString(R.string.doc_export_md_path),
        progressLineFmt = ctx.getString(R.string.doc_export_md_progress),
        bookmarkHeading = ctx.getString(R.string.doc_export_md_bookmark_heading),
        emptyBookmarks = ctx.getString(R.string.doc_export_md_bookmark_empty),
        docHeadingFmt = ctx.getString(R.string.doc_export_md_doc_heading),
        bookmarkPathFmt = ctx.getString(R.string.doc_export_md_bookmark_path),
        progressDone = ctx.getString(R.string.doc_export_md_read_done),
        progressPctPageFmt = ctx.getString(R.string.doc_export_md_read_pct_page),
        progressPctFmt = ctx.getString(R.string.doc_export_md_read_pct),
        progressPageFmt = ctx.getString(R.string.doc_export_md_page_only),
        progressNotStarted = ctx.getString(R.string.doc_export_md_not_started),
        bookmarkFallback = ctx.getString(R.string.doc_export_md_bookmark),
    )

    private fun isoUtc(now: Long): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(now))

    private fun localTime(now: Long): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(now))

    /** 文件名日期后缀 yyyyMMdd。 */
    fun dateTag(now: Long): String = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date(now))

    private fun progressText(labels: DocExportLabels, pct: Int, page: Int): String {
        val p = pct.coerceIn(0, 100)
        if (p >= 100) return labels.progressDone
        if (p > 0 && page > 0) return String.format(Locale.getDefault(), labels.progressPctPageFmt, p, page)
        if (p > 0) return String.format(Locale.getDefault(), labels.progressPctFmt, p)
        if (page > 0) return String.format(Locale.getDefault(), labels.progressPageFmt, page)
        return labels.progressNotStarted
    }

    private fun mdText(s: String): String = s.replace(Regex("[\\r\\n]+"), " ").trim()

    /** JSON 备份载荷(与 Web savedExportJson 同形)。 */
    fun exportJson(
        lists: List<DocBookList>,
        bookmarks: List<NovelBookmark>,
        now: Long = System.currentTimeMillis(),
    ): String {
        val root = JSONObject()
        root.put("app", "LinNasPro")
        root.put("version", 1)
        root.put("exportedAt", isoUtc(now))
        root.put("exportedAtMs", now)
        val ls = JSONArray()
        for (l in lists.take(DocBookLists.MAX_LISTS)) {
            val updatedAt = maxOf(
                l.updatedAt,
                l.createdAt,
                l.items.maxOfOrNull { it.at } ?: 0L,
            )
            val items = JSONArray()
            for (it in l.items.take(DocBookLists.MAX_ITEMS)) {
                items.put(JSONObject().apply {
                    put("path", it.vpath)
                    put("name", it.name)
                    put("size", it.size.coerceAtLeast(0L))
                    put("modTime", it.modTime.coerceAtLeast(0L))
                    put("page", it.page.coerceAtLeast(0))
                    put("pct", it.pct.coerceIn(0, 100))
                    put("at", it.at.coerceAtLeast(0L))
                })
            }
            ls.put(JSONObject().apply {
                put("id", l.id)
                put("name", l.name)
                put("createdAt", l.createdAt.coerceAtLeast(0L))
                put("updatedAt", updatedAt.coerceAtLeast(0L))
                put("items", items)
            })
        }
        root.put("booklists", ls)
        val bs = JSONArray()
        for (b in bookmarks.sortedByDescending { it.at }) {
            bs.put(JSONObject().apply {
                put("id", b.id)
                put("vpath", b.vpath)
                put("name", b.bookName.ifBlank { b.vpath.substringAfterLast('/') })
                put("page", 0)
                put("pct", b.pct.coerceIn(0, 100))
                put("chapterTitle", b.chapter)
                put("snippet", b.snippet)
                put("platform", "android")
                put("at", b.at.coerceAtLeast(0L))
            })
        }
        root.put("bookmarks", bs)
        return root.toString(2)
    }

    /** Markdown 整理稿:书单列表 + 书签(与 Web 文案口径一致)。 */
    fun exportMarkdown(
        lists: List<DocBookList>,
        bookmarks: List<NovelBookmark>,
        labels: DocExportLabels,
        now: Long = System.currentTimeMillis(),
    ): String {
        val locale = Locale.getDefault()
        val sb = StringBuilder()
        sb.append("# ").append(labels.title).append("\n\n")
        sb.append(
            String.format(locale, labels.summaryFmt, localTime(now), lists.size, bookmarks.size),
        ).append("\n\n")
        sb.append("## ").append(labels.listHeading).append("\n\n")
        if (lists.isEmpty()) sb.append("_").append(labels.emptyLists).append("_\n\n")
        lists.forEachIndexed { i, l ->
            sb.append(
                String.format(locale, labels.listTitleFmt, i + 1, mdText(l.name), l.items.size),
            ).append("\n\n")
            if (l.items.isEmpty()) {
                sb.append("_").append(labels.emptyItems).append("_\n\n")
            } else {
                l.items.forEachIndexed { k, it ->
                    sb.append("${k + 1}. **《${mdText(it.name)}》**\n")
                    sb.append("   ").append(String.format(locale, labels.pathLineFmt, mdText(it.vpath))).append("\n")
                    sb.append("   ").append(
                        String.format(
                            locale,
                            labels.progressLineFmt,
                            progressText(labels, it.pct, it.page),
                            FileFormat.size(it.size),
                        ),
                    ).append("\n")
                }
                sb.append("\n")
            }
        }
        sb.append("## ").append(labels.bookmarkHeading).append("\n\n")
        if (bookmarks.isEmpty()) {
            sb.append("_").append(labels.emptyBookmarks).append("_\n\n")
        } else {
            val byDoc = LinkedHashMap<String, MutableList<NovelBookmark>>()
            for (b in bookmarks) byDoc.getOrPut(b.vpath) { mutableListOf() }.add(b)
            for ((path, arr) in byDoc) {
                val name = arr.first().bookName.ifBlank { path.substringAfterLast('/') }
                sb.append(String.format(locale, labels.docHeadingFmt, mdText(name))).append("\n\n")
                sb.append(String.format(locale, labels.bookmarkPathFmt, mdText(path))).append("\n\n")
                for (b in arr.sortedByDescending { it.at }) {
                    val parts = ArrayList<String>()
                    if (b.chapter.isNotBlank()) parts.add(mdText(b.chapter))
                    if (b.pct > 0) parts.add("${b.pct.coerceIn(0, 100)}%")
                    sb.append("- ${parts.joinToString(" · ").ifBlank { labels.bookmarkFallback }}\n")
                    if (b.snippet.isNotBlank()) sb.append("  > ${mdText(b.snippet)}\n")
                }
                sb.append("\n")
            }
        }
        return sb.toString().trimEnd() + "\n"
    }
}