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

    override fun title() = "操作日志"

    private var allEntries: List<AuditEntry> = emptyList()
    private var filter = FILTER_ALL
    private var loading = false

    override fun onCreateScreen() {
        addHeaderAction("筛选") { showFilter() }
        addHeaderAction("刷新") { load() }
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
                addEmptyState("读取失败", e.message ?: "无法获取操作日志")
                return@launch
            }
            loading = false
            render()
        }
    }

    private fun render() {
        clearContent()
        if (allEntries.isEmpty()) {
            addEmptyState("暂无日志记录", "服务器上的操作会显示在这里")
            return
        }
        val list = allEntries.filter(::matches)
        addSummary(list)
        if (list.isEmpty()) {
            addEmptyState("没有匹配的记录", "换个筛选条件试试")
            return
        }

        val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
        var lastDay = ""
        for (e in list) {
            val day = if (e.time > 0) dayFmt.format(Date(e.time * 1000)) else "未知日期"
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
        addText("仅显示最近 200 条 · 当前筛选:${filterLabel()} · 记录只读不可修改")
    }

    /** 汇总卡:筛选后的条数、失败数、涉及用户数。 */
    private fun addSummary(list: List<AuditEntry>) {
        addSectionHeader("概览")
        addCard { card ->
            addKeyValue(card, "记录", "${list.size} / ${allEntries.size} 条")
            addKeyValue(card, "失败", "${list.count { it.status >= 400 }} 条")
            addKeyValue(card, "涉及用户", list.mapNotNull { it.user.ifBlank { null } }.distinct().size.toString())
            val latest = list.firstOrNull { it.time > 0 }
            addKeyValue(card, "最近一条", latest?.let { FileListAdapter.fmtDate(it.time) } ?: "—")
        }
    }

    private fun buildMeta(e: AuditEntry): String {
        val sb = StringBuilder()
        if (e.time > 0) sb.append(FileListAdapter.fmtDate(e.time))
        if (e.user.isNotBlank()) {
            sb.append(if (sb.isEmpty()) "" else "  ·  ").append(e.user)
        }
        val req = listOf(e.method, e.path).filter { it.isNotBlank() }.joinToString(" ")
        if (req.isNotBlank()) sb.append("  ·  ").append(req)
        return sb.toString()
    }

    private fun showDetail(e: AuditEntry) {
        val sheet = Sheet(this, e.action.ifBlank { e.method })
        sheet.keyValue("时间", if (e.time > 0) FileListAdapter.fmtDate(e.time) else "—")
        sheet.keyValue("用户", e.user.ifBlank { "—" })
        sheet.keyValue("IP", e.ip.ifBlank { "—" })
        sheet.keyValue("动作", e.action.ifBlank { "—" })
        sheet.keyValue("请求", "${e.method} ${e.path}")
        if (e.target.isNotBlank()) sheet.keyValue("对象", e.target)
        sheet.keyValue("状态", e.status.toString())
        sheet.primary("关闭") { sheet.dismiss() }
        sheet.show()
    }

    private fun showFilter() {
        val options = listOf(FILTER_ALL, FILTER_FAIL, FILTER_LOGIN, FILTER_FILE, FILTER_ADMIN)
        val labels = options.map(::filterName)
        val sheet = Sheet(this, "筛选日志")
        sheet.segmented(labels, options.indexOf(filter)) { i ->
            filter = options.getOrElse(i) { FILTER_ALL }
            sheet.dismiss()
            render()
        }
        sheet.tonal("取消") { sheet.dismiss() }
        sheet.show()
    }

    private fun matches(e: AuditEntry): Boolean = when (filter) {
        FILTER_FAIL -> e.status >= 400
        FILTER_LOGIN -> e.path.contains("/auth/") || e.action.contains("登录") || e.action.contains("login", true)
        FILTER_FILE -> FILE_PATHS.any { e.path.contains(it) }
        FILTER_ADMIN -> ADMIN_PATHS.any { e.path.contains(it) }
        else -> true
    }

    private fun filterName(id: String): String = when (id) {
        FILTER_FAIL -> "失败"
        FILTER_LOGIN -> "登录"
        FILTER_FILE -> "文件"
        FILTER_ADMIN -> "管理"
        else -> "全部"
    }

    private fun filterLabel() = filterName(filter)

    /** 今天 / 昨天 / MM-dd。 */
    private fun dayLabel(day: String): String {
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
        val yesterday = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
            .format(Date(System.currentTimeMillis() - 24 * 3600 * 1000))
        return when (day) {
            today -> "今天"
            yesterday -> "昨天"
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
