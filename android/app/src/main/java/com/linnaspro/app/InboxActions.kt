package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import android.content.ClipData
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.FormAction
import com.linnaspro.app.ui.sheet.FormActionStyle
import com.linnaspro.app.ui.sheet.FormSheet
import com.linnaspro.app.ui.sheet.FormSheetState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 收集箱卡片动作:复制链接、二维码、删除;以及待审核文件的归档 / 丢弃。
 *
 * 破坏性动作(删除收集箱、丢弃待审核文件)一律走 [ConfirmSheet] 二次确认。
 */

internal fun InboxActivity.copyInboxLink(id: String) {
    val url = inboxUrl(id)
    val cm = getSystemService(android.content.ClipboardManager::class.java)
    cm?.setPrimaryClip(ClipData.newPlainText(getString(R.string.inbox_title), url))
    toast(getString(R.string.inbox_link_copied))
}

internal fun InboxActivity.showInboxQr(id: String, name: String) {
    val url = inboxUrl(id)
    val bmp = QrCode.make(url, 520)
    val qr: (@Composable () -> Unit)? = if (bmp != null) {
        {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = getString(R.string.inbox_qr_title),
                    modifier = Modifier.size(200.dp),
                )
            }
        }
    } else {
        null
    }
    sheets.show {
        FormSheet(
            state = FormSheetState(
                title = getString(R.string.inbox_qr_title),
                texts = listOf(name, url) + if (bmp == null) listOf(getString(R.string.inbox_qr_missing)) else emptyList(),
                extra = qr,
                actions = listOf(
                    FormAction(getString(R.string.inbox_action_copy), FormActionStyle.Primary, autoDismiss = false) { _, _ ->
                        copyInboxLink(id)
                    },
                    FormAction(getString(R.string.action_close)) { _, _ -> sheets.dismiss() },
                ),
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}

internal fun InboxActivity.confirmDeleteInbox(id: String, title: String) {
    sheets.show {
        ConfirmSheet(
            state = ConfirmSheetState(
                title = getString(R.string.inbox_delete_title),
                subtitle = getString(R.string.inbox_delete_body, title),
                confirmLabel = getString(R.string.action_delete),
                cancelLabel = getString(R.string.action_cancel),
                destructive = true,
            ) {
                sheets.dismiss()
                doDeleteInbox(id)
            },
            onDismiss = { sheets.dismiss() },
        )
    }
}

internal fun InboxActivity.doDeleteInbox(id: String) {
    lifecycleScope.launch {
        try {
            withContext(Dispatchers.IO) { client.inboxDelete(id) }
            toast(getString(R.string.inbox_deleted))
            loadList()
        } catch (e: Exception) {
            toast(getString(R.string.inbox_action_failed, ErrorText.reason(applicationContext, e)))
        }
    }
}

internal fun InboxActivity.confirmArchiveSelected() {
    val inbox = ui.pendingInbox ?: return
    val names = ui.pendingSelected.toList()
    if (names.isEmpty()) return
    sheets.show {
        ConfirmSheet(
            state = ConfirmSheetState(
                title = getString(R.string.inbox_archive_title),
                subtitle = getString(R.string.inbox_archive_body, names.size, inbox.targetName.ifBlank { inbox.targetVpath }),
                confirmLabel = getString(R.string.inbox_action_archive),
                cancelLabel = getString(R.string.action_cancel),
                destructive = false,
            ) {
                sheets.dismiss()
                doArchive(inbox.id, names)
            },
            onDismiss = { sheets.dismiss() },
        )
    }
}

internal fun InboxActivity.doArchive(id: String, names: List<String>) {
    ui.busy = true
    lifecycleScope.launch {
        val result = try {
            withContext(Dispatchers.IO) { client.inboxArchive(id, names) }
        } catch (e: Exception) {
            ui.busy = false
            toast(getString(R.string.inbox_action_failed, ErrorText.reason(applicationContext, e)))
            return@launch
        }
        ui.busy = false
        if (result.moved > 0) {
            toast(getString(R.string.inbox_archived, result.moved))
        } else {
            toast(getString(R.string.inbox_action_failed, result.errors.firstOrNull().orEmpty()))
        }
        reload(keepPending = true)
    }
}

internal fun InboxActivity.confirmDiscardSelected() {
    val inbox = ui.pendingInbox ?: return
    val names = ui.pendingSelected.toList()
    if (names.isEmpty()) return
    sheets.show {
        ConfirmSheet(
            state = ConfirmSheetState(
                title = getString(R.string.inbox_discard_title),
                subtitle = getString(R.string.inbox_discard_body, names.size),
                confirmLabel = getString(R.string.inbox_action_discard),
                cancelLabel = getString(R.string.action_cancel),
                destructive = true,
            ) {
                sheets.dismiss()
                doDiscard(inbox.id, names)
            },
            onDismiss = { sheets.dismiss() },
        )
    }
}

internal fun InboxActivity.doDiscard(id: String, names: List<String>) {
    ui.busy = true
    lifecycleScope.launch {
        val result = try {
            withContext(Dispatchers.IO) { client.inboxDiscard(id, names) }
        } catch (e: Exception) {
            ui.busy = false
            toast(getString(R.string.inbox_action_failed, ErrorText.reason(applicationContext, e)))
            return@launch
        }
        ui.busy = false
        if (result.removed > 0) {
            toast(getString(R.string.inbox_discarded, result.removed))
        } else {
            toast(getString(R.string.inbox_action_failed, result.errors.firstOrNull().orEmpty()))
        }
        reload(keepPending = true)
    }
}
