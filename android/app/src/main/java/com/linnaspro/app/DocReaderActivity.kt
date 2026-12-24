package com.linnaspro.app

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.compose.setContent
import androidx.activity.ComponentActivity
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.doc.NovelReaderKeys
import com.linnaspro.app.ui.doc.NovelReaderScreen
import com.linnaspro.app.ui.doc.NovelStore
import com.linnaspro.app.ui.doc.syncDocSaved
import com.linnaspro.app.ui.doc.DocRow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 文档阅读页:整屏承载 [DocReaderScreen],数据经仓库薄封装读取 /api/media/doc。
 * 只负责 Intent 参数与生命周期;正文加载、模式与设置都在 Compose 层。
 */
class DocReaderActivity : ComponentActivity() {
    private val client = LinNasProClient()
    private val syncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var savedSyncJob: Job? = null

    override fun onDestroy() {
        savedSyncJob = null
        syncScope.cancel()
        super.onDestroy()
    }

    /** 书签 / 书单变更后防抖同步:合并多次快速操作,失败静默由下次拉取重试。 */
    private fun scheduleSavedSync() {
        savedSyncJob?.cancel()
        savedSyncJob = syncScope.launch {
            delay(500)
            client.syncDocSaved(NovelStore(this@DocReaderActivity))
        }
    }

    /**
     * 阅读器开启「音量键翻页」时消费音量键,否则保持系统音量调节。
     * ComponentActivity.dispatchKeyEvent 被 AndroidX 标为受限 API,但监听物理音量键必须在
     * 窗口分发阶段截获;沿用平台 Activity 的标准覆写,并显式关闭该条 lint。
     */
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
            val delta = when (event.keyCode) {
                KeyEvent.KEYCODE_VOLUME_DOWN -> -1
                KeyEvent.KEYCODE_VOLUME_UP -> 1
                else -> 0
            }
            if (delta != 0 && NovelReaderKeys.accepts && NovelStore(this).loadPrefs().volumeKeyPage) {
                if (NovelReaderKeys.turn(delta)) return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        val vpaths = intent.getStringArrayListExtra(EXTRA_VPATHS) ?: arrayListOf()
        val names = intent.getStringArrayListExtra(EXTRA_NAMES) ?: arrayListOf()
        val start = intent.getIntExtra(EXTRA_INDEX, 0)
        if (vpaths.isEmpty()) {
            finish()
            return
        }
        val rows = vpaths.indices.map { i ->
            DocRow(vpaths[i], names.getOrElse(i) { vpaths[i].substringAfterLast('/') })
        }
        setContent {
            LinNasTheme {
                NovelReaderScreen(
                    rows = rows,
                    initialIndex = start.coerceIn(0, rows.lastIndex),
                    load = { vp ->
                        withContext(Dispatchers.IO) {
                            // 打开前同步书签 / 书单并合并云端进度:远端更新则落到本机;本机更新则回传,离线时静默降级。
                            val store = NovelStore(this@DocReaderActivity)
                            client.syncDocSaved(store)
                            client.docProgressGet(vp)?.let { remote ->
                                if (store.mergeRemoteProgress(vp, remote)) {
                                    store.loadMeta(vp)?.let { client.putDocProgress(vp, it) }
                                }
                            }
                            client.docRead(vp)
                        }
                    },
                    onBack = { finish() },
                    pushProgress = { vp, meta ->
                        syncScope.launch { client.putDocProgress(vp, meta) }
                    },
                    onSavedChanged = { scheduleSavedSync() },
                )
            }
        }
    }

    companion object {
        private const val EXTRA_VPATHS = "doc_vpaths"
        private const val EXTRA_NAMES = "doc_names"
        private const val EXTRA_INDEX = "doc_index"

        /** 从小说书架打开单本书(不按同目录收窄,避免把书单拆散)。 */
        fun startBook(ctx: Context, vpath: String, name: String) {
            ctx.startActivity(
                Intent(ctx, DocReaderActivity::class.java)
                    .putStringArrayListExtra(EXTRA_VPATHS, arrayListOf(vpath))
                    .putStringArrayListExtra(EXTRA_NAMES, arrayListOf(name))
                    .putExtra(EXTRA_INDEX, 0),
            )
        }

        fun start(ctx: Context, vpaths: List<String>, names: List<String>, index: Int) {
            val list = ArrayList(vpaths)
            val n = ArrayList(names)
            // 传入的可能是整个媒体库条目,这里按「同目录 / 同格式」收窄到兄弟文档,避免几百项塞满列表。
            val cur = vpaths.getOrNull(index).orEmpty()
            val folder = cur.substringBeforeLast('/', "")
            val ext = FileKinds.extOf(cur.substringAfterLast('/'))
            val keep = list.indices.filter { i ->
                val vp = list[i]
                val inSameFolder = vp.substringBeforeLast('/', "") == folder
                val extOk = ext.isEmpty() || FileKinds.extOf(vp.substringAfterLast('/')) == ext
                inSameFolder && extOk
            }
            val baseV = keep.map { list[it] }.ifEmpty { listOf(cur) }
            val baseN = keep.map { n.getOrElse(it) { list[it].substringAfterLast('/') } }.ifEmpty { listOf(cur.substringAfterLast('/')) }
            // 若当前条目因目录格式差异没被收窄进来,兜底放到第一位,避免打开成别的文档 / 空路径。
            val finalV = if (cur in baseV) baseV else listOf(cur) + baseV
            val finalN = if (cur in baseV) baseN else listOf(cur.substringAfterLast('/')) + baseN
            val finalIdx = finalV.indexOf(cur).coerceAtLeast(0)
            ctx.startActivity(
                Intent(ctx, DocReaderActivity::class.java)
                    .putStringArrayListExtra(EXTRA_VPATHS, ArrayList(finalV))
                    .putStringArrayListExtra(EXTRA_NAMES, ArrayList(finalN))
                    .putExtra(EXTRA_INDEX, finalIdx),
            )
        }
    }
}