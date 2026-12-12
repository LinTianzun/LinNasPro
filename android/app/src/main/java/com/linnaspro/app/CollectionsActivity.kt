// media3 的 @UnstableApi 是 Java 的 @RequiresOptIn:编译期由下面的 @file:OptIn 约束,
// 而 lint 的 UnsafeOptInUsageError 只认 Java 注解,故在同一文件显式抑制,避免 50 条假错误。
@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")

package com.linnaspro.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.collections.CollectionDetailScreen
import com.linnaspro.app.ui.collections.CollectionsHeader
import com.linnaspro.app.ui.collections.CollectionsListScreen
import com.linnaspro.app.ui.collections.EntryRef
import com.linnaspro.app.ui.collections.entryOrderForMediaOrder

import android.content.Context
import com.linnaspro.app.ui.loadThumb
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.InputSheet
import com.linnaspro.app.ui.sheet.InputSheetState
import com.linnaspro.app.ui.sheet.ListSheet
import com.linnaspro.app.ui.sheet.ListSheetRow
import com.linnaspro.app.ui.sheet.ListSheetState
import com.linnaspro.app.ui.sheet.SheetHost
import coil.load
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * M27 合集页:按账号保存的「媒体收藏集」列表与详情。
 *
 * - 无 EXTRA_ID:合集列表(卡片网格,长按可重命名/删除,右上「新建」)。
 * - 有 EXTRA_ID:合集详情(类型切换 视频/图片/音乐 + 播放全部 + 媒体网格 + 管理条目)。
 *
 * 数据走服务端 /api/collections,按账号隔离、多设备同步;合集解析媒体时绕过
 * MediaHide(合集是显式选择)。
 */
class CollectionsActivity : AppCompatActivity() {

    private val client = LinNasProClient()

    /** null = 列表模式;非空 = 该合集详情。 */
    private var currentId: String? = null
    private var currentType = "video"
    private var collections: List<Collection> = emptyList()
    private var mediaList: List<Entry> = emptyList()
    private var currentCollection: Collection? = null
    private val sheets = SheetHost(this)

    /** 页面状态：Compose 只读这里，Activity 负责改。 */
    private data class UiState(
        val title: String = "",
        val action: String = "",
        val loading: Boolean = false,
        val collections: List<Collection> = emptyList(),
        val media: List<Entry> = emptyList(),
        val type: String = "video",
    )

    private val ui = mutableStateOf(UiState())

    companion object {
        const val EXTRA_ID = "collection_id"
        fun start(ctx: Context, id: String? = null) {
            ctx.startActivity(Intent(ctx, CollectionsActivity::class.java).apply {
                if (!id.isNullOrBlank()) putExtra(EXTRA_ID, id)
            })
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        Prefs.init(applicationContext)
        currentId = intent.getStringExtra(EXTRA_ID)?.takeIf { it.isNotBlank() }
        buildRoot()
        if (currentId != null) loadDetail() else loadList()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(msg: String) = Snack.show(msg)

    private fun buildRoot() {
        val view = ComposeView(this).apply {
            setContent {
                LinNasTheme {
                    val st = ui.value
                    val c = LocalLinNasColors.current
                    Column(Modifier.fillMaxSize().background(c.ink)) {
                        CollectionsHeader(
                            title = st.title,
                            actionLabel = st.action,
                            onBack = { onBackPressedDispatcher.onBackPressed() },
                            onAction = { onHeaderAction() },
                        )
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .height(1.dp)
                                .background(c.outline.copy(alpha = 0.5f)),
                        )
                        if (currentId == null) {
                            CollectionsListScreen(
                                collections = st.collections,
                                loading = st.loading,
                                updatedLabel = { fmtTs(it) },
                                thumbUrl = { client.thumbUrl(it) },
                                onOpen = { openDetail(it.id) },
                                onLongPress = { showCollectionActions(it) },
                            )
                        } else {
                            CollectionDetailScreen(
                                media = st.media,
                                currentType = st.type,
                                loading = st.loading,
                                typeLabel = { typeLabel(it) },
                                thumbUrl = { client.thumbUrl(it) },
                                onTypeChange = { k -> currentType = k; loadDetail() },
                                onPlayAll = { playAll() },
                                onOpen = { openEntry(it) },
                                onReorder = { order -> reorderMedia(order) },
                            )
                        }
                    }
                }
            }
        }
        setContentView(view)

        onBackPressedDispatcher.addCallback(this, object : androidx.activity.OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentId != null) {
                    currentId = null
                    loadList()
                } else {
                    finish()
                }
            }
        })
    }

    private fun onHeaderAction() {
        if (currentId == null) showCreateSheet() else showManageEntries()
    }

    // ---------- 列表 ----------

    private fun loadList() {
        ui.value = ui.value.copy(title = getString(R.string.ui_collections_title), action = getString(R.string.action_new), loading = true)
        lifecycleScope.launch {
            val cols = withContext(Dispatchers.IO) {
                runCatching { client.collectionsList() }.getOrDefault(emptyList())
            }
            withContext(Dispatchers.Main) {
                collections = cols
                ui.value = ui.value.copy(loading = false, collections = cols)
            }
        }
    }

    private fun openDetail(id: String) {
        currentId = id
        loadDetail()
    }

    private fun showCollectionActions(c: Collection) {
        sheets.show {
            ActionSheet(
                state = ActionSheetState(
                    title = c.name,
                    subtitle = "${c.entries.size} 项",
                    items = listOf(
                        ActionItem("重命名", iconRes = R.drawable.ic_folder_add) { showRenameSheet(c) },
                        ActionItem(
                            getString(R.string.ui_delete_collection),
                            destructive = true,
                            iconRes = R.drawable.ic_trash_bin,
                        ) { confirmDelete(c) },
                        ActionItem("取消") { sheets.dismiss() },
                    ),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun showCreateSheet() {
        sheets.show {
            InputSheet(
                state = InputSheetState(
                    title = getString(R.string.ui_new_collection),
                    hint = getString(R.string.ui_collection_name),
                    emptyError = "请输入名称",
                    confirmLabel = "创建",
                    cancelLabel = "取消",
                    onConfirm = { name -> doCreate(name) },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun doCreate(name: String) {
        sheets.dismiss()
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { client.collectionCreate(name) }.getOrNull() }
            withContext(Dispatchers.Main) {
                if (ok != null) { toast("已创建「$name」"); loadList() } else toast(getString(R.string.ui_creation_failed))
            }
        }
    }

    private fun showRenameSheet(c: Collection) {
        sheets.show {
            InputSheet(
                state = InputSheetState(
                    title = getString(R.string.ui_rename_collection),
                    subtitle = c.name,
                    hint = getString(R.string.ui_collection_name),
                    initial = c.name,
                    emptyError = "请输入名称",
                    confirmLabel = "保存",
                    cancelLabel = "取消",
                    onConfirm = { name -> doRename(name, c) },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun doRename(name: String, c: Collection) {
        sheets.dismiss()
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { client.collectionRename(c.id, name) }.isSuccess
            }
            withContext(Dispatchers.Main) {
                toast(if (ok) getString(R.string.ui_renamed) else getString(R.string.ui_rename_failed))
                loadList()
            }
        }
    }

    private fun confirmDelete(c: Collection) {
        sheets.show {
            ConfirmSheet(
                state = ConfirmSheetState(
                    title = "删除「${c.name}」?",
                    subtitle = getString(R.string.ui_only_the_collection_itself_is),
                    confirmLabel = "删除",
                    cancelLabel = "取消",
                    destructive = true,
                    onConfirm = {
                        lifecycleScope.launch {
                            val ok = withContext(Dispatchers.IO) { runCatching { client.collectionDelete(c.id) }.isSuccess }
                            withContext(Dispatchers.Main) {
                                toast(if (ok) "已删除" else getString(R.string.ui_delete_failed))
                                loadList()
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    // ---------- 详情 ----------

    private fun loadDetail() {
        val id = currentId ?: return
        ui.value = ui.value.copy(action = getString(R.string.ui_manage), loading = true, type = currentType)
        lifecycleScope.launch {
            val cols = withContext(Dispatchers.IO) { runCatching { client.collectionsList() }.getOrDefault(emptyList()) }
            val col = cols.firstOrNull { it.id == id }
            val media = if (col != null) withContext(Dispatchers.IO) {
                runCatching { client.collectionMedia(id, currentType, 0, 500, order = "entry") }.getOrDefault(emptyList())
            } else emptyList()
            withContext(Dispatchers.Main) {
                if (col == null) { toast(getString(R.string.ui_collection_not_found)); currentId = null; loadList(); return@withContext }
                currentCollection = col
                mediaList = media
                ui.value = UiState(
                    title = col.name,
                    action = getString(R.string.ui_manage),
                    loading = false,
                    collections = collections,
                    media = media,
                    type = currentType,
                )
            }
        }
    }

    /**
     * 拖拽松手后的顺序落库:先乐观更新本地,再调 reorder 接口;失败回滚并提示。
     * [newMediaOrder] 是当前类型下媒体条目的新顺序(vpath)。
     */
    private fun reorderMedia(newMediaOrder: List<String>) {
        val col = currentCollection ?: return
        val id = currentId ?: return
        val previous = mediaList
        val byVpath = previous.associateBy { it.vpath ?: it.name }
        val optimistic = newMediaOrder.mapNotNull { byVpath[it] }
        if (optimistic.size != previous.size || optimistic.isEmpty()) return
        val entryOrder = entryOrderForMediaOrder(
            col.entries.map { EntryRef(it.vpath, it.isDir) },
            newMediaOrder,
        )
        mediaList = optimistic
        ui.value = ui.value.copy(media = optimistic)
        lifecycleScope.launch {
            val updated = withContext(Dispatchers.IO) {
                runCatching { client.collectionReorder(id, entryOrder) }.getOrNull()
            }
            withContext(Dispatchers.Main) {
                if (updated == null) {
                    mediaList = previous
                    ui.value = ui.value.copy(media = previous)
                    toast(getString(R.string.ui_reorder_failed))
                } else {
                    currentCollection = updated
                }
            }
        }
    }

    private fun showManageEntries() {
        val col = currentCollection ?: return
        sheets.show {
            ListSheet(
                state = ListSheetState(
                    title = "${col.name} · 条目",
                    subtitle = "${col.entries.size} 项",
                    rows = col.entries.map { e ->
                        ListSheetRow(
                            title = e.name,
                            subtitle = if (e.isDir) "文件夹" else "文件",
                            iconRes = if (e.isDir) R.drawable.ic_folder else R.drawable.ic_file,
                            onClick = { removeEntry(col, e) },
                        )
                    },
                    emptyText = getString(R.string.ui_the_collection_is_empty_in),
                    closeLabel = getString(R.string.ui_done),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun removeEntry(col: Collection, e: CollectionEntry) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching { client.collectionRemoveEntries(col.id, listOf(e.vpath)) }.isSuccess
            }
            if (!ok) {
                toast(getString(R.string.ui_remove_failed))
                return@launch
            }
            toast("已移除「${e.name}」")
            loadDetail()
            // 连续移除:重新拉一次合集,用最新条目把面板接着打开
            val cols = withContext(Dispatchers.IO) { runCatching { client.collectionsList() }.getOrDefault(emptyList()) }
            val fresh = cols.firstOrNull { it.id == col.id }
            if (fresh != null) {
                currentCollection = fresh
                showManageEntries()
            }
        }
    }

    // ---------- 播放 ----------

    private fun openEntry(e: Entry) {
        val vp = e.vpath ?: return
        val ext = e.name.substringAfterLast('.', "").lowercase()
        val transcode = setOf("avi", "rmvb", "rm", "flv", "wmv", "mpg", "mpeg", "vob", "asf", "ogv")
        val (pl, idx) = buildPlaylist(vp)
        when {
            ext in transcode -> startPlayer(client.streamUrl(vp), e.name, vp, null, pl, idx)
            ext in FileKinds.IMAGE -> {
                val imgs = mediaList.filter {
                    !it.isDir && it.name.substringAfterLast('.', "").lowercase() in FileKinds.IMAGE
                }.ifEmpty { listOf(e) }
                val vpaths = ArrayList<String>()
                val names = ArrayList<String>()
                val urls = ArrayList<String>()
                var start = 0
                imgs.forEachIndexed { i, en ->
                    val ivp = en.vpath ?: ""
                    vpaths.add(ivp); names.add(en.name); urls.add(client.rawUrl(ivp))
                    if (ivp == vp) start = i
                }
                ImageActivity.start(this, vpaths, names, urls, start)
            }
            else -> lifecycleScope.launch {
                val local = withContext(Dispatchers.IO) {
                    OfflineStore.localFile(this@CollectionsActivity, vp, touch = true)
                }
                val sub = withContext(Dispatchers.IO) { findSubtitle(vp) }
                val url = local?.let { "file://" + it.absolutePath } ?: client.rawUrl(vp)
                startPlayer(url, e.name, vp, sub, pl, idx)
            }
        }
    }

    private fun findSubtitle(vpath: String): String? {
        val tracks = try { client.subtitles(vpath) } catch (_: Exception) { return null }
        if (tracks.isEmpty()) return null
        val pick = tracks.firstOrNull { it.lang.startsWith("zh") } ?: tracks.first()
        return client.absoluteUrl(pick.url)
    }

    private fun playAll() {
        val first = mediaList.firstOrNull { e ->
            val x = e.name.substringAfterLast('.', "").lowercase()
            x in FileKinds.VIDEO || x in FileKinds.AUDIO
        }
        if (first == null) { toast(getString(R.string.ui_no_playable_files_of_the)); return }
        openEntry(first)
    }

    private fun buildPlaylist(currentVp: String): Pair<String, Int> {
        val playable = mediaList.filter { e ->
            val x = e.name.substringAfterLast('.', "").lowercase()
            x in FileKinds.VIDEO || x in FileKinds.AUDIO
        }
        val vps = playable.map { it.vpath ?: "" }
        val idx = vps.indexOf(currentVp)
        if (idx < 0 || playable.size < 2) return "[]" to -1
        val arr = StringBuilder("[")
        for (i in playable.indices) {
            if (i > 0) arr.append(',')
            arr.append("{\"name\":\"").append(jsonEscape(playable[i].name))
                .append("\",\"vpath\":\"").append(jsonEscape(vps[i])).append("\"}")
        }
        arr.append(']')
        return arr.toString() to idx
    }

    private fun jsonEscape(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")

    private fun startPlayer(url: String, title: String, vpath: String, subtitle: String?,
                            playlist: String, playIndex: Int) {
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            // 已有播放页(例如正在画中画)时复用同一个实例:清掉其上方的页面并走 onNewIntent,
            // 否则 singleTop 会新建第二个播放器,旧的小窗会一直挂着。
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra(PlayerActivity.EXTRA_URL, url)
            putExtra(PlayerActivity.EXTRA_TITLE, title)
            putExtra(PlayerActivity.EXTRA_VPATH, vpath)
            subtitle?.let { putExtra(PlayerActivity.EXTRA_SUB, it) }
            putExtra(PlayerActivity.EXTRA_PLAYLIST, playlist)
            putExtra(PlayerActivity.EXTRA_PLAY_INDEX, playIndex)
        })
    }

    // ---------- 杂项 ----------

    private fun typeLabel(t: String): String = getString(
        when (t) {
            "image" -> R.string.kind_image
            "audio" -> R.string.kind_audio
            else -> R.string.kind_video
        },
    )

    private fun fmtTs(ms: Long): String {
        if (ms <= 0) return "-"
        val now = System.currentTimeMillis()
        val d = java.util.Date(ms)
        val fmt = if (now - ms < 7L * 86400_000) "MM-dd HH:mm" else "yyyy-MM-dd"
        return java.text.SimpleDateFormat(fmt, java.util.Locale.getDefault()).format(d)
    }
}
