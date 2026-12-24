package com.linnaspro.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubAction
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.SubEmpty
import com.linnaspro.app.ui.common.SubLoading
import com.linnaspro.app.ui.common.SubNote
import com.linnaspro.app.ui.common.SubRow
import com.linnaspro.app.ui.common.SubSection
import com.linnaspro.app.ui.common.SubStats
import com.linnaspro.app.ui.errtext.ErrorText
import com.linnaspro.app.ui.sheet.InfoRow
import com.linnaspro.app.ui.sheet.InfoSection
import com.linnaspro.app.ui.sheet.InfoSheet
import com.linnaspro.app.ui.sheet.InfoSheetState
import com.linnaspro.app.ui.sheet.SheetHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 操作日志页(仅管理员):查看服务器 /api/audit 最近 200 条记录。
 * 顶部汇总卡 + 状态胶囊 + 时间范围/排序 + 关键词搜索,按天分组展示。
 */
class AuditActivity : ScreenScaffold() {
    /** Activity 级 Compose 弹层宿主。 */
    private val sheets = SheetHost(this)

    override fun title() = getString(R.string.audit_title)

    private val entriesState = mutableStateOf<List<AuditEntry>>(emptyList())
    private val filterState = mutableStateOf(AuditFilterState())
    private val loadingState = mutableStateOf(true)
    private val errorState = mutableStateOf<String?>(null)

    override fun onCreateScreen() {
        addHeaderAction(getString(R.string.audit_export)) { exportCsv() }
        addHeaderAction(getString(R.string.action_refresh)) { load() }
        composeScreen { AuditBody() }
        load()
    }

    /** 按当前筛选结果导出 CSV,经 FileProvider 交给系统分享(保存到文件 / 发邮件等)。 */
    private fun exportCsv() {
        val all = entriesState.value
        val filter = filterState.value
        val now = System.currentTimeMillis()
        val visible = auditFiltered(
            all,
            filter,
            now / 1000,
            auditTodayStartSec(now),
            getString(R.string.audit_filter_login),
        )
        if (visible.isEmpty()) {
            Snack.show(getString(R.string.audit_no_match))
            return
        }
        val headers = listOf(
            getString(R.string.audit_time),
            getString(R.string.audit_user),
            "IP",
            getString(R.string.audit_action),
            getString(R.string.audit_request),
            getString(R.string.audit_target),
            getString(R.string.audit_status),
        )
        val rows = auditCsvRows(visible, dateFormat = { FileFormat.date(it) }, blank = "—")
        val csv = auditCsv(headers, rows)
        lifecycleScope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    val dir = java.io.File(cacheDir, "share").apply { mkdirs() }
                    val name = "audit_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".csv"
                    java.io.File(dir, name).apply { writeText("\uFEFF$csv", Charsets.UTF_8) }
                }
                val uri = FileProvider.getUriForFile(this@AuditActivity, "$packageName.fileprovider", file)
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/csv"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(send, getString(R.string.audit_export)))
            } catch (e: Exception) {
                ErrorText.logError(e)
                Snack.show(getString(R.string.audit_export_failed))
            }
        }
    }

    private fun load() {
        loadingState.value = true
        errorState.value = null
        lifecycleScope.launch {
            val list = try {
                withContext(Dispatchers.IO) { client.audit(200) }
            } catch (e: Exception) {
                ErrorText.logError(e)
                errorState.value = ErrorText.friendlyText(applicationContext, e, R.string.audit_read_failed_body)
                loadingState.value = false
                return@launch
            }
            entriesState.value = list
            loadingState.value = false
        }
    }

    @Composable
    private fun AuditBody() {
        val all = entriesState.value
        val filter = filterState.value
        val loading = loadingState.value
        val error = errorState.value
        val nowSec = System.currentTimeMillis() / 1000
        val todayStart = auditTodayStartSec(System.currentTimeMillis())
        val list = auditFiltered(all, filter, nowSec, todayStart, stringResource(R.string.audit_filter_login))
        SubColumn {
            when {
                loading && all.isEmpty() -> SubLoading()
                error != null && all.isEmpty() -> {
                    SubEmpty(getString(R.string.read_failed_title), error)
                    SubAction(getString(R.string.action_retry), primary = true) { load() }
                }
                all.isEmpty() -> SubEmpty(getString(R.string.audit_empty), getString(R.string.audit_empty_hint))
                else -> {
                    if (error != null) SubNote(error)
                    SubSection(getString(R.string.audit_overview))
                    SubStats(
                        listOf(
                            getString(R.string.audit_count_ratio, list.size, all.size) to getString(R.string.audit_label_records),
                            getString(R.string.audit_count, list.count { it.status >= 400 }) to getString(R.string.audit_label_fail),
                            list.mapNotNull { it.user.ifBlank { null } }.distinct().size.toString() to
                                getString(R.string.audit_label_users),
                        ),
                    )
                    SearchField(
                        value = filter.query,
                        onValueChange = { filterState.value = filterState.value.copy(query = it) },
                    )
                    StatusChipRow(
                        selected = filter.status,
                        onSelect = { filterState.value = filterState.value.copy(status = it) },
                    )
                    TimeAndSortRow(
                        time = filter.time,
                        sort = filter.sort,
                        onTime = { filterState.value = filterState.value.copy(time = it) },
                        onSort = {
                            filterState.value = filterState.value.copy(
                                sort = if (filter.sort == AuditSort.Latest) AuditSort.Earliest else AuditSort.Latest,
                            )
                        },
                    )
                    if (list.isEmpty()) {
                        SubEmpty(getString(R.string.audit_no_match), getString(R.string.audit_no_match_hint))
                        SubAction(getString(R.string.audit_filter_clear)) {
                            filterState.value = AuditFilterState()
                        }
                    } else {
                        val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                        var lastDay = ""
                        for (e in list) {
                            val day = if (e.time > 0) dayFmt.format(Date(e.time * 1000)) else getString(R.string.audit_unknown_date)
                            if (day != lastDay) {
                                SubSection(dayLabel(day))
                                lastDay = day
                            }
                            val ok = e.status < 400
                            SubRow(
                                iconRes = R.drawable.ic_history,
                                title = e.action.ifBlank { e.method },
                                subtitle = buildMeta(e),
                                trailing = e.status.toString(),
                                tint = if (ok) LocalLinNasColors.current.success else LocalLinNasColors.current.danger,
                                onClick = { showDetail(e) },
                            )
                        }
                        SubSection(getString(R.string.audit_hint, filterSummary(filter)))
                    }
                }
            }
        }
    }

    @Composable
    private fun SearchField(value: String, onValueChange: (String) -> Unit) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        SubCard {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) {
                    if (value.isEmpty()) {
                        Text(
                            stringResource(R.string.audit_search_hint),
                            color = lin.textDim.copy(alpha = 0.75f),
                            fontSize = LinNasType.BODY_SMALL.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = value,
                        onValueChange = onValueChange,
                        singleLine = true,
                        textStyle = TextStyle(color = lin.text, fontSize = LinNasType.BODY_SMALL.sp),
                        cursorBrush = SolidColor(lin.primary),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (value.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.audit_clear_search),
                        color = lin.primary,
                        fontSize = LinNasType.CAPTION.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                Haptics.tap(view)
                                onValueChange("")
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }

    @Composable
    private fun StatusChipRow(selected: AuditStatusFilter, onSelect: (AuditStatusFilter) -> Unit) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AuditStatusFilter.values().forEach { id ->
                FilterChip(
                    label = statusTitle(id),
                    selected = id == selected,
                    onClick = { onSelect(id) },
                )
            }
        }
    }

    @Composable
    private fun TimeAndSortRow(
        time: AuditTimeRange,
        sort: AuditSort,
        onTime: (AuditTimeRange) -> Unit,
        onSort: () -> Unit,
    ) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AuditTimeRange.values().forEach { id ->
                FilterChip(
                    label = timeTitle(id),
                    selected = id == time,
                    onClick = { onTime(id) },
                )
            }
            Spacer(Modifier.width(2.dp))
            FilterChip(
                label = (if (sort == AuditSort.Latest) stringResource(R.string.audit_sort_latest)
                else stringResource(R.string.audit_sort_earliest)) + " ⇅",
                selected = true,
                onClick = onSort,
            )
        }
    }

    @Composable
    private fun FilterChip(label: String, selected: Boolean, onClick: () -> Unit) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        Text(
            text = label,
            color = if (selected) lin.primary else lin.textDim,
            fontSize = LinNasType.CAPTION.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(if (selected) lin.primary.copy(alpha = 0.12f) else Color.Transparent)
                .border(
                    1.dp,
                    if (selected) lin.primary.copy(alpha = 0.30f) else lin.outline.copy(alpha = 0.55f),
                    RoundedCornerShape(999.dp),
                )
                .clickable {
                    Haptics.selection(view)
                    onClick()
                }
                .padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }

    @Composable
    private fun statusTitle(id: AuditStatusFilter): String = stringResource(
        when (id) {
            AuditStatusFilter.Fail -> R.string.audit_filter_fail
            AuditStatusFilter.Login -> R.string.audit_filter_login
            AuditStatusFilter.File -> R.string.audit_filter_file
            AuditStatusFilter.Admin -> R.string.audit_filter_admin
            AuditStatusFilter.All -> R.string.audit_filter_all
        },
    )

    @Composable
    private fun timeTitle(id: AuditTimeRange): String = stringResource(
        when (id) {
            AuditTimeRange.Today -> R.string.audit_time_today
            AuditTimeRange.Week -> R.string.audit_time_week
            AuditTimeRange.All -> R.string.audit_time_all
        },
    )

    @Composable
    private fun filterSummary(f: AuditFilterState): String {
        val sortLabel = stringResource(
            if (f.sort == AuditSort.Latest) R.string.audit_sort_latest else R.string.audit_sort_earliest,
        )
        return statusTitle(f.status) + " · " + timeTitle(f.time) + " · " + sortLabel
    }

    private fun buildMeta(e: AuditEntry): String {
        val sb = StringBuilder()
        if (e.time > 0) sb.append(FileFormat.date(e.time))
        if (e.user.isNotBlank()) {
            sb.append(if (sb.isEmpty()) "" else "  ·  ").append(e.user)
        }
        val req = listOf(e.method, e.path).filter { it.isNotBlank() }.joinToString(" ")
        if (req.isNotBlank()) sb.append("  ·  ").append(req)
        return sb.toString()
    }

    private fun showDetail(e: AuditEntry) {
        val rows = mutableListOf(
            InfoRow(getString(R.string.audit_time), if (e.time > 0) FileFormat.date(e.time) else "—"),
            InfoRow(getString(R.string.audit_user), e.user.ifBlank { "—" }),
            InfoRow("IP", e.ip.ifBlank { "—" }),
            InfoRow(getString(R.string.audit_action), e.action.ifBlank { "—" }),
            InfoRow(getString(R.string.audit_request), "${e.method} ${e.path}", mono = true),
        )
        if (e.target.isNotBlank()) rows += InfoRow(getString(R.string.audit_target), e.target, mono = true)
        rows += InfoRow(getString(R.string.audit_status), e.status.toString())
        sheets.show {
            InfoSheet(
                InfoSheetState(
                    title = e.action.ifBlank { e.method },
                    subtitle = buildMeta(e),
                    sections = listOf(InfoSection(getString(R.string.audit_overview), rows)),
                    closeLabel = getString(R.string.action_close),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    /** 今天 / 昨天 / yyyy-MM-dd。 */
    private fun dayLabel(day: String): String {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val yesterday = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
            .format(Date(System.currentTimeMillis() - 24 * 3600 * 1000))
        return when (day) {
            today -> getString(R.string.audit_today)
            yesterday -> getString(R.string.audit_yesterday)
            else -> day
        }
    }
}