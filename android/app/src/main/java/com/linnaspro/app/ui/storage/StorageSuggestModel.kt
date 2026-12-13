package com.linnaspro.app.ui.storage

import com.linnaspro.app.FileFormat
import org.json.JSONObject

/**
 * 存储页「一键清理建议」的纯数据层。
 *
 * 服务端 `GET /api/storage/suggestions` 原样下发：
 * `{items:[{id,kind,title,detail,bytes,count,paths[]}],totalReclaimBytes,generatedAt}`。
 * 这里只做最小解析与展示用的排序/汇总，方便单测；不含 Compose、不持有 Android 依赖。
 */

/** 建议种类（与服务端 analysis_suggest.go 对齐）。 */
const val SUGGEST_KIND_DUPLICATE = "duplicate"
const val SUGGEST_KIND_LARGE = "large"
const val SUGGEST_KIND_STALE = "stale"

/** 一条清理建议。 */
data class StorageSuggestion(
    val id: String,
    val kind: String,
    val title: String,
    val detail: String,
    val bytes: Long,
    val count: Int,
    val paths: List<String>,
)

/** 一次建议响应：items + 汇总 + 生成时间。 */
data class StorageSuggestions(
    val items: List<StorageSuggestion>,
    val totalReclaimBytes: Long,
    val generatedAt: Long,
) {
    val isEmpty: Boolean get() = items.isEmpty()
}

/**
 * 从服务端的 suggestions JSON 解析成 [StorageSuggestions]。
 *
 * 容错策略：入参为 null / 非对象 / items 缺失或不是数组时，一律返回空结果；
 * 单条里缺字段用默认值补齐（bytes/count 缺失记 0，paths 缺失记空）。
 * totalReclaimBytes 缺失或 ≤0 时回退为按 kind 汇总的 [reclaimBytes]。
 */
fun parseSuggestions(json: JSONObject?): StorageSuggestions {
    if (json == null) return StorageSuggestions(emptyList(), 0L, 0L)
    val arr = json.optJSONArray("items")
    val items = ArrayList<StorageSuggestion>()
    if (arr != null) {
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val paths = ArrayList<String>()
            val pathsArr = o.optJSONArray("paths")
            if (pathsArr != null) {
                for (j in 0 until pathsArr.length()) {
                    val p = pathsArr.optString(j, "")
                    if (p.isNotEmpty()) paths.add(p)
                }
            }
            items.add(
                StorageSuggestion(
                    id = o.optString("id", ""),
                    kind = o.optString("kind", ""),
                    title = o.optString("title", ""),
                    detail = o.optString("detail", ""),
                    bytes = o.optLong("bytes", 0L),
                    count = o.optInt("count", 0),
                    paths = paths,
                )
            )
        }
    }
    val total = json.optLong("totalReclaimBytes", 0L)
    return StorageSuggestions(
        items = items,
        totalReclaimBytes = if (total > 0L) total else reclaimBytes(items),
        generatedAt = json.optLong("generatedAt", 0L),
    )
}

/**
 * 排序权重：重复 → 大文件 → 长期未动，未知种类排最后。
 * 同权重内按字节数从大到小，再按 id 稳定排序。
 */
fun suggestKindRank(kind: String): Int = when (kind) {
    SUGGEST_KIND_DUPLICATE -> 0
    SUGGEST_KIND_LARGE -> 1
    SUGGEST_KIND_STALE -> 2
    else -> 3
}

/** 展示顺序：先按种类权重，再按可回收体积降序，最后按 id 保证稳定。 */
fun sortSuggestions(items: List<StorageSuggestion>): List<StorageSuggestion> =
    items.sortedWith(
        compareBy<StorageSuggestion> { suggestKindRank(it.kind) }
            .thenByDescending { it.bytes }
            .thenBy { it.id }
    )

/**
 * 可回收体积汇总：只累加「重复」与「长期未动」两类（大文件属于用户资产，不建议默认计入可回收）。
 * 为 0 时由 [parseSuggestions] 作为 totalReclaimBytes 的回退值。
 */
fun reclaimBytes(items: List<StorageSuggestion>): Long =
    items.filter { it.kind == SUGGEST_KIND_DUPLICATE || it.kind == SUGGEST_KIND_STALE }
        .sumOf { it.bytes }

/** 体积格式化，统一走 [FileFormat.size]，便于单测直接断言。 */
fun suggestBytesText(bytes: Long): String = FileFormat.size(bytes)
