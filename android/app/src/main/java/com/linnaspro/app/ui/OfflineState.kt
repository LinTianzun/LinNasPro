package com.linnaspro.app.ui

import com.linnaspro.app.R

/**
 * 离线三态判定 + 文案(纯逻辑,无副作用,便于 JVM 单测)。
 *
 * 响应式全局状态在 `ui/offline/NetworkStatus.kt`;Compose 横幅在
 * `ui/offline/OfflineBanner.kt`。这里只放「怎么判定、用哪条文案」的纯函数,
 * 文案本体在 strings_offline.xml(中英),函数只返回 string 资源 id。
 */
enum class OfflineState { ONLINE, OFFLINE, DEGRADED }

/** 缓存时间的新鲜度档位。 */
enum class AgeUnit { JUST_NOW, MINUTES, HOURS, DAYS }

data class CacheAge(val unit: AgeUnit, val count: Int)

/** 连续网络级失败达到该次数即视为 degraded(弱网/服务端暂时不可达)。 */
const val OFFLINE_FAILURE_THRESHOLD = 2

/** 把「网络可用性 + 连续失败次数」合成三态。 */
fun computeOfflineState(
    online: Boolean,
    consecutiveFailures: Int,
    threshold: Int = OFFLINE_FAILURE_THRESHOLD,
): OfflineState {
    if (!online) return OfflineState.OFFLINE
    val limit = if (threshold > 0) threshold else OFFLINE_FAILURE_THRESHOLD
    return if (consecutiveFailures >= limit) OfflineState.DEGRADED else OfflineState.ONLINE
}

/**
 * 是否允许退化到缓存:只有「网络级失败」(没有 HTTP 状态码,code<=0)才用缓存。
 * 403/404/5xx 等真实错误必须如实提示,不能被缓存掩盖。
 */
fun shouldUseCache(httpCode: Int): Boolean = httpCode <= 0

/** 该失败是否属于网络级失败(用于累计 degraded)。 */
fun isNetworkLevelFailure(httpCode: Int): Boolean = shouldUseCache(httpCode)

/** 把缓存时间戳换算成「刚刚 / N 分钟前 / N 小时前 / N 天前」的档位。 */
fun cacheAge(cachedAtMs: Long, nowMs: Long = System.currentTimeMillis()): CacheAge {
    val diff = nowMs - cachedAtMs
    if (diff <= 0L) return CacheAge(AgeUnit.JUST_NOW, 0)
    val minutes = (diff / 60_000L).toInt()
    if (minutes < 1) return CacheAge(AgeUnit.JUST_NOW, 0)
    if (minutes < 60) return CacheAge(AgeUnit.MINUTES, minutes)
    val hours = minutes / 60
    if (hours < 24) return CacheAge(AgeUnit.HOURS, hours)
    return CacheAge(AgeUnit.DAYS, hours / 24)
}

/** 缓存时间的文案资源 id(供 UI 配合 count 做格式化)。 */
fun cacheAgeTextRes(age: CacheAge): Int = when (age.unit) {
    AgeUnit.JUST_NOW -> R.string.offline_just_now
    AgeUnit.MINUTES -> R.string.offline_age_minutes
    AgeUnit.HOURS -> R.string.offline_age_hours
    AgeUnit.DAYS -> R.string.offline_age_days
}

/** 顶部横幅基础文案资源 id;ONLINE 返回 0 表示不显示。 */
fun bannerTextRes(state: OfflineState): Int = when (state) {
    OfflineState.ONLINE -> 0
    OfflineState.OFFLINE -> R.string.offline_banner_offline
    OfflineState.DEGRADED -> R.string.offline_banner_degraded
}
