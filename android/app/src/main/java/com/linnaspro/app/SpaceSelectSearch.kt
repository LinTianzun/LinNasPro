package com.linnaspro.app

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil.load
import com.google.android.material.materialswitch.MaterialSwitch
import com.linnaspro.app.backup.BackupConfig
import com.linnaspro.app.space.SpaceNotifyConfig
import com.linnaspro.app.space.SpaceNotifyPermission
import com.linnaspro.app.space.SpaceNotifyScheduler
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.DirBrowserSheet
import com.linnaspro.app.ui.sheet.DirBrowserState
import com.linnaspro.app.ui.sheet.DirEntry
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.FormAction
import com.linnaspro.app.ui.sheet.FormActionStyle
import com.linnaspro.app.ui.sheet.FormSheet
import com.linnaspro.app.ui.sheet.FormSheetState
import com.linnaspro.app.ui.sheet.SheetHost
import com.linnaspro.app.ui.space.SwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

    internal fun SpaceActivity.enterSelect(seq: Long) {
        selecting = true
        selectedSeqs.clear()
        if (seq > 0) selectedSeqs.add(seq)
        updateSelectBar()
        render()
    }

    internal fun SpaceActivity.toggleSelect(seq: Long) {
        if (!selectedSeqs.add(seq)) selectedSeqs.remove(seq)
        if (selectedSeqs.isEmpty()) {
            exitSelect()
            return
        }
        updateSelectBar()
        render()
    }

    internal fun SpaceActivity.exitSelect() {
        selecting = false
        selectedSeqs.clear()
        if (selBarReady()) selectBar.visibility = View.GONE
        if (boxReady()) render()
    }

    internal fun SpaceActivity.updateSelectBar() {
        if (!selBarReady()) return
        selectBar.visibility = if (selecting) View.VISIBLE else View.GONE
        if (selecting) selectLabel.text = "已选 ${selectedSeqs.size} 条"
    }

    internal fun SpaceActivity.copySelected() {
        val picked = messages.filter { it.seq in selectedSeqs }
        // 仅选中一条纯图片消息时,优先把图片本身写进剪贴板(FileProvider content URI)。
        val images = picked.flatMap { it.attachments }.filter { it.mime.startsWith("image/") }
        if (picked.size == 1 && images.size == 1 && summaryOf(picked[0]).isBlank()) {
            copyImageToClipboard(images[0])
            return
        }
        val text = spaceJoinCopiedText(picked.map { summaryOf(it) })
        if (text.isBlank()) {
            toast(getString(R.string.ui_no_text_to_copy))
            return
        }
        copyToClipboard(text)
        val n = picked.size
        exitSelect()
        toast(if (n > 1) "已复制 $n 条消息" else "已复制")
    }

    /**
     * 复制图片:下载到 cache/share 并生成 FileProvider content URI 放进 ClipData;
     * 任一步失败都回落到复制链接并 Snackbar 提示。
     */
    internal fun SpaceActivity.copyImageToClipboard(a: SpaceAttachment) {
        val link = client.spaceAttachmentUrl(a)
        lifecycleScope.launch {
            val uri = withContext(Dispatchers.IO) {
                try {
                    val dir = java.io.File(cacheDir, "share").apply { if (!exists()) mkdirs() }
                    val safe = a.name.ifBlank { "image" }.replace('/', '_')
                    val file = java.io.File(dir, if (safe.contains('.')) safe else "$safe.jpg")
                    file.outputStream().use { out ->
                        client.spaceDownloadAttachmentTo(a.id, client.spaceAttachmentUrl(a), out)
                    }
                    androidx.core.content.FileProvider.getUriForFile(
                        this@copyImageToClipboard,
                        "$packageName.fileprovider",
                        file,
                    )
                } catch (_: Exception) {
                    null
                }
            }
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            if (uri != null && cm != null) {
                cm.setPrimaryClip(ClipData.newUri(contentResolver, a.name.ifBlank { "image" }, uri))
                exitSelect()
                toast(getString(R.string.space_copied_image))
                return@launch
            }
            copyToClipboard(link)
            exitSelect()
            toast(getString(R.string.space_copy_image_failed))
        }
    }

    internal fun SpaceActivity.openSearch() {
        if (selecting) exitSelect()
        searchBar.visibility = View.VISIBLE
        searchInput.requestFocus()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        imm?.showSoftInput(searchInput, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
    }

    /** 退出搜索视图(不触发重绘),供点击结果后定位消息使用。 */
    internal fun SpaceActivity.exitSearch() {
        searchJob?.cancel()
        searchJob = null
        searchBar.visibility = View.GONE
        searchInput.setText("")
        searchMode = false
        searchQuery = ""
        searchResults.clear()
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        imm?.hideSoftInputFromWindow(searchInput.windowToken, 0)
    }

    internal fun SpaceActivity.closeSearch() {
        exitSearch()
        render()
    }

    /** 输入停顿 300ms 后再查,避免每次按键都打服务端。 */
    internal fun SpaceActivity.scheduleSearch() {
        val keyword = searchInput.text?.toString()?.trim().orEmpty()
        searchJob?.cancel()
        if (keyword.isEmpty()) {
            searchMode = false
            searchQuery = ""
            searchResults.clear()
            render()
            return
        }
        searchJob = lifecycleScope.launch {
            delay(300)
            try {
                val r = withContext(Dispatchers.IO) { client.spaceMessages(limit = 100, q = keyword, conv = activeConv) }
                if (keyword != searchInput.text?.toString()?.trim()) return@launch
                searchQuery = keyword
                searchResults.clear()
                searchResults.addAll(r.messages)
                searchMode = true
                render()
            } catch (e: Exception) {
                toast("搜索失败：${e.message}")
            }
        }
    }

    /** 长按消息:回复 / 复制 / 删除。 */
    internal fun SpaceActivity.showMessageActions(m: SpaceMessage) {
        val items = mutableListOf<ActionItem>()
        items += ActionItem(
            label = getString(R.string.ui_reply),
            subtitle = spaceReplySnippet(summaryOf(m), 40),
            onClick = { startReply(m) },
        )
        if (summaryOf(m).isNotBlank()) {
            items += ActionItem(label = getString(R.string.ui_copy_text), onClick = { copyText(m) })
        }
        items += ActionItem(label = getString(R.string.ui_multi_select_copy), onClick = { enterSelect(m.seq) })
        items += ActionItem(
            label = getString(R.string.action_delete),
            destructive = true,
            iconRes = R.drawable.ic_trash_bin,
            onClick = { confirmDelete(m) },
        )
        sheets.show {
            ActionSheet(
                state = ActionSheetState(title = getString(R.string.ui_message_actions), items = items),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun SpaceActivity.copyText(m: SpaceMessage) {
        val text = summaryOf(m)
        if (text.isBlank()) return
        copyToClipboard(text)
        toast("已复制")
    }

    internal fun SpaceActivity.copyToClipboard(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText(getString(R.string.ui_messages), text))
    }

    internal fun SpaceActivity.confirmDelete(m: SpaceMessage) {
        sheets.show {
            ConfirmSheet(
                state = ConfirmSheetState(
                    title = getString(R.string.ui_delete_this_message),
                    subtitle = getString(R.string.ui_attachments_are_deleted_too_and),
                    confirmLabel = getString(R.string.action_delete),
                    cancelLabel = getString(R.string.action_cancel),
                    destructive = true,
                    onConfirm = {
                        lifecycleScope.launch {
                            try {
                                withContext(Dispatchers.IO) { client.spaceDelete(m.seq) }
                                messages.removeAll { it.seq == m.seq }
                                if (replyTarget?.seq == m.seq) clearReply()
                                render()
                            } catch (e: Exception) {
                                toast("删除失败：${e.message}")
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun SpaceActivity.startReply(m: SpaceMessage) {
        replyTarget = m
        replyLabel.text = currentReplyPreview()
        replyBar.visibility = View.VISIBLE
        input.requestFocus()
    }

    internal fun SpaceActivity.clearReply() {
        replyTarget = null
        replyBar.visibility = View.GONE
        replyLabel.text = ""
    }

    /** 用当前输入区引用目标生成「回复 某某：摘要」快照。 */
    internal fun SpaceActivity.currentReplyPreview(): String {
        val m = replyTarget ?: return ""
        return "回复 ${senderName(m)}：${spaceReplySnippet(summaryOf(m), 40)}"
    }

    internal fun SpaceActivity.isMine(m: SpaceMessage): Boolean {
        if (sentSeqs.contains(m.seq)) return true
        if (m.deviceId.isBlank()) return false
        val local = Prefs.deviceId()
        if (m.deviceId == local) return true
        return m.deviceId == BackupConfig.expectedServerDeviceId(local)
    }

    internal fun SpaceActivity.sourceText(m: SpaceMessage): String {
        val platform = m.platform.ifBlank { "其他" }
        return if (m.deviceName.isBlank()) platform else "$platform · ${m.deviceName}"
    }

    /** 点击搜索结果:退出搜索并把目标消息滚到可见处(不在当前页时按 before 补一页)。 */
    internal fun SpaceActivity.locateMessage(m: SpaceMessage) {
        exitSearch()
        lifecycleScope.launch {
            if (messages.none { it.seq == m.seq }) {
                try {
                    val r = withContext(Dispatchers.IO) {
                        client.spaceMessages(before = m.seq + 1, limit = 50, conv = activeConv)
                    }
                    merge(r.messages)
                    cursor = maxOf(cursor, r.latest, r.messages.maxOfOrNull { it.seq } ?: 0L)
                } catch (_: Exception) {
                    // 定位失败就停在当前列表,不打扰用户。
                }
            }
            render()
            revealMessage(m.seq)
        }
    }

    /** 点击引用块:滚动到原消息,原消息不在当前页时补一页。 */
    internal fun SpaceActivity.scrollToSeq(seq: Long) {
        if (seq <= 0) return
        if (rowViews[seq] != null) {
            revealMessage(seq)
            return
        }
        lifecycleScope.launch {
            try {
                val r = withContext(Dispatchers.IO) { client.spaceMessages(before = seq + 1, limit = 50, conv = activeConv) }
                merge(r.messages)
                cursor = maxOf(cursor, r.latest, r.messages.maxOfOrNull { it.seq } ?: 0L)
                render()
                revealMessage(seq)
            } catch (_: Exception) {
                toast(getString(R.string.ui_original_message_not_found))
            }
        }
    }

    internal fun SpaceActivity.revealMessage(seq: Long) {
        val v = rowViews[seq] ?: return
        scroll.post { scroll.smoothScrollTo(0, (v.top - dp(12)).coerceAtLeast(0)) }
    }
