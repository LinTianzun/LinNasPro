package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import android.content.Intent
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.ui.inbox.InboxReviewRow
import com.linnaspro.app.ui.inbox.InboxReviewStatus
import com.linnaspro.app.ui.inbox.inboxKindOf
import com.linnaspro.app.ui.inbox.inboxParseExts
import com.linnaspro.app.ui.inbox.inboxReviewRows
import com.linnaspro.app.ui.inbox.inboxReviewTime
import com.linnaspro.app.ui.inbox.inboxSizeText
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.FormAction
import com.linnaspro.app.ui.sheet.FormActionStyle
import com.linnaspro.app.ui.sheet.FormField
import com.linnaspro.app.ui.sheet.FormSheet
import com.linnaspro.app.ui.sheet.FormSheetState
import com.linnaspro.app.ui.sheet.InfoRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 统一「收件与审核」面板的行内动作与编辑/详情弹层:
 * 单条入库 / 拒绝 / 撤销入库 / 全部入库 / 定位到入库目录 / 收件详情 / 编辑收集箱。
 */

internal fun InboxActivity.confirmArchiveRow(row: InboxReviewRow) {
    val target = ui.items.firstOrNull { it.id == row.inboxId }?.let { it.targetName.ifBlank { it.targetVpath } }
        ?: row.inboxTarget
    sheets.show {
        ConfirmSheet(
            state = ConfirmSheetState(
                title = getString(R.string.inbox_archive_one_title),
                subtitle = getString(R.string.inbox_archive_one_body, row.name, target),
                confirmLabel = getString(R.string.inbox_action_archive_short),
                cancelLabel = getString(R.string.action_cancel),
                destructive = false,
            ) {
                sheets.dismiss()
                doArchive(row.inboxId, listOf(row.name))
            },
            onDismiss = { sheets.dismiss() },
        )
    }
}

internal fun InboxActivity.confirmDiscardRow(row: InboxReviewRow) {
    sheets.show {
        ConfirmSheet(
            state = ConfirmSheetState(
                title = getString(R.string.inbox_discard_one_title),
                subtitle = getString(R.string.inbox_discard_one_body, row.name),
                confirmLabel = getString(R.string.inbox_action_reject),
                cancelLabel = getString(R.string.action_cancel),
                destructive = true,
            ) {
                sheets.dismiss()
                doDiscard(row.inboxId, listOf(row.name))
            },
            onDismiss = { sheets.dismiss() },
        )
    }
}

internal fun InboxActivity.confirmRestoreRow(row: InboxReviewRow) {
    if (row.recordId.isBlank()) return
    sheets.show {
        ConfirmSheet(
            state = ConfirmSheetState(
                title = getString(R.string.inbox_restore_title),
                subtitle = getString(R.string.inbox_restore_body, row.name),
                confirmLabel = getString(R.string.inbox_action_restore),
                cancelLabel = getString(R.string.action_cancel),
                destructive = true,
            ) {
                sheets.dismiss()
                doRestore(row.inboxId, row.recordId)
            },
            onDismiss = { sheets.dismiss() },
        )
    }
}

internal fun InboxActivity.doRestore(inboxId: String, recordId: String) {
    ui.busy = true
    lifecycleScope.launch {
        try {
            withContext(Dispatchers.IO) { client.inboxRestore(inboxId, recordId) }
            ui.busy = false
            toast(getString(R.string.inbox_restored))
            reload(keepPending = true)
        } catch (e: Exception) {
            ui.busy = false
            toast(getString(R.string.inbox_restore_failed, ErrorText.reason(applicationContext, e)))
            reload(keepPending = true)
        }
    }
}

internal fun InboxActivity.confirmArchiveAll(inboxId: String) {
    val rows = inboxReviewRows(ui.items).filter {
        it.status == InboxReviewStatus.Pending && (inboxId.isBlank() || it.inboxId == inboxId)
    }
    if (rows.isEmpty()) return
    val grouped = rows.groupBy { it.inboxId }.mapValues { e -> e.value.map { it.name } }
    sheets.show {
        ConfirmSheet(
            state = ConfirmSheetState(
                title = getString(R.string.inbox_archive_all_title),
                subtitle = getString(R.string.inbox_archive_all_body, rows.size),
                confirmLabel = getString(R.string.inbox_archive_all),
                cancelLabel = getString(R.string.action_cancel),
                destructive = false,
            ) {
                sheets.dismiss()
                doArchiveAll(grouped)
            },
            onDismiss = { sheets.dismiss() },
        )
    }
}

internal fun InboxActivity.doArchiveAll(grouped: Map<String, List<String>>) {
    ui.busy = true
    lifecycleScope.launch {
        var moved = 0
        var lastErr = ""
        for ((inboxId, names) in grouped) {
            val result = try {
                withContext(Dispatchers.IO) { client.inboxArchive(inboxId, names) }
            } catch (e: Exception) {
                lastErr = ErrorText.reason(applicationContext, e)
                continue
            }
            moved += result.moved
            if (result.errors.isNotEmpty()) lastErr = result.errors.first()
        }
        ui.busy = false
        if (moved > 0) toast(getString(R.string.inbox_archived, moved)) else toast(getString(R.string.inbox_action_failed, lastErr))
        reload(keepPending = true)
    }
}

/** 定位到已入库文件所在目录。 */
internal fun InboxActivity.locateInboxRecord(row: InboxReviewRow) {
    val vpath = row.storedVpath.trim()
    if (vpath.isBlank()) {
        toast(getString(R.string.inbox_locate_missing))
        return
    }
    val dir = vpath.substringBeforeLast('/', "")
    if (dir.isBlank()) {
        toast(getString(R.string.inbox_locate_missing))
        return
    }
    InternalNav.requestOpenVpath(dir)
    startActivity(
        Intent(this, MainActivity::class.java)
            .putExtra("open_vpath", dir)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
    )
}

/** 收件详情弹层:字段一览 + 下载/拒绝/入库 或 撤销入库。 */
internal fun InboxActivity.showInboxDetail(row: InboxReviewRow) {
    val status = when (row.status) {
        InboxReviewStatus.Pending -> getString(R.string.inbox_review_pending)
        InboxReviewStatus.Archived -> getString(R.string.inbox_review_archived)
        InboxReviewStatus.Rejected -> getString(R.string.inbox_review_rejected)
    }
    val time = inboxReviewTime(row.time, ui.nowSec, resources)
    val rows = mutableListOf(
        InfoRow(getString(R.string.inbox_detail_size), inboxSizeText(row.size) + " · " + row.ext.uppercase()),
        InfoRow(getString(R.string.inbox_detail_source), row.inboxName),
        InfoRow(getString(R.string.inbox_detail_target), row.inboxTarget),
        InfoRow(getString(R.string.inbox_detail_uploader), row.uploader.ifBlank { getString(R.string.inbox_anonymous) }),
        InfoRow(getString(R.string.inbox_detail_time), time),
    )
    if (row.message.isNotBlank()) rows.add(InfoRow(getString(R.string.inbox_detail_message), row.message))
    if (row.status == InboxReviewStatus.Archived && row.storedVpath.isNotBlank()) {
        rows.add(InfoRow(getString(R.string.inbox_detail_location), row.storedName.ifBlank { row.storedVpath }))
    }
    val hint = when {
        row.status == InboxReviewStatus.Pending -> getString(R.string.inbox_detail_pending_hint)
        row.status == InboxReviewStatus.Rejected -> getString(R.string.inbox_detail_rejected_hint)
        row.reviewedBy == "auto" -> getString(R.string.inbox_detail_auto_hint)
        else -> null
    }
    val actions = mutableListOf<FormAction>()
    when (row.status) {
        InboxReviewStatus.Pending -> {
            actions.add(FormAction(getString(R.string.inbox_action_archive_short), FormActionStyle.Primary) { _, _ -> confirmArchiveRow(row) })
            actions.add(FormAction(getString(R.string.inbox_action_reject), FormActionStyle.Danger) { _, _ -> confirmDiscardRow(row) })
        }
        InboxReviewStatus.Archived -> {
            if (row.storedVpath.isNotBlank()) {
                actions.add(FormAction(getString(R.string.inbox_action_locate), FormActionStyle.Tonal) { _, _ -> locateInboxRecord(row) })
            }
            actions.add(FormAction(getString(R.string.inbox_action_restore), FormActionStyle.Danger) { _, _ -> confirmRestoreRow(row) })
        }
        InboxReviewStatus.Rejected -> Unit
    }
    actions.add(FormAction(getString(R.string.action_close), FormActionStyle.Tonal) { _, _ -> sheets.dismiss() })
    val kind = inboxKindOf(row.ext)
    sheets.show {
        FormSheet(
            state = FormSheetState(
                title = row.name,
                subtitle = status + " · " + kind.uppercase(),
                texts = listOfNotNull(hint),
                info = rows,
                actions = actions,
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}

/** 打开编辑收集箱表单(名称/说明/目标目录/有效期/上限/扩展名/密码/审核与暂停状态)。 */
internal fun InboxActivity.openEditInbox(id: String) {
    val item = ui.items.firstOrNull { it.id == id } ?: return
    showEditForm(item)
}

private fun InboxActivity.showEditForm(item: InboxItem) {
    val now = System.currentTimeMillis() / 1000L
    val hours = if (item.expiresAt <= 0L) "0" else {
        val left = (item.expiresAt - now + 3599) / 3600
        left.coerceAtLeast(1).toString()
    }
    val seg = (if (item.autoApprove) 2 else 0) + (if (item.disabled) 1 else 0)
    sheets.show {
        FormSheet(
            state = FormSheetState(
                title = getString(R.string.inbox_edit_title),
                subtitle = item.targetName.ifBlank { item.targetVpath },
                fields = listOf(
                    FormField(getString(R.string.inbox_field_name), item.name),
                    FormField(getString(R.string.inbox_field_desc), item.description),
                    FormField(getString(R.string.inbox_field_target), item.targetVpath),
                    FormField(getString(R.string.inbox_field_expires_edit), hours, numeric = true),
                    FormField(getString(R.string.inbox_field_max_files), item.maxFiles.toString(), numeric = true),
                    FormField(getString(R.string.inbox_field_max_mb), item.maxFileMb.toString(), numeric = true),
                    FormField(getString(R.string.inbox_field_exts), item.allowedExts.joinToString(",")),
                    FormField(getString(R.string.inbox_field_password_edit), password = true),
                ),
                segments = listOf(
                    getString(R.string.inbox_seg_manual),
                    getString(R.string.inbox_seg_manual_pause),
                    getString(R.string.inbox_seg_auto),
                    getString(R.string.inbox_seg_auto_pause),
                ),
                selectedSegment = seg,
                validate = { values, _ -> validateEditValues(values) },
                actions = buildList {
                    add(
                        FormAction(getString(R.string.action_save), FormActionStyle.Primary) { values, segment ->
                            submitEdit(item.id, item.hasPassword, values, segment, clearPassword = false)
                        },
                    )
                    if (item.hasPassword) {
                        add(
                            FormAction(getString(R.string.inbox_action_clear_pw), FormActionStyle.Tonal) { values, segment ->
                                submitEdit(item.id, true, values, segment, clearPassword = true)
                            },
                        )
                    }
                    add(FormAction(getString(R.string.action_cancel), FormActionStyle.Tonal) { _, _ -> sheets.dismiss() })
                },
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}

private fun InboxActivity.validateEditValues(values: List<String>): String? {
    if (values.getOrNull(0).orEmpty().isBlank()) return getString(R.string.inbox_need_name)
    if (values.getOrNull(2).orEmpty().trim().let { !it.startsWith("/") }) return getString(R.string.inbox_bad_target)
    val hours = values.getOrNull(3).orEmpty().trim().toIntOrNull() ?: return getString(R.string.inbox_bad_hours)
    if (hours < 0 || hours > 8760) return getString(R.string.inbox_bad_hours)
    val maxFiles = values.getOrNull(4).orEmpty().trim().toIntOrNull()
    if (maxFiles == null || maxFiles !in 1..200) return getString(R.string.inbox_bad_max_files)
    val maxMb = values.getOrNull(5).orEmpty().trim().toIntOrNull()
    if (maxMb == null || maxMb !in 1..10240) return getString(R.string.inbox_bad_max_mb)
    return null
}

private fun InboxActivity.submitEdit(
    id: String,
    hadPassword: Boolean,
    values: List<String>,
    segment: Int,
    clearPassword: Boolean,
) {
    val name = values.getOrNull(0).orEmpty().trim()
    val desc = values.getOrNull(1).orEmpty().trim()
    val target = values.getOrNull(2).orEmpty().trim().trimEnd('/').ifBlank { "/" }
    val hours = values.getOrNull(3).orEmpty().trim().toIntOrNull() ?: 0
    val maxFiles = values.getOrNull(4).orEmpty().trim().toIntOrNull() ?: 50
    val maxMb = values.getOrNull(5).orEmpty().trim().toIntOrNull() ?: 512
    val exts = inboxParseExts(values.getOrNull(6).orEmpty())
    val password = values.getOrNull(7).orEmpty()
    val autoApprove = segment >= 2
    val disabled = segment == 1 || segment == 3
    sheets.dismiss()
    ui.busy = true
    lifecycleScope.launch {
        try {
            withContext(Dispatchers.IO) {
                client.inboxUpdate(
                    id, name, desc, target, hours, maxFiles, maxMb, exts,
                    password, clearPassword && hadPassword, autoApprove, disabled,
                )
            }
            ui.busy = false
            toast(getString(if (clearPassword) R.string.inbox_pw_cleared else R.string.inbox_updated))
            reload(keepPending = true)
        } catch (e: Exception) {
            ui.busy = false
            toast(getString(R.string.inbox_action_failed, ErrorText.reason(applicationContext, e)))
            reload(keepPending = true)
        }
    }
}