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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * V6 全库搜索页:文件名 + 目录名搜索,支持类型 / 库 / 排序筛选、历史记录(可清空 / 单条删除)、
 * 命中高亮;点文件进「文件详情」,点文件夹提示到文件页浏览。
 */
class SearchActivity : ComponentActivity() {
    private val client = LinNasProClient()
    private val state = SearchScreenState()
    private var job: Job? = null

    /** 每次检索自增的令牌:只有最后一次检索能写入结果 / 清掉 loading,取消不会被当成错误。 */
    private var searchToken = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        state.history = SearchHistory.list(this)
        loadLibs()
        setContent {
            LinNasTheme {
                SearchScreen(
                    state = state,
                    onBack = { finish() },
                    onQuery = { runSearch(it, debounce = true) },
                    onSubmit = { q ->
                        rememberQuery(q)
                        runSearch(q, debounce = false)
                    },
                    onSort = { s ->
                        state.sort = s
                        if (state.query.isNotBlank()) runSearch(state.query, debounce = false)
                    },
                    onType = { t ->
                        state.type = t
                        if (state.query.isNotBlank()) runSearch(state.query, debounce = false)
                    },
                    onLib = { id ->
                        state.lib = id
                        if (state.query.isNotBlank()) runSearch(state.query, debounce = false)
                    },
                    onOpen = { hit -> openHit(hit.vpath, hit.name, hit.size, hit.isDir) },
                    onClearHistory = {
                        SearchHistory.clear(this)
                        state.history = emptyList()
                    },
                    onDeleteHistory = { q ->
                        SearchHistory.remove(this, q)
                        state.history = SearchHistory.list(this)
                    },
                )
            }
        }
    }

    /** 库筛选可选值:只列已启用的存储库,避免搜到被停用的库。 */
    private fun loadLibs() {
        lifecycleScope.launch {
            val libs = runCatching {
                withContext(Dispatchers.IO) { client.libs() }
            }.getOrDefault(emptyList())
            state.libs = libs.filter { it.enabled }
        }
    }

    private fun rememberQuery(q: String) {
        if (q.isBlank()) return
        SearchHistory.add(this, q)
        state.history = SearchHistory.list(this)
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
        // 防抖期间就进入加载态,避免首字符输入后闪一下「无结果」空态。
        val token = ++searchToken
        state.loading = true
        job = lifecycleScope.launch {
            if (debounce) delay(300)
            try {
                val sort = when (state.sort) {
                    SearchSort.Name -> "name"
                    SearchSort.Time -> "mtime"
                    SearchSort.Size -> "size"
                }
                val hits = withContext(Dispatchers.IO) {
                    client.searchHits(q.trim(), limit = 200, type = state.type, lib = state.lib, sort = sort)
                }
                if (token == searchToken) state.results = hits
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == searchToken) {
                    state.results = emptyList()
                    state.error = e.message ?: getString(R.string.search_failed)
                }
            } finally {
                if (token == searchToken) state.loading = false
            }
        }
    }

    private fun openHit(vpath: String, name: String, size: Long, isDir: Boolean) {
        rememberQuery(state.query)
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
