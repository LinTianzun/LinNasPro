package com.linnaspro.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.lifecycleScope
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 操作日志页(仅管理员):按日期与筛选查看服务器 /api/audit 最近 200 条记录。
 * 顶部先给汇总卡(总数 / 失败数 / 涉及用户),再按天分组展示,避免一长串同质列表。
 */
class AuditActivity : ScreenScaffold() {

    override fun title() = getString(R.string.audit_title)

    private var allEntries: List<AuditEntry> = emptyList()
    private var filter = FILTER_ALL
    private var loading = false

    override fun onCreateScreen() {
        addHeaderAction(getString(R.string.audit_filter)) { showFilter() }
        addHeaderAction(getString(R.string.action_refresh)) { load() }
        load()
    }

    private fun load() {
        if (loading) return
        loading = true
        clearContent()
        addLoading()
        lifecycleScope.launch {
            allEntries = try {
                withContext(Dispatchers.IO) { client.audit(200) }
            } catch (e: Exception) {
                loading = false
                clearContent()
                addEmptyState(getString(R.string.read_failed_title), e.message ?: getString(R.string.audit_read_failed_body))
                return@launch
            }
            loading = false
            render()
        }
    }

    private fun render() {
        clearContent()
        if (allEntries.isEmpty()) {
            addEmptyState(getString(R.string.audit_empty), getString(R.string.audit_empty_hint))
            return
        }
        val list = allEntries.filter(::matches)
        addSummary(list)
        if (list.isEmpty()) {
            addEmptyState(getString(R.string.audit_no_match), getString(R.string.audit_no_match_hint))
            return
        }

        val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        var lastDay = ""
        for (e in list) {
            val day = if (e.time > 0) dayFmt.format(Date(e.time * 1000)) else getString(R.string.audit_unknown_date)
            if (day != lastDay) {
                addSectionHeader(dayLabel(day))
                lastDay = day
            }
            val ok = e.status < 400
            addIconRow(
                iconRes = R.drawable.ic_history,
                title = e.action.ifBlank { e.method },
                subtitle = buildMeta(e),
                value = e.status.toString(),
                tintAttr = if (ok) R.attr.lSuccess else R.attr.lDanger,
                onClick = { showDetail(e) },
            )
        }
        addText(getString(R.string.audit_hint, filterLabel()))
    }

    /** 汇总卡:筛选后的条数、失败数、涉及用户数。 */
    private fun addSummary(list: List<AuditEntry>) {
        addSectionHeader(getString(R.string.audit_overview))
        addCard { card ->
            addKeyValue(card, getString(R.string.audit_label_records), getString(R.string.audit_count_ratio, list.size, allEntries.size))
            addKeyValue(card, getString(R.string.audit_label_fail), getString(R.string.audit_count, list.count { it.status >= 400 }))
            addKeyValue(card, getString(R.string.audit_label_users), list.mapNotNull { it.user.ifBlank { null } }.distinct().size.toString())
            val latest = list.firstOrNull { it.time > 0 }
            addKeyValue(card, getString(R.string.audit_label_latest), latest?.let { FileFormat.date(it.time) } ?: "—")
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
        val sheet = Sheet(this, e.action.ifBlank { e.method })
        sheet.keyValue(getString(R.string.audit_time), if (e.time > 0) FileFormat.date(e.time) else "—")
        sheet.keyValue(getString(R.string.audit_user), e.user.ifBlank { "—" })
        sheet.keyValue("IP", e.ip.ifBlank { "—" })
        sheet.keyValue(getString(R.string.audit_action), e.action.ifBlank { "—" })
        sheet.keyValue(getString(R.string.audit_request), "${e.method} ${e.path}")
        if (e.target.isNotBlank()) sheet.keyValue(getString(R.string.audit_target), e.target)
        sheet.keyValue(getString(R.string.audit_status), e.status.toString())
        sheet.primary(getString(R.string.action_close)) { sheet.dismiss() }
        sheet.show()
    }

    private fun showFilter() {
        val options = listOf(FILTER_ALL, FILTER_FAIL, FILTER_LOGIN, FILTER_FILE, FILTER_ADMIN)
        val labels = options.map(::filterName)
        val sheet = Sheet(this, getString(R.string.audit_filter_title))
        sheet.segmented(labels, options.indexOf(filter)) { i ->
            filter = options.getOrElse(i) { FILTER_ALL }
            sheet.dismiss()
            render()
        }
        sheet.tonal(getString(R.string.action_cancel)) { sheet.dismiss() }
        sheet.show()
    }

    private fun matches(e: AuditEntry): Boolean = when (filter) {
        FILTER_FAIL -> e.status >= 400
        // 这里的「登录」是服务端返回的动作文本,用于匹配,不能翻译(i18n 基线保留 1 处)。
        FILTER_LOGIN -> e.path.contains("/auth/") || e.action.contains("登录") || e.action.contains("login", true)
        FILTER_FILE -> FILE_PATHS.any { e.path.contains(it) }
        FILTER_ADMIN -> ADMIN_PATHS.any { e.path.contains(it) }
        else -> true
    }

    private fun filterName(id: String): String = when (id) {
        FILTER_FAIL -> getString(R.string.audit_filter_fail)
        FILTER_LOGIN -> getString(R.string.audit_filter_login)
        FILTER_FILE -> getString(R.string.audit_filter_file)
        FILTER_ADMIN -> getString(R.string.audit_filter_admin)
        else -> getString(R.string.audit_filter_all)
    }

    private fun filterLabel() = filterName(filter)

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
