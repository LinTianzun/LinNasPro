package com.linnaspro.app
import com.linnaspro.app.ui.sheet.InfoRow
import com.linnaspro.app.ui.sheet.InfoSection
import com.linnaspro.app.ui.sheet.InfoSheet
import com.linnaspro.app.ui.sheet.InfoSheetState
import com.linnaspro.app.ui.sheet.SheetHost

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.SubEmpty
import com.linnaspro.app.ui.common.SubLoading
import com.linnaspro.app.ui.common.SubRow
import com.linnaspro.app.ui.common.SubSection
import com.linnaspro.app.ui.common.SubStats
import com.linnaspro.app.ui.errtext.ErrorText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * 告警中心:空间/健康告警列表 + 单条 / 全部标记已读。 * 数据来自 /api/alerts(与总览页同源);已恢复的告警仍保留展示,标「已恢复」。 * v6 重绘:正文改为 Compose(材质卡 + 概览统计),数据/交互口径不变。 */
class AlertsActivity : ScreenScaffold() {
    /** A-18:告警详情走 Compose 详情弹层。 */
    private val sheets = SheetHost(this)

    private val itemsState = mutableStateOf<List<JSONObject>>(emptyList())
    private val unreadState = mutableStateOf(0)
    private val loadingState = mutableStateOf(true)
    private val errorState = mutableStateOf<String?>(null)

    override fun title() = getString(R.string.alerts_title)

    override fun onCreateScreen() {
        addHeaderAction(getString(R.string.alerts_ack_all)) { ackAll() }
        addHeaderAction(getString(R.string.action_refresh)) { load() }
        composeScreen { AlertsBody() }
        load()
    }

    private fun load() {
        loadingState.value = true
        errorState.value = null
        lifecycleScope.launch {
            val resp = try {
                withContext(Dispatchers.IO) { client.alerts() }
            } catch (e: Exception) {
                ErrorText.logError(e)
                errorState.value = ErrorText.friendlyText(this@AlertsActivity, e, R.string.alerts_read_failed_body)
                loadingState.value = false
                return@launch
            }
            unreadState.value = resp.optInt("unread")
            val arr: JSONArray = resp.optJSONArray("items") ?: JSONArray()
            itemsState.value = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            loadingState.value = false
        }
    }

    @Composable
    private fun AlertsBody() {
        val items = itemsState.value
        val unread = unreadState.value
        val loading = loadingState.value
        val error = errorState.value
        SubColumn {
            if (loading && items.isEmpty()) {
                SubLoading()
            } else if (error != null) {
                SubEmpty(getString(R.string.read_failed_title), error)
            } else {
                val active = items.count { it.optBoolean("active") }
                SubSection(getString(R.string.alerts_overview))
                SubStats(
                    listOf(
                        items.size.toString() to getString(R.string.alerts_status),
                        active.toString() to getString(R.string.alerts_list),
                        unread.toString() to getString(R.string.alerts_unread),
                    ),
                )
                SubSection(getString(R.string.alerts_list))
                if (items.isEmpty()) {
                    SubEmpty(getString(R.string.alerts_empty), getString(R.string.alerts_empty_hint), EmptyKind.Generic)
                } else {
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
                        val tint = when {
                            isActive && level == "warn" -> LocalLinNasColors.current.danger
                            isActive -> LocalLinNasColors.current.primary
                            else -> LocalLinNasColors.current.textDim
                        }
                        SubRow(
                            iconRes = R.drawable.ic_info,
                            title = a.optString("text").ifBlank { getString(R.string.alerts_space) },
                            subtitle = subtitle,
                            trailing = if (acked) getString(R.string.alerts_read) else getString(R.string.alerts_unread),
                            tint = tint,
                            onClick = { onItemClick(a, acked) },
                        )
                    }
                }
            }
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
                    ErrorText.logError(e)
                    toast(ErrorText.friendlyText(this@AlertsActivity, e, R.string.err_generic))
                }
            }
            return
        }
        val rows = mutableListOf<InfoRow>()
        rows += InfoRow(getString(R.string.alerts_level), if (a.optString("level") == "warn") getString(R.string.alerts_level_warn) else getString(R.string.alerts_level_info))
        rows += InfoRow(getString(R.string.label_status), if (a.optBoolean("active")) getString(R.string.alerts_state_active) else getString(R.string.alerts_state_recovered))
        rows += InfoRow(getString(R.string.alerts_first_seen), formatTs(a.optLong("firstAt")))
        rows += InfoRow(getString(R.string.alerts_last_seen), formatTs(a.optLong("lastAt")))
        if (a.optString("libId").isNotBlank()) rows += InfoRow(getString(R.string.alerts_library), a.optString("libId"))
        rows += InfoRow(getString(R.string.alerts_id), a.optString("id"), mono = true)
        sheets.show {
            InfoSheet(
                InfoSheetState(
                    title = a.optString("text").ifBlank { getString(R.string.alerts_detail) },
                    sections = listOf(InfoSection(getString(R.string.alerts_detail), rows)),
                    closeLabel = getString(R.string.action_close),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun ackAll() {
        if (unreadState.value <= 0) {
            toast(getString(R.string.alerts_no_unread))
            return
        }
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { client.ackAlerts(emptyList(), all = true) }
                toast(getString(R.string.alerts_all_acked))
                load()
            } catch (e: Exception) {
                ErrorText.logError(e)
                toast(ErrorText.friendlyText(this@AlertsActivity, e, R.string.err_generic))
            }
        }
    }
}
