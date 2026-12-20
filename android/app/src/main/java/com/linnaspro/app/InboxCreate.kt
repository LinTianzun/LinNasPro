package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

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
import com.linnaspro.app.ui.inbox.InboxCreateError
import com.linnaspro.app.ui.inbox.inboxParseExts
import com.linnaspro.app.ui.inbox.inboxValidateCreate
import com.linnaspro.app.ui.sheet.DirBrowserSheet
import com.linnaspro.app.ui.sheet.DirBrowserState
import com.linnaspro.app.ui.sheet.DirEntry
import com.linnaspro.app.ui.sheet.FormAction
import com.linnaspro.app.ui.sheet.FormActionStyle
import com.linnaspro.app.ui.sheet.FormField
import com.linnaspro.app.ui.sheet.FormSheet
import com.linnaspro.app.ui.sheet.FormSheetState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 新建收集箱:先用 [DirBrowserSheet] 选目标目录,再 [FormSheet] 填写名称 / 有效期 /
 * 文件数 / 单文件大小 / 扩展名 / 密码,校验通过后调 `POST /api/inbox`,最后展示链接与二维码。
 */

internal fun InboxActivity.openCreateFlow() {
    sheets.show {
        DirBrowserSheet(
            state = DirBrowserState(
                title = getString(R.string.inbox_pick_dir),
                primaryLabel = getString(R.string.action_ok),
                cancelLabel = getString(R.string.action_cancel),
                crumbText = { path -> if (path.isBlank()) getString(R.string.inbox_libraries) else path },
                loader = { path -> inboxDirEntries(path) },
                onPrimary = { path, _ ->
                    showCreateForm(path.ifBlank { "/" })
                    null
                },
                upEntry = { path -> inboxUpEntry(path) },
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}

/** 目录选择器的数据源:根层列存储库,子层只列目录。 */
private suspend fun InboxActivity.inboxDirEntries(path: String): List<DirEntry> {
    if (path.isBlank()) {
        return withContext(Dispatchers.IO) { runCatching { client.libs() }.getOrDefault(emptyList()) }
            .map { DirEntry(label = it.name, path = "/" + it.id, isDir = true) }
    }
    return withContext(Dispatchers.IO) { runCatching { client.ls(path) }.getOrNull() }
        ?.entries.orEmpty()
        .filter { it.isDir }
        .map { e -> DirEntry(label = e.name, path = e.vpath ?: (path.trimEnd('/') + "/" + e.name), isDir = true) }
}

/** 「上一级」动作行;已在存储库根层(false=库根)返回 null。 */
private fun InboxActivity.inboxUpEntry(path: String): DirEntry? {
    val trimmed = path.trimEnd('/')
    if (trimmed.isBlank() || trimmed.count { it == '/' } <= 1) return null
    return DirEntry(label = getString(R.string.inbox_up), path = trimmed.substringBeforeLast('/'), isDir = true)
}

internal fun InboxActivity.showCreateForm(targetVpath: String) {
    val shownTarget = targetVpath.ifBlank { "/" }
    sheets.show {
        FormSheet(
            state = FormSheetState(
                title = getString(R.string.inbox_create_title),
                subtitle = getString(R.string.inbox_edit_target, shownTarget),
                fields = listOf(
                    FormField(getString(R.string.inbox_field_name)),
                    FormField(getString(R.string.inbox_field_expires), "72", numeric = true),
                    FormField(getString(R.string.inbox_field_max_files), "50", numeric = true),
                    FormField(getString(R.string.inbox_field_max_mb), "512", numeric = true),
                    FormField(getString(R.string.inbox_field_exts)),
                    FormField(getString(R.string.inbox_field_password), password = true),
                ),
                validate = { values, _ -> validateCreateValues(values) },
                actions = listOf(
                    FormAction(getString(R.string.inbox_create), FormActionStyle.Primary) { values, _ ->
                        submitCreate(shownTarget, values)
                    },
                    FormAction(getString(R.string.action_cancel), FormActionStyle.Tonal) { _, _ -> sheets.dismiss() },
                ),
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}

/** 表单数值校验:名称必填;有效期 / 文件数 / 单文件大小走纯逻辑范围检查。 */
internal fun InboxActivity.validateCreateValues(values: List<String>): String? {
    if (values[0].isBlank()) return getString(R.string.inbox_need_name)
    val hours = values.getOrNull(1)?.trim()?.toIntOrNull()
    val maxFiles = values.getOrNull(2)?.trim()?.toIntOrNull()
    val maxMb = values.getOrNull(3)?.trim()?.toIntOrNull()
    return when (inboxValidateCreate(hours, maxFiles, maxMb)) {
        InboxCreateError.Expires -> getString(R.string.inbox_bad_expires)
        InboxCreateError.MaxFiles -> getString(R.string.inbox_bad_max_files)
        InboxCreateError.MaxFileMb -> getString(R.string.inbox_bad_max_mb)
        InboxCreateError.None -> null
    }
}

internal fun InboxActivity.submitCreate(targetVpath: String, values: List<String>) {
    val name = values[0].trim()
    val hours = values.getOrNull(1)?.trim()?.toIntOrNull() ?: 72
    val maxFiles = values.getOrNull(2)?.trim()?.toIntOrNull() ?: 50
    val maxMb = values.getOrNull(3)?.trim()?.toIntOrNull() ?: 512
    val exts = inboxParseExts(values.getOrNull(4).orEmpty())
    val password = values.getOrNull(5).orEmpty()
    sheets.dismiss()
    ui.busy = true
    lifecycleScope.launch {
        val result = try {
            withContext(Dispatchers.IO) {
                client.inboxCreate(name, targetVpath, hours, maxFiles, maxMb, exts, password)
            }
        } catch (e: Exception) {
            ui.busy = false
            toast(getString(R.string.inbox_create_failed, ErrorText.reason(applicationContext, e)))
            return@launch
        }
        ui.busy = false
        toast(getString(R.string.inbox_created))
        loadList()
        showCreatedLink(result.id, result.name.ifBlank { name })
    }
}

/** 新建成功后的链接 + 二维码弹层。 */
internal fun InboxActivity.showCreatedLink(id: String, name: String) {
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
                title = getString(R.string.inbox_created_hint),
                texts = listOf(name, url),
                extra = qr,
                actions = listOf(
                    FormAction(getString(R.string.inbox_action_copy), FormActionStyle.Primary, autoDismiss = false) { _, _ ->
                        copyInboxLink(id)
                    },
                    FormAction(getString(R.string.inbox_action_qr), FormActionStyle.Tonal, autoDismiss = false) { _, _ ->
                        showInboxQr(id, name)
                    },
                    FormAction(getString(R.string.action_close)) { _, _ -> sheets.dismiss() },
                ),
            ),
            onDismiss = { sheets.dismiss() },
        )
    }
}
