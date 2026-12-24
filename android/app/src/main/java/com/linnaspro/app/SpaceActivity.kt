// media3 的 @UnstableApi 是 Java 的 @RequiresOptIn:编译期由下面的 @file:OptIn 约束,
// 而 lint 的 UnsafeOptInUsageError 只认 Java 注解,故在同一文件显式抑制,避免 50 条假错误。
@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")

package com.linnaspro.app

import androidx.compose.runtime.mutableLongStateOf

import androidx.compose.runtime.mutableFloatStateOf

import androidx.compose.runtime.mutableIntStateOf

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.space.SpaceNotifyPermission
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.sheet.SheetHost
import com.linnaspro.app.ui.space.SpaceArchive
import com.linnaspro.app.ui.space.SpaceConversation
import com.linnaspro.app.ui.space.SpaceHomeTab
import com.linnaspro.app.ui.space.SpacePeer
import com.linnaspro.app.ui.space.SpaceScreen
import com.linnaspro.app.ui.space.SpaceScreenRoute
import com.linnaspro.app.ui.space.SpaceSearchFilter
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.InputStream

/**
 * 对话空间:同一账号的 Web 与 Android 之间的私人收件箱。
 *
 * 整页 Jetpack Compose:[SpaceScreen] 承载全部 UI(顶栏/消息列表/输入区/各类条),
 * 本类只持有状态与数据链路。打开时拉最近 50 条,随后用 SSE(/api/space/events)实时
 * 补齐,断线时回退到 10 秒前台轮询。支持关键词搜索、引用回复、失败重试;附件走
 * 分块上传,图片可预览,视频/音频交给 [PlayerActivity] 站内播放。
 *
 * 纯逻辑在扩展文件:SpaceMessageList / SpaceComposeSend / SpaceSelectSearch /
 * SpaceAttachmentOps / SpaceConversationFlows / SpaceFiles。
 */
class SpaceActivity : AppCompatActivity() {

    companion object {
        fun start(ctx: Context) {
            ctx.startActivity(Intent(ctx, SpaceActivity::class.java))
        }
    }

    internal val client = LinNasProClient()

    // ---- 数据(Compose 状态驱动,UI 随状态自动重组) ----
    internal var messages by mutableStateOf<List<SpaceMessage>>(emptyList())
    internal var pending by mutableStateOf<List<PendingSend>>(emptyList())
    internal var cursor = 0L
    internal var loaded = false
    internal var syncJob: Job? = null
    internal var sse: SpaceEventStream? = null
    @Volatile internal var sseActive = false
    @Volatile internal var sseGeneration = 0
    internal var pulling = false
    internal var sending by mutableStateOf(false)
    internal var reportedSeq = 0L

    // ---- 会话(多会话) ----
    /** 当前会话 id:自会话为 "" 或 "self:<owner>"，单聊/群聊为对应 id。 */
    internal var activeConv = ""
    internal var convKind = SpaceConversation.SELF
    internal var convTitleText by mutableStateOf("")
    internal var conversations by mutableStateOf<List<SpaceConversation>>(emptyList())

    // ---- 原型对齐:首页 / 聊天页 ----
    /** 默认进入三 Tab 会话首页,点会话卡片才进入聊天页。 */
    internal var route by mutableStateOf(SpaceScreenRoute.HOME)
    internal var homeTab by mutableStateOf(SpaceHomeTab.SESSIONS)
    /** 会话列表筛选词（与 Web 对齐：按标题 / 成员名 / 最近消息摘要匹配）。 */
    internal var sessionFilter by mutableStateOf("")

    // ---- 聊天页交互态 ----
    internal var searchFilter by mutableStateOf(SpaceSearchFilter.ALL)
    internal var currentMatchIndex by mutableIntStateOf(0)
    internal var burnMode by mutableStateOf(false)
    internal var showSystemMessages by mutableStateOf(true)
    /** 发送中的本地气泡文案;成功/失败后清空,列表据此展示「发送中」。 */
    internal var sendingPreview by mutableStateOf("")
    /** 本机发出的阅后即焚消息(服务端不持久化该语义,仅本次进入有效)。 */
    internal val burnSeqs = mutableSetOf<Long>()

    // ---- 全历史收藏 / 本地归档 / 成员与落盘 ----
    internal var starredMessages by mutableStateOf<List<SpaceMessage>>(emptyList())
    /** 当前收藏列表对应的会话 id:跳转原消息时以它为准,避免列表与会话切换竞态导致跳错/报错。 */
    internal var starredConv = ""
    /** 收藏是否已成功加载过 / 是否加载中 / 最近一次错误（收藏 Tab 据此展示错误与重试）。 */
    internal var starredLoaded by mutableStateOf(false)
    internal var starredLoading by mutableStateOf(false)
    internal var starredError by mutableStateOf("")
    internal var archives by mutableStateOf<List<SpaceArchive>>(emptyList())
    internal var peers by mutableStateOf<List<SpacePeer>>(emptyList())
    internal var dropDir by mutableStateOf("")

    // ---- 搜索 ----
    internal var searchJob: Job? = null
    internal var searchMode by mutableStateOf(false)
    internal var searchQuery by mutableStateOf("")
    internal var searchResults by mutableStateOf<List<SpaceMessage>>(emptyList())
    internal var searchInput by mutableStateOf("")

    // ---- 引用回复 ----
    internal var replyTarget by mutableStateOf<SpaceMessage?>(null)

    // ---- 多选复制 ----
    internal var selecting by mutableStateOf(false)
    internal var selectedSeqs by mutableStateOf<Set<Long>>(emptySet())

    // ---- 输入区 ----
    internal var inputText by mutableStateOf("")

    /** 输入框焦点入口:回复/进入页面时自动唤起键盘。由 SpaceComposer 注入。 */
    internal var composerFocus: FocusRequester? = null

    // ---- 上传进度(空名 = 隐藏;uploadLabel 非空时优先显示,用于批量下载) ----
    internal var uploadName by mutableStateOf("")
    internal var uploadRatio by mutableFloatStateOf(0f)
    internal var uploadLabel by mutableStateOf("")

    // ---- 文件聚合面板 ----
    internal var filesOpen by mutableStateOf(false)

    /** 消息列表滚动状态:revealMessage / 自动滚底都经它驱动。 */
    internal val listState = LazyListState()
    /** 从收藏/搜索结果待定位的消息 seq:由消息列表在真实行集合上消费,避免与自动滚底竞态。 */
    internal var pendingRevealSeq by mutableLongStateOf(0L)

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

    internal class Prepared(
        val name: String,
        val size: Long,
        val mime: String,
        val open: () -> InputStream,
        val cleanup: () -> Unit,
    )

    internal val pickFiles =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
            if (uris.isEmpty()) return@registerForActivityResult
            lifecycleScope.launch {
                for (uri in uris) uploadOne(uri)
            }
        }

    /** 系统照片选择器多选图片(Android 13+ 无需全库权限,旧版自动退化文档选择器)。 */
    internal val pickVisual =
        registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(100)) { uris ->
            if (uris.isEmpty()) return@registerForActivityResult
            lifecycleScope.launch {
                for (uri in uris) uploadOne(uri)
            }
        }

    /**
     * 是否本机发出的消息:两端同为同一账号,只能按发送端设备 ID 区分。
     *
     * 除原始设备 ID 外还认两种形态:
     * - 服务端「设备管理」注册表的哈希 ID(sha256("did:"+设备 ID) 前 6 字节),
     *   老版本/其他入口上报的可能就是这个;
     * - 本会话内本机刚发出的 seq —— 即使请求头缺失、服务端回填的 ID 对不上,
     *   自己刚打的字也一定靠右,不会跑到左边。
     */
    /** 本会话内本机成功发出的消息 seq,用于在设备 ID 对不上时仍把气泡放在右侧。 */
    internal val sentSeqs = mutableSetOf<Long>()

    /** Compose 弹层宿主(A-20 第七批:本页 7 处 View 弹层已全部迁移)。 */
    internal val sheets = SheetHost(this)

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        Prefs.init(applicationContext)
        // Android 13+:进入对话空间时按需申请通知权限,供后台新消息提醒使用。
        SpaceNotifyPermission.requestIfNeeded(this)
        setContent {
            LinNasTheme {
                SpaceScreen(this@SpaceActivity)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        syncJob = lifecycleScope.launch {
            // 原型对齐:进入先落在三 Tab 会话首页,只刷新列表/成员/落盘信息,不自动进聊天。
            refreshHomeData()
            // SSE 正常时只靠推送;首页时只刷新会话列表,聊天页断线后 10 秒兜底补齐。
            while (isActive) {
                delay(10_000)
                refreshHomeData(silent = true)
                if (route == SpaceScreenRoute.CHAT && !sseActive) pull()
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

    internal fun toast(msg: String) {
        Snack.show(msg)
    }
}