package com.linnaspro.app.domain

import com.linnaspro.app.Entry
import java.util.Calendar

/** 媒体时间线的分组键(年 / 月);[year] 为 0 表示条目没有可用的修改时间。 */
data class MediaMonthKey(val year: Int, val month: Int) {
    val isKnown: Boolean get() = year > 0 && month in 1..12
}

/**
 * D1:媒体库「照片 / 视频」平铺模式的按月分组(纯逻辑,JVM 可单测)。
 *
 * 组间按时间倒序(最新月份在最前),组内按修改时间倒序;没有修改时间的条目归入
 * 末尾的「未知时间」组,避免老数据被塞进 1970 年 1 月。音频不分组,调用方不经过这里。
 */
object MediaMonthGrouping {

    /** 秒级时间戳 → 年月(设备默认时区;minSdk 24 不引入 java.time)。 */
    fun monthOfSeconds(ts: Long): MediaMonthKey {
        if (ts <= 0L) return MediaMonthKey(0, 0)
        val cal = Calendar.getInstance()
        cal.timeInMillis = ts * 1000L
        return MediaMonthKey(cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1)
    }

    /**
     * @param entries 媒体条目(入参顺序不限)
     * @param monthOf 时间戳 → 年月,默认按设备时区;单测可注入固定映射
     */
    fun group(
        entries: List<Entry>,
        monthOf: (Long) -> MediaMonthKey = { ts -> monthOfSeconds(ts) },
    ): List<Pair<MediaMonthKey, List<Entry>>> {
        if (entries.isEmpty()) return emptyList()
        val buckets = LinkedHashMap<MediaMonthKey, MutableList<Entry>>()
        for (e in entries) {
            buckets.getOrPut(monthOf(e.modTime)) { mutableListOf() }.add(e)
        }
        return buckets.entries
            .sortedWith(
                compareByDescending<Map.Entry<MediaMonthKey, MutableList<Entry>>> { it.key.isKnown }
                    .thenByDescending { it.key.year }
                    .thenByDescending { it.key.month },
            )
            .map { (key, list) -> key to list.sortedByDescending { it.modTime } }
    }
}