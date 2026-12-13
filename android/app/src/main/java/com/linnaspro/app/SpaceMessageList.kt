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
import com.linnaspro.app.ui.loadThumb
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

    internal fun SpaceActivity.render() {
        // 消息被删除 / 重载后,清掉已不存在的选中项。
        if (selecting) {
            val alive = messages.mapTo(HashSet()) { it.seq }
            selectedSeqs.retainAll(alive)
            if (selectedSeqs.isEmpty()) {
                selecting = false
                selectBar.visibility = View.GONE
            } else {
                updateSelectBar()
            }
        }
        box.removeAllViews()
        rowViews.clear()
        if (searchMode) {
            renderSearchResults()
            return
        }
        if (messages.isEmpty() && pending.isEmpty()) {
            box.addView(
                ScreenUi.emptyState(
                    this,
                    getString(R.string.ui_no_messages_yet),
                    getString(R.string.ui_type_below_or_tap_the),
                ),
            )
            return
        }
        var lastDay = -1L
        messages.forEach { m ->
            val day = m.created / 86_400L
            if (day != lastDay) {
                lastDay = day
                box.addView(dayDivider(m.created))
            }
            val row = messageRow(m)
            rowViews[m.seq] = row
            box.addView(row)
        }
        pending.forEach { box.addView(pendingRow(it)) }
        // 只在用户本来就在底部附近时才自动滚底,避免读历史时被打断。
        val anchor = scroll.getChildAt(0)?.height ?: 0
        if (anchor > 0 && scroll.height > 0) {
            val nearBottom = scroll.scrollY + scroll.height >= anchor - dp(220)
            if (nearBottom) scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        } else {
            scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
        }
    }

    /** 日期分隔条:居中胶囊,浅色字。 */
    internal fun SpaceActivity.dayDivider(sec: Long): View {
        val label = java.text.SimpleDateFormat(getString(R.string.space_day_format), Locale.getDefault()).format(Date(sec * 1000))
        val pill = android.widget.TextView(this).apply {
            text = label
            textSize = 10.5f
            setTextColor(ThemeColors.color(this@dayDivider, R.attr.lTextDim))
            gravity = android.view.Gravity.CENTER
            setPadding(dp(12), dp(3), dp(12), dp(3))
            background = GradientDrawable().apply {
                setColor(ThemeColors.color(this@dayDivider, R.attr.lSurfaceHigh))
                cornerRadius = dp(10).toFloat()
            }
        }
        return LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(6))
            addView(pill)
        }
    }

    internal fun SpaceActivity.messageRow(m: SpaceMessage): View {
        val mine = isMine(m)
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (mine) Gravity.END else Gravity.START
            setPadding(if (mine) dp(56) else 0, 0, if (mine) 0 else dp(56), 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
        }
        val fgAttr = if (mine) R.attr.lOnPrimary else R.attr.lText
        val bubble = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bubbleBackground(mine)
            setPadding(dp(13), dp(9), dp(13), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        if (m.replyTo > 0) bubble.addView(replyQuoteView(m))
        if (m.text.isNotBlank()) {
            bubble.addView(
                ScreenUi.text(this, m.text, R.dimen.text_md, fgAttr).apply {
                    setLineSpacing(0f, 1.15f)
                },
            )
        }
        m.attachments.forEach { a ->
            bubble.addView(attachmentView(a, fgAttr))
        }
        // 群聊里对端消息在气泡上方标出发送者名 + 设备名，避免同一条消息看不出是谁发的。
        if (convKind == SpaceConversation.GROUP && !mine) {
            val device = m.deviceName
            val senderLine = if (device.isNotBlank()) "${senderName(m)} · $device" else senderName(m)
            wrap.addView(
                ScreenUi.text(this, senderLine, R.dimen.text_caption, R.attr.lTextDim, maxLines = 1, ellipsize = true).apply {
                    setPadding(dp(4), 0, dp(4), dp(2))
                },
            )
        }
        wrap.addView(bubble)
        if (selecting) {
            wrap.setOnClickListener { toggleSelect(m.seq) }
            wrap.setOnLongClickListener { toggleSelect(m.seq); true }
            if (selectedSeqs.contains(m.seq)) wrap.background = selectionBackground()
        } else {
            wrap.setOnLongClickListener { showMessageActions(m); true }
        }

        val meta = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        meta.addView(sourceChip(m, mine))
        meta.addView(
            ScreenUi.text(this, fmtTime(m.created), R.dimen.text_caption, R.attr.lTextDim).apply {
                setPadding(dp(6), 0, 0, 0)
            },
        )
        if (!selecting) {
            meta.addView(
                ImageView(this).apply {
                    setImageResource(R.drawable.ic_trash_bin)
                    imageTintList = ThemeColors.csl(this@messageRow, R.attr.lTextDim)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    contentDescription = getString(R.string.ui_delete_message)
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                    setOnClickListener { confirmDelete(m) }
                },
                LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginStart = dp(4) },
            )
        }
        wrap.addView(meta)
        return wrap
    }

    /** 气泡内引用块:展示回复目标快照,点击尽量滚到原消息。 */
    internal fun SpaceActivity.replyQuoteView(m: SpaceMessage): View {
        val mine = isMine(m)
        val originalMine = messages.firstOrNull { it.seq == m.replyTo }?.let { isMine(it) }
        val label = spaceReplySenderLabel(m.replySender, originalMine)
        val snippet = m.replyText.ifBlank { getString(R.string.ui_attachment) }
        val tint = ThemeColors.color(this, if (mine) R.attr.lOnPrimary else R.attr.lPrimary)
        return ScreenUi.text(
            this,
            "回复 $label：$snippet",
            R.dimen.text_caption,
            if (mine) R.attr.lOnPrimary else R.attr.lText,
            maxLines = 2,
            ellipsize = true,
        ).apply {
            setPadding(dp(8), dp(4), dp(8), dp(4))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(tint, if (mine) 40 else 28))
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(4) }
            setOnClickListener { scrollToSeq(m.replyTo) }
        }
    }

    /** 发送失败的本地条目:右侧中性气泡 + 「点击重试」。 */
    internal fun SpaceActivity.pendingRow(p: SpaceActivity.PendingSend): View {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            setPadding(dp(56), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(12) }
            setOnClickListener { retryPending(p) }
        }
        val bubble = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = bubbleBackground(false)
            setPadding(dp(13), dp(9), dp(13), dp(9))
        }
        if (p.replyPreview.isNotBlank()) {
            bubble.addView(
                ScreenUi.text(this, p.replyPreview, R.dimen.text_caption, R.attr.lTextDim, maxLines = 2, ellipsize = true),
            )
        }
        if (p.text.isNotBlank()) {
            bubble.addView(
                ScreenUi.text(this, p.text, R.dimen.text_md, R.attr.lText).apply {
                    setLineSpacing(0f, 1.15f)
                },
            )
        }
        val attachmentName = p.attachment?.name ?: p.name
        if (attachmentName.isNotBlank()) {
            bubble.addView(
                ScreenUi.text(this, attachmentName, R.dimen.text_sm, R.attr.lText, maxLines = 1, ellipsize = true),
            )
        }
        wrap.addView(bubble)
        wrap.addView(
            ScreenUi.text(this, getString(R.string.ui_send_failed_tap_to_retry), R.dimen.text_caption, R.attr.lDanger).apply {
                setPadding(0, dp(4), 0, 0)
            },
        )
        return wrap
    }

    /** 来源端标签:PC / Android / iOS + 设备名,一眼看出消息来自哪一端。 */
    internal fun SpaceActivity.sourceChip(m: SpaceMessage, mine: Boolean): TextView {
        val chip = ScreenUi.text(this, sourceText(m), R.dimen.text_caption, R.attr.lTextDim).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(9).toFloat()
            val c = ThemeColors.color(this@sourceChip, if (mine) R.attr.lPrimary else R.attr.lSurfaceHigh)
            setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(c, if (mine) 44 else 255))
        }
        chip.background = bg
        return chip
    }

    internal fun SpaceActivity.attachmentView(a: SpaceAttachment, fgAttr: Int): View {
        return if (a.mime.startsWith("image/")) {
            ImageView(this).apply {
                load(client.spaceAttachmentUrl(a))
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = a.name
                layoutParams = LinearLayout.LayoutParams(dp(210), dp(150)).apply {
                    topMargin = dp(6)
                }
                setOnClickListener { openExternally(a) }
                setOnLongClickListener { showAttachmentActions(a); true }
            }
        } else {
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(2))
                setOnClickListener {
                    if (isPlayable(a)) playAttachment(a) else showAttachmentActions(a)
                }
                setOnLongClickListener { showAttachmentActions(a); true }
                addView(
                    ImageView(this@attachmentView).apply {
                        // 非图片附件:用服务端首帧/文档缩略图,失败(404/网络)回落类型图标。
                        loadThumb(client.spaceAttachmentThumbUrl(a)) {
                            placeholder(R.drawable.ic_file)
                            error(R.drawable.ic_file)
                        }
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        contentDescription = ""
                    },
                    LinearLayout.LayoutParams(dp(36), dp(36)),
                )
                addView(
                    ScreenUi.text(
                        this@attachmentView,
                        "${a.name}\n${fmtSize(a.size)}",
                        R.dimen.text_sm,
                        fgAttr,
                        maxLines = 2,
                        ellipsize = true,
                    ).apply {
                        setPadding(dp(8), 0, dp(8), 0)
                    },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(
                    ImageView(this@attachmentView).apply {
                        setImageResource(R.drawable.ic_more)
                        imageTintList = ThemeColors.csl(this@attachmentView, fgAttr)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        contentDescription = getString(R.string.ui_attachment_actions)
                        setOnClickListener { showAttachmentActions(a) }
                    },
                    LinearLayout.LayoutParams(dp(24), dp(24)),
                )
            }
        }
    }

    /** 本机消息用主题色气泡靠右,对端消息用中性气泡靠左,并保留一个尖角。 */
    internal fun SpaceActivity.bubbleBackground(mine: Boolean): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        val r = dp(16).toFloat()
        val small = dp(5).toFloat()
        cornerRadii = if (mine) {
            floatArrayOf(r, r, r, r, small, small, r, r)
        } else {
            floatArrayOf(r, r, small, small, r, r, r, r)
        }
        if (mine) {
            val base = ThemeColors.color(this@bubbleBackground, R.attr.lPrimary)
            colors = intArrayOf(
                lighten(base, 0.14f),
                base,
                darken(base, 0.08f),
            )
            orientation = GradientDrawable.Orientation.TL_BR
        } else {
            setColor(ThemeColors.color(this@bubbleBackground, R.attr.lSurface))
            setStroke(dp(1), ThemeColors.color(this@bubbleBackground, R.attr.lOutline).let { c ->
                androidx.core.graphics.ColorUtils.blendARGB(c, ThemeColors.color(this@bubbleBackground, R.attr.lInk), 0.35f)
            })
        }
    }

    /** 颜色提亮 / 压暗(气泡渐变用)。 */
    internal fun SpaceActivity.lighten(c: Int, t: Float): Int =
        androidx.core.graphics.ColorUtils.blendARGB(c, android.graphics.Color.WHITE, t)

    internal fun SpaceActivity.darken(c: Int, t: Float): Int =
        androidx.core.graphics.ColorUtils.blendARGB(c, android.graphics.Color.BLACK, t)

    internal fun SpaceActivity.selectionBackground(): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(14).toFloat()
        setColor(
            androidx.core.graphics.ColorUtils.setAlphaComponent(
                ThemeColors.color(this@selectionBackground, R.attr.lPrimary),
                30,
            ),
        )
    }

    internal fun SpaceActivity.highlight(sp: SpannableString, keyword: String) {
        if (keyword.isBlank()) return
        val lower = sp.toString().lowercase(Locale.getDefault())
        val needle = keyword.lowercase(Locale.getDefault())
        val color = ThemeColors.color(this, R.attr.lPrimary)
        var i = lower.indexOf(needle)
        while (i >= 0) {
            sp.setSpan(ForegroundColorSpan(color), i, i + needle.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            i = lower.indexOf(needle, i + needle.length)
        }
    }

    /** 消息展示摘要:正文优先,纯附件消息列出附件名。 */
    internal fun SpaceActivity.summaryOf(m: SpaceMessage): String =
        m.text.ifBlank { m.attachments.joinToString("、") { it.name } }

    /** 引用条与气泡里的发送者展示名。 */
    internal fun SpaceActivity.senderName(m: SpaceMessage): String =
        m.sender.ifBlank { if (isMine(m)) getString(R.string.ui_me) else m.deviceName.ifBlank { getString(R.string.ui_other_party) } }

    /** A-17:体积文案只有一份实现 —— 见 [FileFormat.size]。 */
    internal fun SpaceActivity.fmtSize(n: Long): String = FileFormat.size(n)

    private fun fmtTime(sec: Long): String =
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(sec * 1000))

    internal fun SpaceActivity.fmtTime(sec: Long): String =
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(sec * 1000))

    internal fun SpaceActivity.dp(v: Int): Int = ScreenUi.dp(this, v)


    internal fun SpaceActivity.renderSearchResults() {
        if (searchResults.isEmpty()) {
            box.addView(
                ScreenUi.emptyState(this, getString(R.string.ui_no_matching_messages), getString(R.string.ui_try_another_keyword_message_text)),
            )
            return
        }
        box.addView(
            ScreenUi.text(this, "找到 ${searchResults.size} 条消息", R.dimen.text_caption, R.attr.lTextDim)
                .apply { setPadding(dp(4), 0, dp(4), dp(8)) },
        )
        searchResults.forEach { box.addView(searchResultRow(it)) }
    }

    /** 搜索结果行:发送者 + 时间 + 命中摘要(命中词主色高亮)。 */
    internal fun SpaceActivity.searchResultRow(m: SpaceMessage): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_sheet_row)
            foreground = androidx.appcompat.content.res.AppCompatResources.getDrawable(getContext(), R.drawable.bg_ripple)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8) }
            setOnClickListener { locateMessage(m) }
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(
            ScreenUi.text(this, senderName(m), R.dimen.text_caption, R.attr.lPrimary, maxLines = 1, ellipsize = true),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        head.addView(
            ScreenUi.text(this, sourceText(m), R.dimen.text_caption, R.attr.lTextDim, maxLines = 1, ellipsize = true)
                .apply { setPadding(dp(8), 0, 0, 0) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        head.addView(
            ScreenUi.text(this, fmtTime(m.created), R.dimen.text_caption, R.attr.lTextDim),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        card.addView(head)

        val summary = spaceSearchSnippet(summaryOf(m), searchQuery)
        val sp = SpannableString(summary)
        highlight(sp, searchQuery)
        card.addView(
            ScreenUi.text(this, summary, R.dimen.text_sm, R.attr.lText, maxLines = 2, ellipsize = true)
                .apply {
                    text = sp
                    setPadding(0, dp(4), 0, 0)
                },
        )
        return card
    }
