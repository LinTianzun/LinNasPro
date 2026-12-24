package com.linnaspro.app
import com.linnaspro.app.ui.sheet.InfoRow
import com.linnaspro.app.ui.sheet.InfoSection
import com.linnaspro.app.ui.sheet.InfoSheet
import com.linnaspro.app.ui.sheet.InfoSheetState
import com.linnaspro.app.ui.sheet.SheetHost

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubAction
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.SubEmpty
import com.linnaspro.app.ui.common.SubLoading
import com.linnaspro.app.ui.common.SubNote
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
    private val unreadState = androidx.compose.runtime.mutableIntStateOf(0)
    private val loadingState = mutableStateOf(true)
    private val errorState = mutableStateOf<String?>(null)
    private val filterState = mutableStateOf(AlertFilter.All)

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
                errorState.value = ErrorText.friendlyText(applicationContext, e, R.string.alerts_read_failed_body)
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
        val filter = filterState.value
        SubColumn {
            if (loading && items.isEmpty()) {
                SubLoading()
            } else if (error != null && items.isEmpty()) {
                SubEmpty(getString(R.string.read_failed_title), error)
                SubAction(getString(R.string.action_retry), primary = true) { load() }
            } else {
                val active = items.count { it.optBoolean("active") }
                val unreadCount = items.count { !it.optBoolean("acked") }
                SubSection(getString(R.string.alerts_overview))
                SubStats(
                    listOf(
                        items.size.toString() to getString(R.string.alerts_total),
                        active.toString() to getString(R.string.alerts_state_active),
                        unreadCount.toString() to getString(R.string.alerts_unread),
                    ),
                )
                if (error != null) {
                    SubNote(error)
                    SubAction(getString(R.string.action_retry)) { load() }
                }
                AlertFilterBar(filter) { filterState.value = it }
                SubSection(getString(R.string.alerts_list))
                val visible = items.filter {
                    alertFilterMatches(filter, active = it.optBoolean("active"), acked = it.optBoolean("acked"))
                }
                if (items.isEmpty()) {
                    SubEmpty(getString(R.string.alerts_empty), getString(R.string.alerts_empty_hint), EmptyKind.Generic)
                } else if (visible.isEmpty()) {
                    SubEmpty(
                        getString(R.string.alerts_no_match),
                        getString(R.string.alerts_no_match_hint),
                        EmptyKind.Generic,
                    )
                } else {
                    for (a in visible) {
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
        if (!acked) {
            // 未读:无论是否查看详情都补一次已读标记,但不打断详情弹层。
            val id = a.optString("id")
            if (id.isBlank()) return
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) { client.ackAlerts(listOf(id)) }
                    load()
                } catch (e: Exception) {
                    ErrorText.logError(e)
                    toast(getString(R.string.alerts_mark_failed, ErrorText.reason(applicationContext, e)))
                }
            }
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
                toast(ErrorText.friendlyText(applicationContext, e, R.string.err_generic))
            }
        }
    }
}

/** 告警状态筛选:全部 / 未读 / 生效中 / 已恢复。 */
@Composable
private fun AlertFilterBar(selected: AlertFilter, onSelect: (AlertFilter) -> Unit) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val items = listOf(
        AlertFilter.All to R.string.alerts_filter_all,
        AlertFilter.Unread to R.string.alerts_unread,
        AlertFilter.Active to R.string.alerts_state_active,
        AlertFilter.Recovered to R.string.alerts_state_recovered,
    )
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(top = 4.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { (filter, labelRes) ->
            val active = filter == selected
            val lin = LocalLinNasColors.current
            Box(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (active) lin.primary.copy(alpha = 0.16f) else lin.surfaceHigh.copy(alpha = 0.45f))
                    .border(1.dp, if (active) lin.primary.copy(alpha = 0.34f) else lin.outline, RoundedCornerShape(999.dp))
                    .clickable { onSelect(filter) }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            ) {
                Text(
                    ctx.getString(labelRes),
                    fontSize = LinNasType.CAPTION.sp,
                    maxLines = 1,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) lin.primary else lin.textDim,
                )
            }
        }
    }
}
