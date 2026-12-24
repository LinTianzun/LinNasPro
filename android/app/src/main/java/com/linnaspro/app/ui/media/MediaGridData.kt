package com.linnaspro.app.ui.media

import com.linnaspro.app.Entry
import com.linnaspro.app.FileKinds
import com.linnaspro.app.domain.MediaMonthGrouping
import com.linnaspro.app.domain.MediaMonthKey
import com.linnaspro.app.share.ShareIntake
import java.util.Locale

/** 文件夹模式下的一个子目录(由 vpath 推导,没有大小 / 修改时间概念)。 */
data class MediaFolderEntry(val name: String, val vpath: String)

/**
 * 媒体页内容流的一个条目 —— 由 [mediaGridItems] 算出,Compose 只负责把它画出来。
 *
 * 迁移前这套结构藏在 RecyclerView 的适配器里(Header / Watch / Media + 文件夹适配器的
 * Dir);现在它是纯数据,便于在 JVM 单测里验证分组 / 排序 / 过滤规则。
 */
sealed interface MediaGridItem {

    /** 平铺网格的月份分组标题([month].isKnown == false 即「未知时间」组)。 */
    data class MonthHeader(val month: MediaMonthKey, val count: Int) : MediaGridItem

    /** 文件夹模式的分区标题(子目录区 / 直属媒体区,[folders] 区分两者)。 */
    data class SectionHeader(val folders: Boolean, val count: Int) : MediaGridItem

    /** 顶部的「继续观看」卡。 */
    data class Watch(val rows: List<MediaWatchRow>) : MediaGridItem

    /** 文档类型平铺时的「小说阅读空间」入口卡。 */
    data object NovelEntry : MediaGridItem

    /** 文件夹模式的一行子目录。 */
    data class Folder(val entry: MediaFolderEntry) : MediaGridItem

    /** 一个媒体条目:网格里是方形卡片,列表里是单行(形态由 viewMode 决定)。 */
    data class Media(val entry: Entry) : MediaGridItem
}

/**
 * 媒体内容 → 渲染条目序列(纯函数,JVM 可单测)。
 *
 * 规则(与迁移前的两个 RecyclerView 适配器对齐,只有一处有意的差异):
 * 1. 文件夹模式只列当前目录:子目录(带「文件夹(n)」分区标题)+ 直属媒体(带「媒体(n)」
 *    分区标题);不显示「继续观看」卡(迁移前 controller 也从不给文件夹模式传续播数据);
 * 2. 平铺模式:先「继续观看」卡(非空时),再媒体;
 * 3. 月份分组只在「平铺 + 网格 + 调用方给了 [monthOf]」时出现(音频不分组,调用方传 null);
 *    **列表形态不再插月份标题** —— 紧凑清单里标题行会打断扫读,这是迁移后唯一的内容差异;
 * 4. 空分区 / 空分组不产生标题,不会出现「文件夹(0)」。
 *
 * @param entries 媒体条目(平铺模式=已载入的全部;文件夹模式=当前目录直属文件)
 * @param folders 文件夹模式的当前目录子目录
 * @param mode flat=平铺 / folder=文件夹
 * @param viewMode grid=网格 / list=列表
 * @param watch 「继续观看」卡数据(仅视频且平铺时调用方才会给非空值)
 * @param monthOf 时间戳 → 年月;null 表示不分组
 * @param showNovelEntry 文档类型且平铺时,在内容最前面插入「小说阅读空间」入口卡
 */
fun mediaGridItems(
    entries: List<Entry>,
    folders: List<MediaFolderEntry> = emptyList(),
    mode: String = "flat",
    viewMode: String = "grid",
    watch: List<MediaWatchRow> = emptyList(),
    monthOf: ((Long) -> MediaMonthKey)? = null,
    showNovelEntry: Boolean = false,
): List<MediaGridItem> {
    val out = ArrayList<MediaGridItem>(entries.size + folders.size + 4)
    if (mode == "folder") {
        if (folders.isNotEmpty()) {
            out += MediaGridItem.SectionHeader(folders = true, count = folders.size)
            folders.mapTo(out) { MediaGridItem.Folder(it) }
        }
        if (entries.isNotEmpty()) {
            out += MediaGridItem.SectionHeader(folders = false, count = entries.size)
            entries.mapTo(out) { MediaGridItem.Media(it) }
        }
        return out
    }
    if (watch.isNotEmpty()) out += MediaGridItem.Watch(watch)
    if (showNovelEntry) out += MediaGridItem.NovelEntry
    if (viewMode == "list" || monthOf == null || entries.isEmpty()) {
        entries.mapTo(out) { MediaGridItem.Media(it) }
        return out
    }
    for ((month, list) in MediaMonthGrouping.group(entries, monthOf)) {
        out += MediaGridItem.MonthHeader(month = month, count = list.size)
        list.mapTo(out) { MediaGridItem.Media(it) }
    }
    return out
}

/**
 * 列表形态的副标题:扩展名(大写)+ 文件大小(> 0 时),以 " · " 连接。
 *
 * 与迁移前 `item_media_list` 的 `msize` 文本完全一致(无扩展名时只剩大小;
 * 大小未知时只剩扩展名;两者都没有时为空串)。
 */
internal fun mediaListMeta(entry: Entry): String {
    val ext = FileKinds.extOf(entry.name)
    return listOfNotNull(
        ext.uppercase(Locale.US).takeIf { ext.isNotBlank() },
        entry.size.takeIf { it > 0 }?.let { ShareIntake.humanSize(it) },
    ).joinToString(" · ")
}