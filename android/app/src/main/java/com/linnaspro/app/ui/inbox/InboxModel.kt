package com.linnaspro.app.ui.inbox

import androidx.compose.runtime.mutableLongStateOf

import android.content.res.Resources
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.linnaspro.app.InboxItem
import com.linnaspro.app.InboxRecord
import com.linnaspro.app.R

/**
 * 收集箱列表卡片、统一「收件与审核」行与页面状态。
 *
 * 状态机留在 `InboxActivity`(根包),数据访问也在根包;这里只放界面可直接消费的数据结构,
 * 以及不涉及网络的纯映射 [toInboxCard] / [inboxReviewRows]。
 */

/** 收集箱列表里一张卡片的展示数据。 */
internal data class InboxCard(
    val id: String,
    val title: String,
    val target: String,
    val expiry: String,
    val summary: String,
    val pendingCount: Int,
    val pendingSize: String,
    val expired: Boolean,
    val hasPassword: Boolean,
    val description: String = "",
    val autoApprove: Boolean = false,
    val disabled: Boolean = false,
    val progressPct: Int = 0,
    val extText: String = "",
    val linkPath: String = "",
    val received: Int = 0,
    val maxFiles: Int = 0,
    val maxFileMb: Int = 0,
)

/** 把服务端 inboxView 映射为卡片展示数据。 */
internal fun InboxItem.toInboxCard(res: Resources, nowSec: Long): InboxCard {
    val count = pending.size
    val bytes = if (pendingBytes > 0L) pendingBytes else pending.sumOf { it.size }
    val pct = if (maxFiles > 0) ((received.toDouble() / maxFiles) * 100).toInt().coerceIn(0, 100) else 0
    val exts = when {
        allowedExts.isEmpty() -> res.getString(R.string.inbox_ext_any)
        allowedExts.size > 4 -> allowedExts.take(4).joinToString(" / ") + " +" + (allowedExts.size - 4)
        else -> allowedExts.joinToString(" / ")
    }
    return InboxCard(
        id = id,
        title = name.ifBlank { targetVpath },
        target = targetName.ifBlank { targetVpath },
        expiry = inboxExpiryText(expiresAt, nowSec, res),
        summary = res.getString(R.string.inbox_summary, received, count),
        pendingCount = count,
        pendingSize = inboxSizeText(bytes),
        expired = expiresAt > 0L && expiresAt <= nowSec,
        hasPassword = hasPassword,
        description = description,
        autoApprove = autoApprove,
        disabled = disabled,
        progressPct = pct,
        extText = exts,
        linkPath = "/c/$id",
        received = received,
        maxFiles = maxFiles,
        maxFileMb = maxFileMb,
    )
}

/** 统一收件与审核行的状态。 */
internal enum class InboxReviewStatus(val key: String) {
    Pending("pending"),
    Archived("archived"),
    Rejected("rejected"),
}

/** 「收件与审核」列表里的一行(待审核文件或审核历史)。 */
internal data class InboxReviewRow(
    val key: String,
    val inboxId: String,
    val inboxName: String,
    val inboxTarget: String,
    val name: String,
    val ext: String,
    val size: Long,
    val uploader: String,
    val message: String,
    val status: InboxReviewStatus,
    val time: Long,
    val recordId: String = "",
    val reviewedBy: String = "",
    val storedVpath: String = "",
    val storedName: String = "",
)

internal fun inboxReviewRows(items: List<InboxItem>): List<InboxReviewRow> {
    val out = ArrayList<InboxReviewRow>()
    for (it in items) {
        for (f in it.pending) {
            out.add(
                InboxReviewRow(
                    key = "pending:${it.id}:${f.name}",
                    inboxId = it.id,
                    inboxName = it.name.ifBlank { it.targetVpath },
                    inboxTarget = it.targetName.ifBlank { it.targetVpath },
                    name = f.name,
                    ext = f.ext,
                    size = f.size,
                    uploader = f.uploader,
                    message = f.message,
                    status = InboxReviewStatus.Pending,
                    time = f.mtime,
                ),
            )
        }
        for (r: InboxRecord in it.records) {
            val st = if (r.status == "archived") InboxReviewStatus.Archived else InboxReviewStatus.Rejected
            out.add(
                InboxReviewRow(
                    key = "${r.status}:${it.id}:${r.id}",
                    inboxId = it.id,
                    inboxName = it.name.ifBlank { it.targetVpath },
                    inboxTarget = it.targetName.ifBlank { it.targetVpath },
                    name = r.name,
                    ext = r.ext,
                    size = r.size,
                    uploader = r.uploader,
                    message = r.message,
                    status = st,
                    time = if (r.reviewedAt > 0L) r.reviewedAt else r.modTime,
                    recordId = r.id,
                    reviewedBy = r.reviewedBy,
                    storedVpath = r.storedVpath,
                    storedName = r.storedName,
                ),
            )
        }
    }
    return out.sortedWith(
        compareBy<InboxReviewRow> { if (it.status == InboxReviewStatus.Pending) 0 else 1 }
            .thenByDescending { it.time },
    )
}

internal data class InboxReviewCounts(val all: Int, val pending: Int, val archived: Int, val rejected: Int)

internal fun inboxReviewCounts(rows: List<InboxReviewRow>, inboxId: String = ""): InboxReviewCounts {
    val scoped = if (inboxId.isBlank()) rows else rows.filter { it.inboxId == inboxId }
    var p = 0
    var a = 0
    var r = 0
    for (row in scoped) {
        when (row.status) {
            InboxReviewStatus.Pending -> p++
            InboxReviewStatus.Archived -> a++
            InboxReviewStatus.Rejected -> r++
        }
    }
    return InboxReviewCounts(scoped.size, p, a, r)
}

/** 按来源收集箱 / 状态 / 关键词筛选收件与审核行。 */
internal fun inboxFilterReviewRows(
    rows: List<InboxReviewRow>,
    inboxId: String,
    status: InboxReviewStatus?,
    query: String,
): List<InboxReviewRow> {
    val q = query.trim().lowercase()
    return rows.filter { r ->
        (inboxId.isBlank() || r.inboxId == inboxId) &&
            (status == null || r.status == status) &&
            (q.isEmpty() || listOf(r.name, r.uploader, r.message, r.inboxName, r.ext).any { it.lowercase().contains(q) })
    }
}

/** 列表 + 待审核视图共用的可变状态。 */
internal class InboxUiState {
    var loading by mutableStateOf(true)
    var error by mutableStateOf<String?>(null)
    var cards by mutableStateOf<List<InboxCard>>(emptyList())
    var empty by mutableStateOf(false)

    /** 原始收集箱列表与当前时间,用于统一收件与审核面板。 */
    var items by mutableStateOf<List<InboxItem>>(emptyList())
    var nowSec by mutableLongStateOf(0L)
    var reviewQuery by mutableStateOf("")
    var reviewStatus by mutableStateOf<InboxReviewStatus?>(null)
    var filterInboxId by mutableStateOf("")

    /** 非空时进入待审核视图。 */
    var pendingInbox by mutableStateOf<InboxItem?>(null)
    var pendingSelected by mutableStateOf<Set<String>>(emptySet())
    var busy by mutableStateOf(false)

    fun togglePending(name: String) {
        pendingSelected = if (name in pendingSelected) pendingSelected - name else pendingSelected + name
    }

    fun toggleAllPending() {
        val visible = pendingInbox?.pending?.map { it.name }.orEmpty()
        pendingSelected = inboxToggleAllVisible(visible, pendingSelected)
    }
}