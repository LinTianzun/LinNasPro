package com.linnaspro.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.search.SearchHistory
import com.linnaspro.app.ui.search.SearchScreen
import com.linnaspro.app.ui.search.SearchScreenState
import com.linnaspro.app.ui.search.SearchSort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * V6 全库搜索页:文件名 + 目录名搜索,支持类型/排序筛选、历史记录、
 * 命中高亮;点文件进「文件详情」,点文件夹提示到文件页浏览。
 */
class SearchActivity : ComponentActivity() {
    private val client = LinNasProClient()
    private val state = SearchScreenState()
    private var job: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        state.history = SearchHistory.list(this)
        setContent {
            LinNasTheme {
                SearchScreen(
                    state = state,
                    onBack = { finish() },
                    onQuery = { runSearch(it, debounce = true) },
                    onSort = { s ->
                        state.sort = s
                        if (state.query.isNotBlank()) runSearch(state.query, debounce = false)
                    },
                    onType = { t ->
                        state.type = t
                        if (state.query.isNotBlank()) runSearch(state.query, debounce = false)
                    },
                    onOpen = { hit -> openHit(hit.vpath, hit.name, hit.size, hit.isDir) },
                    onClearHistory = {
                        SearchHistory.clear(this)
                        state.history = emptyList()
                    },
                )
            }
        }
    }

    private fun runSearch(q: String, debounce: Boolean) {
        state.query = q
        state.error = null
        job?.cancel()
        if (q.isBlank()) {
            state.results = emptyList()
            state.loading = false
            return
        }
        job = lifecycleScope.launch {
            if (debounce) delay(300)
            state.loading = true
            try {
                val sort = when (state.sort) {
                    SearchSort.Name -> "name"
                    SearchSort.Time -> "mtime"
                    SearchSort.Size -> "size"
                }
                state.results = withContext(Dispatchers.IO) {
                    client.searchHits(q.trim(), limit = 200, type = state.type, sort = sort)
                }
            } catch (e: Exception) {
                state.results = emptyList()
                state.error = e.message ?: getString(R.string.search_failed)
            } finally {
                state.loading = false
            }
        }
    }

    private fun openHit(vpath: String, name: String, size: Long, isDir: Boolean) {
        SearchHistory.add(this, state.query)
        state.history = SearchHistory.list(this)
        if (!isDir) {
            FileDetailActivity.start(this, vpath, name, size)
            return
        }
        // 目录:复制路径并提示去文件页浏览(搜索页不直接跳转目录,避免打断浏览上下文)。
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(name, vpath))
        Toast.makeText(this, getString(R.string.search_dir_hint), Toast.LENGTH_SHORT).show()
    }

    companion object {
        fun start(ctx: Context) {
            ctx.startActivity(Intent(ctx, SearchActivity::class.java))
        }
    }
}
