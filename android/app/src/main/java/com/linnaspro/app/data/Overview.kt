package com.linnaspro.app.data

import org.json.JSONObject

/**
 * 首页/概览数据(/api/overview 的客户端投影)。
 *
 * 服务端单子查询失败只降级对应项、始终 200,所以这里所有字段都按「缺省 = 0/空」解析,
 * 页面据此显示「暂无数据」而不是崩。数值单位统一 MB(与 libs 一致),bytes 为 B。
 */
data class Overview(
    val version: String = "",
    val libs: List<OverviewLib> = emptyList(),
    val freeMB: Double = 0.0,
    val totalMB: Double = 0.0,
    val files: Long = 0,
    val bytes: Long = 0,
    val kinds: Map<String, Long> = emptyMap(),
    val indexFiles: Long = 0,
    val indexScanning: Boolean = false,
    val indexLastScan: String = "",
    val trash: Int = 0,
    val shares: Int = 0,
    val devices: Int = 0,
    val unreadAlerts: Int = 0,
    val uploads: Int = 0,
    val spaceWarnPercent: Int = 10,
    val spaceCriticalPercent: Int = 3,
) {
    val usedPercent: Int
        get() = if (totalMB <= 0.0) 0 else ((totalMB - freeMB) / totalMB * 100).toInt().coerceIn(0, 100)

    /** 剩余空间百分比（服务端阈值口径是「可用空间」而非「已用」）。 */
    val freePercent: Int get() = (100 - usedPercent).coerceIn(0, 100)

    val inWarn: Boolean get() = freePercent <= spaceWarnPercent
    val inCritical: Boolean get() = freePercent <= spaceCriticalPercent
}

data class OverviewLib(
    val id: Long = 0,
    val name: String = "",
    val path: String = "",
    val freeMB: Double = 0.0,
    val totalMB: Double = 0.0,
    val files: Long = 0,
    val bytes: Long = 0,
    val readOnly: Boolean = false,
    val offline: Boolean = false,
    val mediaType: String = "",
) {
    val usedPercent: Int
        get() = if (totalMB <= 0.0) 0 else ((totalMB - freeMB) / totalMB * 100).toInt().coerceIn(0, 100)
}

/** 解析 /api/overview。任何字段缺失都退化为默认值,不抛异常。 */
fun parseOverview(o: JSONObject): Overview {
    val totals = o.optJSONObject("totals") ?: JSONObject()
    val index = o.optJSONObject("index") ?: JSONObject()
    val kindsObj = o.optJSONObject("kinds") ?: JSONObject()
    val kinds = buildMap {
        for (k in kindsObj.keys()) put(k, kindsObj.optLong(k))
    }
    val libs = o.optJSONArray("libs")?.let { arr ->
        (0 until arr.length()).mapNotNull { i ->
            val e = arr.optJSONObject(i) ?: return@mapNotNull null
            OverviewLib(
                id = e.optLong("id"),
                name = e.optString("name"),
                path = e.optString("path"),
                freeMB = e.optDouble("freeMB"),
                totalMB = e.optDouble("totalMB"),
                files = e.optLong("files"),
                bytes = e.optLong("bytes"),
                readOnly = e.optBoolean("readOnly"),
                offline = e.optBoolean("offline"),
                mediaType = e.optString("mediaType"),
            )
        }
    } ?: emptyList()
    return Overview(
        version = o.optString("version"),
        libs = libs,
        freeMB = totals.optDouble("freeMB"),
        totalMB = totals.optDouble("totalMB"),
        files = totals.optLong("files"),
        bytes = totals.optLong("bytes"),
        kinds = kinds,
        indexFiles = index.optLong("fileCount"),
        indexScanning = index.optBoolean("scanning"),
        indexLastScan = index.optString("lastScan"),
        trash = o.optInt("trash"),
        shares = o.optInt("shares"),
        devices = o.optInt("devices"),
        unreadAlerts = o.optInt("unreadAlerts"),
        uploads = o.optInt("uploads"),
        spaceWarnPercent = o.optInt("spaceWarnPercent", 85),
        spaceCriticalPercent = o.optInt("spaceCriticalPercent", 95),
    )
}
