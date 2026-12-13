// media3 的 @UnstableApi 是 Java 的 @RequiresOptIn:编译期由下面的 @file:OptIn 约束,
// 而 lint 的 UnsafeOptInUsageError 只认 Java 注解,故在同一文件显式抑制,避免 50 条假错误。
@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")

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

/**
 * 对话空间:同一账号的 Web 与 Android 之间的私人收件箱。
 *
 * 纯代码生成视图,复用 [ScreenUi] / [Sheet] 的视觉体系;打开时拉最近 50 条,
 * 随后用 SSE(/api/space/events)实时补齐,断线时回退到 10 秒前台轮询。
 * 支持关键词搜索、引用回复、失败重试;附件走分块上传,图片可预览,
 * 视频/音频交给 [PlayerActivity] 站内播放。
 */
class SpaceActivity : AppCompatActivity() {

    companion object {
        fun start(ctx: Context) {
            ctx.startActivity(Intent(ctx, SpaceActivity::class.java))
        }
    }

    internal val client = LinNasProClient()
    internal val messages = mutableListOf<SpaceMessage>()
    internal val pending = mutableListOf<PendingSend>()
    internal val rowViews = mutableMapOf<Long, View>()
    internal var cursor = 0L
    internal var loaded = false
    internal var syncJob: Job? = null
    internal var sse: SpaceEventStream? = null
    @Volatile internal var sseActive = false
    @Volatile internal var sseGeneration = 0
    internal var pulling = false
    internal var sending = false
    internal var reportedSeq = 0L

    // ---- 会话(多会话) ----
    /** 当前会话 id:自会话为 "" 或 "self:<owner>"，单聊/群聊为对应 id。 */
    internal var activeConv = ""
    internal var convKind = SpaceConversation.SELF
    internal var convTitleText = ""
    internal val conversations = mutableListOf<SpaceConversation>()
    internal lateinit var titleView: TextView

    // ---- 搜索 ----
    internal var searchJob: Job? = null
    internal var searchMode = false
    internal var searchQuery = ""
    internal val searchResults = mutableListOf<SpaceMessage>()
    internal lateinit var searchBar: LinearLayout
    internal lateinit var searchInput: EditText

    // ---- 引用回复 ----
    internal var replyTarget: SpaceMessage? = null
    internal lateinit var replyBar: LinearLayout
    internal lateinit var replyLabel: TextView

    // ---- 多选复制 ----
    internal var selecting = false
    internal val selectedSeqs = linkedSetOf<Long>()
    internal lateinit var selectBar: LinearLayout
    internal lateinit var selectLabel: TextView

    internal lateinit var scroll: ScrollView
    internal lateinit var box: LinearLayout
    internal lateinit var input: EditText
    internal lateinit var sendBtn: Button
    internal lateinit var progressRow: LinearLayout
    internal lateinit var progressBar: ProgressBar
    internal lateinit var progressText: TextView

    /** 发送失败待重试:复用同一 clientId,服务端按 clientId 幂等。 */
    internal class PendingSend(
        val text: String,
        val clientId: String,
        val replyTo: Long,
        val replyPreview: String,
        var attachment: SpaceAttachment? = null,
        val sourceUri: Uri? = null,
        val mime: String = "",
        val name: String = "",
    )

    internal val pickFiles =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isEmpty()) return@registerForActivityResult
            lifecycleScope.launch {
                for (uri in uris) uploadOne(uri)
            }
        }

    /** 供扩展文件探测 lateinit 视图是否已装配（外部不能直接 ::prop.isInitialized）。 */
    internal fun selBarReady() = this::selectBar.isInitialized
    internal fun boxReady() = this::box.isInitialized

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        Prefs.init(applicationContext)
        // Android 13+:进入对话空间时按需申请通知权限,供后台新消息提醒使用。
        SpaceNotifyPermission.requestIfNeeded(this)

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
        titleView = ScreenUi.text(this, "对话空间", R.dimen.text_lg, R.attr.lText, bold = true, maxLines = 1, ellipsize = true).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
            setOnClickListener { openConversationSheet() }
        }
        bar.addView(
            titleView,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        bar.addView(
            ScreenUi.headerTextButton(this, getString(R.string.space_files_open)) { openFiles() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        bar.addView(
            ScreenUi.headerTextButton(this, "搜索") { openSearch() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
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

        // ---- 搜索条(默认隐藏) ----
        searchBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(12), dp(4), dp(12), dp(4))
        }
        searchInput = EditText(this).apply {
            hint = getString(R.string.ui_search_messages_or_attachment_names)
            setSingleLine(true)
            setHintTextColor(ThemeColors.color(this@SpaceActivity, R.attr.lTextDim))
            setTextColor(ThemeColors.color(this@SpaceActivity, R.attr.lText))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ScreenUi.sp(this@SpaceActivity, R.dimen.text_sm))
            setBackgroundResource(R.drawable.bg_sheet_input)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) = scheduleSearch()
        })
        searchBar.addView(
            searchInput,
            LinearLayout.LayoutParams(0, dp(40), 1f),
        )
        searchBar.addView(
            ScreenUi.headerTextButton(this, "取消") { closeSearch() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        root.addView(searchBar)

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

        // ---- 多选操作条(默认隐藏) ----
        selectBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setBackgroundColor(ThemeColors.color(this@SpaceActivity, R.attr.lSurfaceHigh))
            setPadding(dp(16), dp(6), dp(8), dp(6))
        }
        selectLabel = ScreenUi.text(this, "", R.dimen.text_caption, R.attr.lTextDim)
        selectBar.addView(
            selectLabel,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        selectBar.addView(ScreenUi.headerTextButton(this, getString(R.string.space_bulk_download)) { bulkDownloadSelected() })
        selectBar.addView(ScreenUi.headerTextButton(this, getString(R.string.space_bulk_forward)) { forwardSelected() })
        selectBar.addView(ScreenUi.headerTextButton(this, getString(R.string.space_bulk_delete)) { deleteSelected() })
        selectBar.addView(ScreenUi.headerTextButton(this, "复制") { copySelected() })
        selectBar.addView(ScreenUi.headerTextButton(this, "取消") { exitSelect() })
        root.addView(selectBar)

        // ---- 引用条(默认隐藏) ----
        replyBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setBackgroundColor(ThemeColors.color(this@SpaceActivity, R.attr.lSurfaceHigh))
            setPadding(dp(16), dp(6), dp(8), dp(6))
        }
        replyLabel = ScreenUi.text(this, "", R.dimen.text_caption, R.attr.lTextDim, maxLines = 1, ellipsize = true)
        replyBar.addView(
            replyLabel,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        replyBar.addView(
            ScreenUi.headerTextButton(this, "取消") { clearReply() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        root.addView(replyBar)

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
                contentDescription = getString(R.string.ui_send_file)
                setPadding(dp(8), dp(8), dp(8), dp(8))
                background = ScreenUi.borderlessBackground(this@SpaceActivity)
                setOnClickListener { pickFiles.launch(arrayOf("*/*")) }
            },
            LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(8) },
        )
        input = EditText(this).apply {
            hint = getString(R.string.ui_type_a_message)
            setHintTextColor(ThemeColors.color(this@SpaceActivity, R.attr.lTextDim))
            setTextColor(ThemeColors.color(this@SpaceActivity, R.attr.lText))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, ScreenUi.sp(this@SpaceActivity, R.dimen.text_sm))
            setBackgroundResource(R.drawable.bg_space_input)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            maxLines = 4
            minLines = 1
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            onFocusChangeListener = android.view.View.OnFocusChangeListener { _, hasFocus ->
                val stroke = if (hasFocus) {
                    ThemeColors.color(this@SpaceActivity, R.attr.lPrimary)
                } else {
                    getColor(R.color.space_input_stroke)
                }
                (background as? GradientDrawable)?.setStroke(dp(1), stroke)
            }
        }
        composer.addView(
            input,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        sendBtn = Button(this).apply {
            text = getString(R.string.ui_send)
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
        syncJob = lifecycleScope.launch {
            loadLatest()
            startSse()
            // SSE 正常时只靠推送;断线后此循环以 10 秒间隔兜底补齐。
            while (isActive) {
                delay(10_000)
                if (!sseActive) pull()
            }
        }
    }

    override fun onStop() {
        closeRealtime()
        syncJob?.cancel()
        syncJob = null
        searchJob?.cancel()
        searchJob = null
        super.onStop()
    }

    override fun onDestroy() {
        closeRealtime()
        super.onDestroy()
    }



    // ---- 数据 ----








    internal class Prepared(
        val name: String,
        val size: Long,
        val mime: String,
        val open: () -> InputStream,
        val cleanup: () -> Unit,
    )




    // ---- 渲染 ----














    /**
     * 是否本机发出的消息:两端同为同一账号,只能按发送端设备 ID 区分。
     *
     * 除原始设备 ID 外还认两种形态:
     * - 服务端「设备管理」注册表的哈希 ID(sha256("did:"+设备 ID) 前 6 字节),
     *   老版本/其他入口上报的可能就是这个;
     * - 本次会话里本机刚发出的 seq —— 即使请求头缺失、服务端回填的 ID 对不上,
     *   自己刚打的字也一定靠右,不会跑到左边。
     */
    /** 本会话内本机成功发出的消息 seq,用于在设备 ID 对不上时仍把气泡放在右侧。 */
    internal val sentSeqs = mutableSetOf<Long>()






    /** Compose 弹层宿主(A-20 第七批:本页 7 处 View 弹层已全部迁移)。 */
    internal val sheets = SheetHost(this)



    // ---- 多选复制 ----







    // ---- 搜索 ----










    // ---- 附件操作 ----







    // ---- 小工具 ----




    internal fun toast(msg: String) {
        Snack.show(msg)
    }
}
