package com.linnaspro.app.ui.search

import com.linnaspro.app.ContentHit

/** 搜索范围(对齐 Web 搜索 v2):全部 = 文件名 + 正文;文件名;文件夹;正文。 */
enum class SearchScope { All, Name, Dir, Content }

/**
 * 一次搜索要发起的请求:
 * - [nameType] 非空则请求 /api/search(值为服务端支持的 all|file|dir);
 * - [wantsContent] 为真则请求 /api/search/content。
 */
internal data class SearchSpec(val nameType: String?, val wantsContent: Boolean)

internal fun searchSpecFor(scope: SearchScope, type: String): SearchSpec = when (scope) {
    SearchScope.All -> SearchSpec(type, true)
    SearchScope.Name -> SearchSpec(type, false)
    SearchScope.Dir -> SearchSpec(SEARCH_TYPE_DIR, false)
    SearchScope.Content -> SearchSpec(null, true)
}

/** 正文命中最多展示两段非空片段(服务端已按关键词截取)。 */
internal fun searchSnippetLines(hit: ContentHit): List<String> =
    hit.snippets.map { it.trim() }.filter { it.isNotEmpty() }.take(2)

/** 结果总数:文件名命中 + 正文命中。 */
internal fun searchResultTotal(nameCount: Int, contentCount: Int): Int = nameCount + contentCount