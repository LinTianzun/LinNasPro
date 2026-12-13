package com.linnaspro.app

import com.linnaspro.app.ui.notify.NotifyItem
import org.json.JSONArray
import org.json.JSONObject

// ---------- 通知中心 API:GET /api/notifications 与 POST /api/notifications/ack ----------

/** 一次 /api/notifications 拉取的整包结果:条目列表 + 全类型未读数 + 生成时间。 */
internal data class NotificationsPage(
    val items: List<NotifyItem>,
    val unread: Int,
    val generatedAt: Long,
)

/**
 * GET /api/notifications。
 *
 * @param type 可选类型集合(disk/index/backup/upload/system);为空表示不过滤。
 * @param unreadOnly 仅返回未读(unread=1)。
 * @param limit 条数上限(服务端默认 100、最大 200)。
 *
 * 响应 {items, unread, generatedAt};unread 始终是全类型未读总数。
 */
internal fun LinNasProClient.notifications(
    type: Set<String>? = null,
    unreadOnly: Boolean = false,
    limit: Int = 100,
): NotificationsPage {
    val query = LinkedHashMap<String, String>()
    if (!type.isNullOrEmpty()) query["type"] = type.joinToString(",")
    if (unreadOnly) query["unread"] = "1"
    query["limit"] = limit.toString()

    val root = JSONObject(get("/api/notifications", query))
    val arr = root.optJSONArray("items") ?: JSONArray()
    val items = ArrayList<NotifyItem>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        items += NotifyItem(
            id = o.optString("id"),
            type = o.optString("type"),
            level = o.optString("level", "info"),
            title = o.optString("title"),
            detail = o.optString("detail"),
            time = o.optLong("time"),
            link = o.optString("link"),
            acked = o.optBoolean("acked"),
            active = o.optBoolean("active", true),
        )
    }
    return NotificationsPage(items, root.optInt("unread"), root.optLong("generatedAt"))
}

/**
 * POST /api/notifications/ack {ids?, all?} → 返回标注后的全类型未读数。
 * all=true 时清空全部未读;否则只标记 ids 中存在且当前仍有效的条目。
 */
internal fun LinNasProClient.ackNotifications(ids: List<String>, all: Boolean = false): Int {
    val body = JSONObject().put("all", all)
    if (ids.isNotEmpty()) body.put("ids", JSONArray(ids))
    val resp = JSONObject(post("/api/notifications/ack", body.toString()))
    return resp.optInt("unread")
}
