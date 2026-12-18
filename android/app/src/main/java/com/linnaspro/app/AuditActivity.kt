package com.linnaspro.app
import com.linnaspro.app.ui.sheet.SheetHost
import com.linnaspro.app.ui.sheet.InfoSheet
import com.linnaspro.app.ui.sheet.InfoSheetState
import com.linnaspro.app.ui.sheet.InfoRow
import com.linnaspro.app.ui.sheet.InfoSection
import com.linnaspro.app.ui.sheet.ChoiceSheet
import com.linnaspro.app.ui.sheet.ChoiceSheetState
import com.linnaspro.app.ui.sheet.ChoiceOption

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.SubEmpty
import com.linnaspro.app.ui.common.SubLoading
import com.linnaspro.app.ui.common.SubRow
import com.linnaspro.app.ui.common.SubSection
import com.linnaspro.app.ui.common.SubStats
import com.linnaspro.app.ui.errtext.ErrorText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 操作日志页(仅管理员):按日期与筛选查看服务器 /api/audit 最近 200 条记录。
 * 顶部先给汇总卡(总数 / 失败数 / 涉及用户),再按天分组展示,避免一长串同质列表。
 */
class AuditActivity : ScreenScaffold() {
    /** Activity 级 Compose 弹层宿主。 */
    private val sheets = SheetHost(this)


    override fun title() = getString(R.string.audit_title)

    private val entriesState = mutableStateOf<List<AuditEntry>>(emptyList())
    private val filterState = mutableStateOf(FILTER_ALL)
    private val loadingState = mutableStateOf(true)
    private val errorState = mutableStateOf<String?>(null)

    override fun onCreateScreen() {
        addHeaderAction(getString(R.string.audit_filter)) { showFilter() }
        addHeaderAction(getString(R.string.action_refresh)) { load() }
        composeScreen { AuditBody() }
        load()
    }

    private fun load() {
        loadingState.value = true
        errorState.value = null
        lifecycleScope.launch {
            val list = try {
                withContext(Dispatchers.IO) { client.audit(200) }
            } catch (e: Exception) {
                ErrorText.logError(e)
                errorState.value = ErrorText.friendlyText(this@AuditActivity, e, R.string.audit_read_failed_body)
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
        SubColumn {
            when {
                loading && all.isEmpty() -> SubLoading()
                error != null -> SubEmpty(getString(R.string.read_failed_title), error)
                all.isEmpty() -> SubEmpty(getString(R.string.audit_empty), getString(R.string.audit_empty_hint))
                else -> {
                    val list = all.filter(::matchesNow)
                    SubSection(getString(R.string.audit_overview))
                    SubStats(
                        listOf(
                            getString(R.string.audit_count_ratio, list.size, all.size) to getString(R.string.audit_label_records),
                            getString(R.string.audit_count, list.count { it.status >= 400 }) to getString(R.string.audit_label_fail),
                            list.mapNotNull { it.user.ifBlank { null } }.distinct().size.toString() to getString(R.string.audit_label_users),
                        ),
                    )
                    if (list.isEmpty()) {
                        SubEmpty(getString(R.string.audit_no_match), getString(R.string.audit_no_match_hint))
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
                        SubSection(getString(R.string.audit_hint, filterName(filter)))
                    }
                }
            }
        }
    }

    /** Compose 状态下复用同一筛选口径。 */
    private fun matchesNow(e: AuditEntry): Boolean {
        val f = filterState.value
        return when (f) {
            FILTER_FAIL -> e.status >= 400
            // 这里的「登录」是服务端返回的动作文本,用于匹配,不能翻译(i18n 基线保留 1 处)。
            FILTER_LOGIN -> e.path.contains("/auth/") || e.action.contains("登录") || e.action.contains("login", true)
            FILTER_FILE -> FILE_PATHS.any { e.path.contains(it) }
            FILTER_ADMIN -> ADMIN_PATHS.any { e.path.contains(it) }
            else -> true
        }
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
                    sections = listOf(InfoSection(getString(R.string.audit_overview), rows)),
                    closeLabel = getString(R.string.action_close),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun showFilter() {
        val options = listOf(FILTER_ALL, FILTER_FAIL, FILTER_LOGIN, FILTER_FILE, FILTER_ADMIN)
        val current = filterState.value
        sheets.show {
            ChoiceSheet(
                ChoiceSheetState(
                    title = getString(R.string.audit_filter_title),
                    options = options.map { id ->
                        ChoiceOption(label = filterName(id), checked = id == current) {
                            filterState.value = id
                        }
                    },
                    closeLabel = getString(R.string.action_cancel),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun filterName(id: String): String = when (id) {
        FILTER_FAIL -> getString(R.string.audit_filter_fail)
        FILTER_LOGIN -> getString(R.string.audit_filter_login)
        FILTER_FILE -> getString(R.string.audit_filter_file)
        FILTER_ADMIN -> getString(R.string.audit_filter_admin)
        else -> getString(R.string.audit_filter_all)
    }

    private fun filterLabel() = filterName(filterState.value)

    /** 今天 / 昨天 / MM-dd。 */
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

    private companion object {
        const val FILTER_ALL = "all"
        const val FILTER_FAIL = "fail"
        const val FILTER_LOGIN = "login"
        const val FILTER_FILE = "file"
        const val FILTER_ADMIN = "admin"
        val FILE_PATHS = listOf("/upload", "/delete", "/mkdir", "/rename", "/move", "/copy", "/zip", "/trash")
        val ADMIN_PATHS = listOf("/users", "/settings", "/autostart", "/devices", "/libs", "/organize", "/patrol")
    }
}
