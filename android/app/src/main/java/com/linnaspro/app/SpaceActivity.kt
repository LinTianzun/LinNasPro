package com.linnaspro.app

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputType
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

/**
 * 对话空间:同一账号的 Web 与 Android 之间的私人收件箱。
 *
 * 纯代码生成视图,复用 [ScreenUi] / [Sheet] 的视觉体系;打开时拉最近 50 条,
 * 在前台每 3 秒按 seq 游标补齐,离开页面即停止轮询。附件走分块上传,
 * 可选下载到手机或保存到服务端存储库。
 */
class SpaceActivity : AppCompatActivity() {

    companion object {
        fun start(ctx: Context) {
            ctx.startActivity(Intent(ctx, SpaceActivity::class.java))
        }
    }

    private val client = LinNasProClient()
    private val messages = mutableListOf<SpaceMessage>()
    private var cursor = 0L
    private var loaded = false
    private var pollJob: Job? = null
    private var sending = false
    private var reportedSeq = 0L

    private lateinit var scroll: ScrollView
    private lateinit var box: LinearLayout
    private lateinit var input: EditText
    private lateinit var sendBtn: Button
    private lateinit var progressRow: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var progressText: TextView

    private val pickFiles =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isEmpty()) return@registerForActivityResult
            lifecycleScope.launch {
                for (uri in uris) uploadOne(uri)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        Prefs.init(applicationContext)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(ThemeColors.color(this@SpaceActivity, R.attr.lInk))
        }

        // ---- 顶栏 ----
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        bar.addView(
            ScreenUi.headerTextButton(this, "返回") { finish() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        bar.addView(
            ScreenUi.text(this, "对话空间", R.dimen.text_lg, R.attr.lText, bold = true, maxLines = 1, ellipsize = true).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), 0, dp(4), 0)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        bar.addView(
            ScreenUi.headerTextButton(this, "管理") { showManage() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        bar.addView(
            ScreenUi.headerTextButton(this, "刷新") {
                lifecycleScope.launch { loadLatest() }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        root.addView(bar)
        root.addView(
            View(this).apply { setBackgroundResource(R.drawable.bg_divider) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                setMargins(dp(16), 0, dp(16), 0)
            },
        )

        // ---- 消息区 ----
        scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
        }
        box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        scroll.addView(
            box,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        // ---- 上传进度 ----
        progressRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(16), dp(4), dp(16), 0)
        }
        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
            layoutParams = LinearLayout.LayoutParams(0, dp(4), 1f)
        }
        progressText = ScreenUi.text(this, "", R.dimen.text_caption, R.attr.lTextDim)
        progressRow.addView(progressText)
        progressRow.addView(
            progressBar,
            LinearLayout.LayoutParams(0, dp(4), 1f).apply { marginStart = dp(8) },
        )
        root.addView(progressRow)

        // ---- 输入区 ----
        val composer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(dp(12), dp(8), dp(12), dp(12))
        }
        composer.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_upload)
                imageTintList = ThemeColors.csl(this@SpaceActivity, R.attr.lPrimary)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = "发送文件"
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = ScreenUi.borderlessBackground(this@SpaceActivity)
                setOnClickListener { pickFiles.launch(arrayOf("*/*")) }
            },
            LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(8) },
        )
        input = EditText(this).apply {
            hint = "输入消息…"
            setHintTextColor(ThemeColors.color(this@SpaceActivity, R.attr.lTextDim))
            setTextColor(ThemeColors.color(this@SpaceActivity, R.attr.lText))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ScreenUi.sp(this@SpaceActivity, R.dimen.text_sm))
            setBackgroundResource(R.drawable.bg_sheet_input)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            maxLines = 4
            minLines = 1
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        composer.addView(
            input,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        sendBtn = Button(this).apply {
            text = "发送"
            isAllCaps = false
            setTextColor(ThemeColors.color(this@SpaceActivity, R.attr.lOnPrimary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ScreenUi.sp(this@SpaceActivity, R.dimen.text_sm))
            minWidth = 0
            minHeight = 0
            stateListAnimator = null
            backgroundTintList = null
            setBackgroundResource(R.drawable.bg_button_primary)
            setPadding(dp(16), 0, dp(16), 0)
            setOnClickListener { sendText() }
        }
        composer.addView(
            sendBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply { marginStart = dp(8) },
        )
        root.addView(composer)

        setContentView(root)
    }

    override fun onStart() {
        super.onStart()
        pollJob = lifecycleScope.launch {
            loadLatest()
            while (isActive) {
                delay(3000)
                pull()
            }
        }
    }

    override fun onStop() {
        pollJob?.cancel()
        pollJob = null
        super.onStop()
    }

    // ---- 数据 ----

    private suspend fun reportRead() {
        val seq = cursor
        if (seq <= 0 || seq <= reportedSeq) return
        try {
            withContext(Dispatchers.IO) { client.spaceMarkRead(seq) }
            reportedSeq = maxOf(reportedSeq, seq)
        } catch (_: Exception) {
            // 已读上报失败不影响收发,下一轮前台同步继续尝试。
        }
    }

    private suspend fun loadLatest() {
        try {
            val r = withContext(Dispatchers.IO) { client.spaceMessages(limit = 50) }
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

    private suspend fun pull() {
        if (!loaded || sending) return
        try {
            val r = withContext(Dispatchers.IO) { client.spaceMessages(after = cursor, limit = 50) }
            if (r.messages.isNotEmpty()) {
                merge(r.messages)
                cursor = maxOf(cursor, r.latest, r.messages.maxOf { it.seq })
                render()
            } else if (r.latest > cursor) {
                cursor = r.latest
            }
            reportRead()
        } catch (_: Exception) {
            // 网络暂时不可用:保留当前列表,下一轮轮询继续补。
        }
    }

    private fun merge(incoming: List<SpaceMessage>) {
        if (incoming.isEmpty()) return
        val map = messages.associateBy { it.seq }.toMutableMap()
        incoming.forEach { map[it.seq] = it }
        messages.clear()
        messages.addAll(map.values.sortedBy { it.seq })
    }

    private fun sendText() {
        val text = input.text?.toString()?.trim().orEmpty()
        if (text.isEmpty() || sending) return
        sending = true
        sendBtn.isEnabled = false
        lifecycleScope.launch {
            try {
                val m = withContext(Dispatchers.IO) {
                    client.spaceSend(text, clientId = UUID.randomUUID().toString())
                }
                input.setText("")
                merge(listOf(m))
                cursor = maxOf(cursor, m.seq)
                render()
                reportRead()
            } catch (e: Exception) {
                toast("发送失败：${e.message}")
            } finally {
                sending = false
                sendBtn.isEnabled = true
            }
        }
    }

    private suspend fun uploadOne(uri: Uri) {
        val prepared = try {
            prepare(uri)
        } catch (e: Exception) {
            toast("读取文件失败：${e.message}")
            return
        }
        showProgress(prepared.name, 0f)
        try {
            val att = withContext(Dispatchers.IO) {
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
            val text = input.text?.toString()?.trim().orEmpty()
            val m = withContext(Dispatchers.IO) {
                client.spaceSend(text, listOf(att.id), UUID.randomUUID().toString())
            }
            input.setText("")
            merge(listOf(m))
            cursor = maxOf(cursor, m.seq)
            render()
            reportRead()
        } catch (e: Exception) {
            toast("上传失败：${e.message}")
        } finally {
            prepared.cleanup()
            hideProgress()
        }
    }

    private class Prepared(
        val name: String,
        val size: Long,
        val mime: String,
        val open: () -> InputStream,
        val cleanup: () -> Unit,
    )

    /** SAF 的 SIZE 可能拿不到:此时先落到缓存文件,保证分块上传有明确总长度。 */
    private fun prepare(uri: Uri): Prepared {
        val name = queryName(uri)
        val mime = contentResolver.getType(uri) ?: "application/octet-stream"
        val known = querySize(uri)
        if (known != null) {
            return Prepared(name, known, mime, {
                contentResolver.openInputStream(uri) ?: throw IOException("无法读取文件")
            }, {})
        }
        val tmp = java.io.File(cacheDir, "space-${System.currentTimeMillis()}-${name.replace('/', '_')}")
        contentResolver.openInputStream(uri)?.use { input ->
            tmp.outputStream().use { out -> input.copyTo(out) }
        } ?: throw IOException("无法读取文件")
        return Prepared(name, tmp.length(), mime, { tmp.inputStream() }, { tmp.delete() })
    }

    private fun queryName(uri: Uri): String {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0 && !c.isNull(i)) {
                    val n = c.getString(i).trim()
                    if (n.isNotEmpty()) return n
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "附件"
    }

    private fun querySize(uri: Uri): Long? {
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

    // ---- 渲染 ----

    private fun render() {
        box.removeAllViews()
        if (messages.isEmpty()) {
            box.addView(
                ScreenUi.emptyState(
                    this,
                    "还没有消息",
                    "在下方输入文字，或点左侧按钮选择文件；同一账号的电脑打开对话空间即可看到。",
                ),
            )
            return
        }
        messages.forEach { box.addView(messageRow(it)) }
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    /** 是否本机发出的消息:两端同为同一账号,只能按发送端设备 ID 区分。 */
    private fun isMine(m: SpaceMessage): Boolean =
        m.deviceId.isNotBlank() && m.deviceId == Prefs.deviceId()

    private fun sourceText(m: SpaceMessage): String {
        val platform = m.platform.ifBlank { "其他" }
        return if (m.deviceName.isBlank()) platform else "$platform · ${m.deviceName}"
    }

    private fun messageRow(m: SpaceMessage): View {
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
        wrap.addView(bubble)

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
        meta.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_trash_bin)
                imageTintList = ThemeColors.csl(this@SpaceActivity, R.attr.lTextDim)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = "删除消息"
                setPadding(dp(4), dp(4), dp(4), dp(4))
                setOnClickListener { confirmDelete(m) }
            },
            LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginStart = dp(4) },
        )
        wrap.addView(meta)
        return wrap
    }

    /** 来源端标签:PC / Android / iOS + 设备名,一眼看出消息来自哪一端。 */
    private fun sourceChip(m: SpaceMessage, mine: Boolean): TextView {
        val chip = ScreenUi.text(this, sourceText(m), R.dimen.text_caption, R.attr.lTextDim).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(9).toFloat()
            val c = ThemeColors.color(this@SpaceActivity, if (mine) R.attr.lPrimary else R.attr.lSurfaceHigh)
            setColor(androidx.core.graphics.ColorUtils.setAlphaComponent(c, if (mine) 34 else 255))
            setStroke(dp(1), ThemeColors.color(this@SpaceActivity, R.attr.lOutline))
        }
        chip.background = bg
        return chip
    }

    private fun attachmentView(a: SpaceAttachment, fgAttr: Int): View {
        return if (a.mime.startsWith("image/")) {
            ImageView(this).apply {
                load(client.spaceAttachmentUrl(a.id)) {
                    crossfade(true)
                }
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
                setOnClickListener { showAttachmentActions(a) }
                addView(
                    ImageView(this@SpaceActivity).apply {
                        setImageResource(R.drawable.ic_file)
                        imageTintList = ThemeColors.csl(this@SpaceActivity, fgAttr)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        contentDescription = ""
                    },
                    LinearLayout.LayoutParams(dp(24), dp(24)),
                )
                addView(
                    ScreenUi.text(
                        this@SpaceActivity,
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
                    ImageView(this@SpaceActivity).apply {
                        setImageResource(R.drawable.ic_more)
                        imageTintList = ThemeColors.csl(this@SpaceActivity, fgAttr)
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        contentDescription = "附件操作"
                    },
                    LinearLayout.LayoutParams(dp(24), dp(24)),
                )
            }
        }
    }

    /** 本机消息用主题色气泡靠右,对端消息用中性气泡靠左,并保留一个尖角。 */
    private fun bubbleBackground(mine: Boolean): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        val r = dp(16).toFloat()
        val small = dp(5).toFloat()
        cornerRadii = if (mine) {
            floatArrayOf(r, r, r, r, small, small, r, r)
        } else {
            floatArrayOf(r, r, small, small, r, r, r, r)
        }
        if (mine) {
            setColor(ThemeColors.color(this@SpaceActivity, R.attr.lPrimary))
        } else {
            setColor(ThemeColors.color(this@SpaceActivity, R.attr.lSurfaceHigh))
            setStroke(dp(1), ThemeColors.color(this@SpaceActivity, R.attr.lOutline))
        }
    }

    // ---- 附件操作 ----

    private fun openExternally(a: SpaceAttachment) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(client.spaceAttachmentUrl(a.id))))
        } catch (_: ActivityNotFoundException) {
            toast("没有可打开该文件的应用")
        }
    }

    private fun showAttachmentActions(a: SpaceAttachment) {
        Sheet(this, a.name, fmtSize(a.size))
            .row(R.drawable.ic_download, "下载到手机") {
                Downloads.enqueue(this, client.spaceAttachmentUrl(a.id, true), a.name, "LinNasPro/对话空间")
                toast("已加入下载列表")
            }
            .row(R.drawable.ic_library, "保存到存储库") { pickLibrary(a) }
            .tonal("取消") {}
            .show()
    }

    private fun pickLibrary(a: SpaceAttachment) {
        lifecycleScope.launch {
            val libs = withContext(Dispatchers.IO) { client.libs() }.filter { !it.readOnly }
            if (libs.isEmpty()) {
                toast("没有可写入的存储库")
                return@launch
            }
            val sheet = Sheet(this@SpaceActivity, "保存到存储库", a.name)
            libs.forEach { lib ->
                sheet.row(R.drawable.ic_library, lib.name, lib.path) {
                    browseDir("/" + lib.id, a)
                }
            }
            sheet.tonal("取消") {}
            sheet.show()
        }
    }

    private fun browseDir(vpath: String, a: SpaceAttachment) {
        lifecycleScope.launch {
            val r = try {
                withContext(Dispatchers.IO) { client.ls(vpath) }
            } catch (e: Exception) {
                toast("读取目录失败：${e.message}")
                return@launch
            }
            val sheet = Sheet(this@SpaceActivity, "选择保存目录", vpath)
            sheet.row(R.drawable.ic_folder_add, "保存到当前目录") { doSave(a, vpath) }
            r.entries.filter { it.isDir }.forEach { e ->
                val child = if (vpath.endsWith("/")) vpath + e.name else "$vpath/${e.name}"
                sheet.row(R.drawable.ic_folder, e.name) { browseDir(child, a) }
            }
            if (vpath.count { it == '/' } > 1) {
                val parent = vpath.substringBeforeLast('/')
                sheet.row(R.drawable.ic_back, "返回上级") { browseDir(parent.ifBlank { "/" }, a) }
            }
            sheet.tonal("取消") {}
            sheet.show()
        }
    }

    private fun doSave(a: SpaceAttachment, vpath: String) {
        lifecycleScope.launch {
            try {
                val name = withContext(Dispatchers.IO) { client.spaceSaveAttachment(a.id, vpath) }
                toast("已保存为 $name")
            } catch (e: Exception) {
                toast("保存失败：${e.message}")
            }
        }
    }

    private fun showManage() {
        lifecycleScope.launch {
            try {
                val status = withContext(Dispatchers.IO) { client.spaceStatus() }
                val retention = if (status.retentionDays > 0) "${status.retentionDays} 天" else "不自动删除"
                val summary = "${status.messageCount} 条消息\n" +
                    "附件 ${fmtSize(status.attachmentBytes)} / ${fmtSize(status.quotaBytes)}\n" +
                    "单文件上限 ${fmtSize(status.maxFileBytes)} · 保留期 $retention"
                val sheet = Sheet(this@SpaceActivity, "对话空间管理", summary)
                if (ServerConfig.sessionRole != "viewer") {
                    sheet.danger("清空当前账号对话") { confirmCleanup() }
                }
                sheet.tonal("关闭") {}.show()
            } catch (e: Exception) {
                toast("读取空间占用失败：${e.message}")
            }
        }
    }

    private fun confirmCleanup() {
        Sheet(this, "永久清空对话？", "当前账号的全部消息和附件都会删除，不进入回收站，其他账号不受影响。")
            .danger("永久删除") {
                lifecycleScope.launch {
                    sending = true
                    try {
                        val result = withContext(Dispatchers.IO) { client.spaceCleanup(true) }
                        messages.clear()
                        cursor = 0L
                        reportedSeq = 0L
                        loaded = true
                        render()
                        toast("已删除 ${result.deletedMessages} 条消息，释放 ${fmtSize(result.freedBytes)}")
                    } catch (e: Exception) {
                        toast("清理失败：${e.message}")
                    } finally {
                        sending = false
                    }
                }
            }
            .tonal("取消") {}
            .show()
    }

    private fun confirmDelete(m: SpaceMessage) {
        Sheet(this, "删除这条消息？", "附件会一并删除，其他设备也会同步消失。")
            .danger("删除") {
                lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) { client.spaceDelete(m.seq) }
                        messages.removeAll { it.seq == m.seq }
                        render()
                    } catch (e: Exception) {
                        toast("删除失败：${e.message}")
                    }
                }
            }
            .tonal("取消") {}
            .show()
    }

    // ---- 小工具 ----

    private fun showProgress(name: String, ratio: Float) {
        progressRow.visibility = View.VISIBLE
        progressText.text = "正在上传 $name"
        progressBar.progress = (ratio.coerceIn(0f, 1f) * 1000).toInt()
    }

    private fun hideProgress() {
        progressRow.visibility = View.GONE
        progressBar.progress = 0
        progressText.text = ""
    }

    private fun fmtSize(n: Long): String {
        if (n < 1024) return "$n B"
        val kb = n / 1024.0
        if (kb < 1024) return String.format(Locale.getDefault(), "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.getDefault(), "%.1f MB", mb)
        return String.format(Locale.getDefault(), "%.2f GB", mb / 1024.0)
    }

    private fun fmtTime(sec: Long): String =
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(sec * 1000))

    private fun dp(v: Int): Int = ScreenUi.dp(this, v)

    private fun toast(msg: String) {
        android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()
    }
}
