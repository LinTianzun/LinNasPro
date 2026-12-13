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
import com.linnaspro.app.ui.space.SpaceConversation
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

    internal fun SpaceActivity.sendText() {
        if (selecting) exitSelect()
        val text = input.text?.toString()?.trim().orEmpty()
        if (text.isEmpty() || sending) return
        val replyTo = replyTarget?.seq ?: 0L
        val replyPreview = currentReplyPreview()
        val clientId = UUID.randomUUID().toString()
        sending = true
        sendBtn.isEnabled = false
        lifecycleScope.launch {
            try {
                val m = withContext(Dispatchers.IO) {
                    client.spaceSend(text, clientId = clientId, replyTo = replyTo, conv = activeConv)
                }
                sentSeqs.add(m.seq)
                input.setText("")
                clearReply()
                merge(listOf(m))
                cursor = maxOf(cursor, m.seq)
                render()
                reportRead()
            } catch (e: Exception) {
                // 保留失败条目,点击可用同一 clientId 重试(服务端幂等)。
                pending.add(SpaceActivity.PendingSend(text, clientId, replyTo, replyPreview))
                input.setText("")
                clearReply()
                render()
                toast(getString(R.string.ui_send_failed_kept_in_the))
            } finally {
                sending = false
                sendBtn.isEnabled = true
            }
        }
    }

    internal suspend fun SpaceActivity.uploadOne(uri: Uri) {
        val prepared = try {
            prepare(uri)
        } catch (e: Exception) {
            toast("读取文件失败：${e.message}")
            return
        }
        val text = input.text?.toString()?.trim().orEmpty()
        val replyTo = replyTarget?.seq ?: 0L
        val replyPreview = currentReplyPreview()
        val clientId = UUID.randomUUID().toString()
        showProgress(prepared.name, 0f)
        var att: SpaceAttachment? = null
        try {
            val uploaded = withContext(Dispatchers.IO) {
                client.spaceUpload(
                    streamFactory = prepared.open,
                    size = prepared.size,
                    name = prepared.name,
                    mime = prepared.mime,
                    onProgress = { sent ->
                        val ratio = if (prepared.size > 0) sent.toFloat() / prepared.size else 1f
                        runOnUiThread { showProgress(prepared.name, ratio) }
                    },
                )
            }
            att = uploaded
            val m = withContext(Dispatchers.IO) {
                client.spaceSend(text, listOf(uploaded.id), clientId, replyTo, conv = activeConv)
            }
            sentSeqs.add(m.seq)
            input.setText("")
            clearReply()
            merge(listOf(m))
            cursor = maxOf(cursor, m.seq)
            render()
            reportRead()
        } catch (e: Exception) {
            pending.add(
                SpaceActivity.PendingSend(
                    text = text,
                    clientId = clientId,
                    replyTo = replyTo,
                    replyPreview = replyPreview,
                    attachment = att,
                    sourceUri = if (att == null) uri else null,
                    mime = prepared.mime,
                    name = prepared.name,
                ),
            )
            input.setText("")
            clearReply()
            render()
            toast(getString(R.string.ui_send_failed_kept_in_the))
        } finally {
            prepared.cleanup()
            hideProgress()
        }
    }

    /** 重试发送失败条目:附件已上传时直接重发,否则按原 URI 重新上传。 */
    internal fun SpaceActivity.retryPending(p: SpaceActivity.PendingSend) {
        if (sending) return
        sending = true
        sendBtn.isEnabled = false
        lifecycleScope.launch {
            try {
                var att = p.attachment
                if (att == null && p.sourceUri != null) {
                    val prepared = prepare(p.sourceUri)
                    showProgress(prepared.name, 0f)
                    try {
                        att = withContext(Dispatchers.IO) {
                            client.spaceUpload(
                                streamFactory = prepared.open,
                                size = prepared.size,
                                name = prepared.name,
                                mime = p.mime.ifBlank { prepared.mime },
                                onProgress = { sent ->
                                    val ratio = if (prepared.size > 0) sent.toFloat() / prepared.size else 1f
                                    runOnUiThread { showProgress(prepared.name, ratio) }
                                },
                            )
                        }
                        p.attachment = att
                    } finally {
                        prepared.cleanup()
                    }
                }
                val ids = listOfNotNull(att?.id?.takeIf { it.isNotBlank() })
                val m = withContext(Dispatchers.IO) {
                    client.spaceSend(p.text, ids, p.clientId, p.replyTo, conv = activeConv)
                }
                sentSeqs.add(m.seq)
                pending.remove(p)
                merge(listOf(m))
                cursor = maxOf(cursor, m.seq)
                render()
                reportRead()
            } catch (e: Exception) {
                render()
                toast("重试失败：${e.message}")
            } finally {
                hideProgress()
                sending = false
                sendBtn.isEnabled = true
            }
        }
    }

    /** SAF 的 SIZE 可能拿不到:此时先落到缓存文件,保证分块上传有明确总长度。 */
    internal fun SpaceActivity.prepare(uri: Uri): SpaceActivity.Prepared {
        val name = queryName(uri)
        val mime = contentResolver.getType(uri) ?: "application/octet-stream"
        val known = querySize(uri)
        if (known != null) {
            return SpaceActivity.Prepared(name, known, mime, {
                contentResolver.openInputStream(uri) ?: throw IOException(getString(R.string.ui_couldn_t_read_the_file))
            }, {})
        }
        val tmp = java.io.File(cacheDir, "space-${System.currentTimeMillis()}-${name.replace('/', '_')}")
        contentResolver.openInputStream(uri)?.use { input ->
            tmp.outputStream().use { out -> input.copyTo(out) }
        } ?: throw IOException(getString(R.string.ui_couldn_t_read_the_file))
        return SpaceActivity.Prepared(name, tmp.length(), mime, { tmp.inputStream() }, { tmp.delete() })
    }

    internal fun SpaceActivity.queryName(uri: Uri): String {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0 && !c.isNull(i)) {
                    val n = c.getString(i).trim()
                    if (n.isNotEmpty()) return n
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: getString(R.string.ui_attachment_2)
    }

    internal fun SpaceActivity.querySize(uri: Uri): Long? {
        contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.SIZE)
                if (i >= 0 && !c.isNull(i)) return c.getLong(i).coerceAtLeast(0)
            }
        }
        contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
            if (afd.length >= 0) return afd.length
        }
        return null
    }

    /** 首屏加载完成后建立 SSE;失败或断开时由前台轮询兜底。 */
    internal fun SpaceActivity.startSse() {
        if (sse != null || isFinishing || isDestroyed) return
        // 多会话下仅自会话走 SSE(服务端事件流以会话为维度);其余会话靠前台轮询补齐。
        if (convKind != SpaceConversation.SELF) {
            sseActive = false
            return
        }
        val gen = ++sseGeneration
        sseActive = true
        sse = client.spaceSubscribe(
            after = cursor,
            onEvent = { type, seq ->
                runOnUiThread {
                    if (gen != sseGeneration || isFinishing || isDestroyed) return@runOnUiThread
                    when (type) {
                        "delete" -> {
                            if (messages.removeAll { it.seq == seq }) {
                                if (replyTarget?.seq == seq) clearReply()
                                render()
                            }
                        }
                        "message", "catchup" -> lifecycleScope.launch { pull() }
                    }
                }
            },
            onClosed = {
                runOnUiThread {
                    if (gen == sseGeneration) {
                        sse = null
                        sseActive = false
                    }
                }
            },
        )
    }

    /** 关闭 SSE 订阅;递增代号让旧连接的回调失效。 */
    internal fun SpaceActivity.closeRealtime() {
        sseGeneration++
        sse?.close()
        sse = null
        sseActive = false
    }

    internal suspend fun SpaceActivity.reportRead() {
        val seq = cursor
        if (seq <= 0 || seq <= reportedSeq) return
        try {
            withContext(Dispatchers.IO) { client.spaceMarkRead(seq, conv = activeConv) }
            reportedSeq = maxOf(reportedSeq, seq)
        } catch (_: Exception) {
            // 已读上报失败不影响收发,下一轮前台同步继续尝试。
        }
    }

    internal suspend fun SpaceActivity.loadLatest() {
        try {
            val r = withContext(Dispatchers.IO) { client.spaceMessages(limit = 50, conv = activeConv) }
            messages.clear()
            messages.addAll(r.messages)
            cursor = maxOf(r.latest, messages.maxOfOrNull { it.seq } ?: 0L)
            loaded = true
            render()
            reportRead()
        } catch (e: Exception) {
            if (!loaded) render()
            toast("读取消息失败：${e.message}")
        }
    }

    internal suspend fun SpaceActivity.pull() {
        if (!loaded || sending || pulling) return
        pulling = true
        try {
            val r = withContext(Dispatchers.IO) { client.spaceMessages(after = cursor, limit = 50, conv = activeConv) }
            if (r.messages.isNotEmpty()) {
                merge(r.messages)
                cursor = maxOf(cursor, r.latest, r.messages.maxOf { it.seq })
                render()
            } else if (r.latest > cursor) {
                cursor = r.latest
            }
            reportRead()
        } catch (_: Exception) {
            // 网络暂时不可用:保留当前列表,下一轮轮询/推送继续补。
        } finally {
            pulling = false
        }
    }

    internal fun SpaceActivity.merge(incoming: List<SpaceMessage>) {
        if (incoming.isEmpty()) return
        val map = messages.associateBy { it.seq }.toMutableMap()
        incoming.forEach { map[it.seq] = it }
        messages.clear()
        messages.addAll(map.values.sortedBy { it.seq })
    }
