package com.linnaspro.app

import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 告警中心:空间/健康告警列表 + 单条 / 全部标记已读。
 * 数据来自 /api/alerts(与总览页同源);已恢复的告警仍保留展示,标「已恢复」。
 */
class AlertsActivity : ScreenScaffold() {

    private var unread = 0
    private var items: List<JSONObject> = emptyList()

    override fun title() = getString(R.string.alerts_title)

    override fun onCreateScreen() {
        addHeaderAction(getString(R.string.alerts_ack_all)) { ackAll() }
        addHeaderAction(getString(R.string.action_refresh)) { load() }
        load()
    }

    private fun load() {
        clearContent()
        addLoading()
        lifecycleScope.launch {
            val resp = try {
                withContext(Dispatchers.IO) { client.alerts() }
            } catch (e: Exception) {
                clearContent()
                addEmptyState(getString(R.string.read_failed_title), e.message ?: getString(R.string.alerts_read_failed_body))
                return@launch
            }
            unread = resp.optInt("unread")
            val arr: JSONArray = resp.optJSONArray("items") ?: JSONArray()
            items = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            render()
        }
    }

    private fun render() {
        clearContent()
        val active = items.count { it.optBoolean("active") }

        addSectionHeader(getString(R.string.alerts_overview))
        addIconRow(
            R.drawable.ic_history,
            getString(R.string.alerts_status),
            getString(R.string.alerts_summary, items.size, active),
            value = if (unread > 0) getString(R.string.alerts_unread_count, unread) else getString(R.string.alerts_ack_all),
            tintAttr = if (unread > 0) R.attr.lDanger else R.attr.lPrimary,
        )

        addSectionHeader(getString(R.string.alerts_list))
        if (items.isEmpty()) {
            addEmptyState(getString(R.string.alerts_empty), getString(R.string.alerts_empty_hint))
            return
        }
        for (a in items) {
            val isActive = a.optBoolean("active")
            val acked = a.optBoolean("acked")
            val level = a.optString("level")
            val libId = a.optString("libId")
            val subtitle = buildString {
                append(if (isActive) getString(R.string.alerts_state_active) else getString(R.string.alerts_state_recovered))
                append(" · ").append(formatTs(a.optLong("lastAt")))
                if (libId.isNotBlank()) append(" · ").append(libId)
            }
            addIconRow(
                R.drawable.ic_info,
                a.optString("text").ifBlank { getString(R.string.alerts_space) },
                subtitle = subtitle,
                value = if (acked) getString(R.string.alerts_read) else getString(R.string.alerts_unread),
                tintAttr = when {
                    isActive && level == "warn" -> R.attr.lDanger
                    isActive -> R.attr.lPrimary
                    else -> R.attr.lTextDim
                },
            ) { onItemClick(a, acked) }
        }
    }

    private fun onItemClick(a: JSONObject, acked: Boolean) {
        if (!acked) {
            // 未读:点击即标记该条已读,与服务端 ack 语义一致。
            val id = a.optString("id")
            if (id.isBlank()) return
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) { client.ackAlerts(listOf(id)) }
                    load()
                } catch (e: Exception) {
                    toast(getString(R.string.alerts_mark_failed, e.message ?: ""))
                }
            }
            return
        }
        val sheet = Sheet(this, a.optString("text").ifBlank { getString(R.string.alerts_detail) })
        sheet.keyValue(getString(R.string.alerts_level), if (a.optString("level") == "warn") getString(R.string.alerts_level_warn) else getString(R.string.alerts_level_info))
        sheet.keyValue(getString(R.string.label_status), if (a.optBoolean("active")) getString(R.string.alerts_state_active) else getString(R.string.alerts_state_recovered))
        sheet.keyValue(getString(R.string.alerts_first_seen), formatTs(a.optLong("firstAt")))
        sheet.keyValue(getString(R.string.alerts_last_seen), formatTs(a.optLong("lastAt")))
        if (a.optString("libId").isNotBlank()) sheet.keyValue(getString(R.string.alerts_library), a.optString("libId"))
        sheet.keyValue(getString(R.string.alerts_id), a.optString("id"), mono = true)
        sheet.tonal(getString(R.string.action_close)) { sheet.dismiss() }
        sheet.show()
    }

    private fun ackAll() {
        if (unread <= 0) {
            toast(getString(R.string.alerts_no_unread))
            return
        }
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { client.ackAlerts(emptyList(), all = true) }
                toast(getString(R.string.alerts_all_acked))
                load()
            } catch (e: Exception) {
                toast(getString(R.string.alerts_mark_failed, e.message ?: ""))
            }
        }
    }
}
