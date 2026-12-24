package com.linnaspro.app

/**
 * 操作日志 CSV 生成(纯逻辑,便于单测):
 * - 字段含逗号 / 引号 / 分号时加双引号,内部引号翻倍;
 * - 字段内换行替换为空格,避免破坏每条记录一行;
 * - 行分隔用 CRLF,兼容 Excel。
 */
internal fun csvCell(value: String): String {
    val flat = value.replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ')
    return if (flat.contains(',') || flat.contains('"') || flat.contains(';')) {
        "\"" + flat.replace("\"", "\"\"") + "\""
    } else {
        flat
    }
}

internal fun auditCsv(headers: List<String>, rows: List<List<String>>): String = buildString {
    append(headers.joinToString(",") { csvCell(it) })
    rows.forEach { row ->
        append("\r\n")
        append(row.joinToString(",") { csvCell(it) })
    }
}

/** 把操作日志条目映射为 CSV 数据行(不含表头;表头文案由调用方按当前语言提供)。 */
internal fun auditCsvRows(entries: List<AuditEntry>, dateFormat: (Long) -> String, blank: String): List<List<String>> =
    entries.map { e ->
        listOf(
            if (e.time > 0) dateFormat(e.time) else blank,
            e.user.ifBlank { blank },
            e.ip.ifBlank { blank },
            e.action.ifBlank { blank },
            listOf(e.method, e.path).filter { it.isNotBlank() }.joinToString(" ").ifBlank { blank },
            e.target.ifBlank { blank },
            e.status.toString(),
        )
    }