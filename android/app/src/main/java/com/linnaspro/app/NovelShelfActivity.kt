package com.linnaspro.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableIntStateOf
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.doc.NovelShelfScreen
import com.linnaspro.app.ui.doc.NovelStore
import com.linnaspro.app.ui.doc.syncDocSaved
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 小说书架页:媒体「文档」页的「小说阅读空间」入口进入。
 * 书籍来源是媒体库文档接口(/api/media?type=doc),本地书架/书单/进度由 NovelStore 维护。
 */
class NovelShelfActivity : ComponentActivity() {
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
            client.syncDocSaved(NovelStore(this@NovelShelfActivity))
        }
    }

    /** 从阅读器 / 系统设置返回时刷新书架进度、书签、统计与媒体库条目。 */
    private val resumeTick = mutableIntStateOf(0)

    override fun onResume() {
        super.onResume()
        resumeTick.intValue += 1
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        setContent {
            LinNasTheme {
                NovelShelfScreen(
                    load = {
                        withContext(Dispatchers.IO) {
                            val entries = client.allDocs()
                            // 先同步书签 / 书单,再拉取全部云端阅读进度并与本机按时间戳合并;离线静默降级。
                            val store = NovelStore(this@NovelShelfActivity)
                            client.syncDocSaved(store)
                            val pending = store.mergeRemoteProgressAll(client.docProgressList())
                            pending.forEach { (vp, meta) -> client.putDocProgress(vp, meta) }
                            entries
                        }
                    },
                    openBook = { book -> DocReaderActivity.startBook(this, book.vpath, book.fileName) },
                    onBack = { finish() },
                    refreshKey = resumeTick.intValue,
                    pushProgress = { vp, meta ->
                        syncScope.launch { client.putDocProgress(vp, meta) }
                    },
                    onSavedChanged = { scheduleSavedSync() },
                )
            }
        }
    }

    companion object {
        fun start(ctx: Context) {
            ctx.startActivity(Intent(ctx, NovelShelfActivity::class.java))
        }
    }
}