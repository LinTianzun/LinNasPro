package com.linnaspro.app

/** 告警中心的状态筛选。 */
enum class AlertFilter { All, Unread, Active, Recovered }

/** 按筛选口径判断一条告警是否可见(未读 = 未 ack;生效中 / 已恢复来自服务端 active)。 */
internal fun alertFilterMatches(filter: AlertFilter, active: Boolean, acked: Boolean): Boolean = when (filter) {
    AlertFilter.All -> true
    AlertFilter.Unread -> !acked
    AlertFilter.Active -> active
    AlertFilter.Recovered -> !active
}