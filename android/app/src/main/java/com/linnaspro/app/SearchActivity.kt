package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.SheetHost

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.search.SearchHistory
import com.linnaspro.app.ui.search.SearchScope
import com.linnaspro.app.ui.search.SearchScreen
import com.linnaspro.app.ui.search.SearchScreenState
import com.linnaspro.app.ui.search.SearchSort
import com.linnaspro.app.ui.search.searchSpecFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * V6 全库搜索页:文件名 + 目录名搜索,支持类型 / 库 / 排序筛选、历史记录(可清空 / 单条删除)、
 * 命中高亮;点文件进「文件详情」,点文件夹直接回主页面定位到该目录。
 */
class SearchActivity : ComponentActivity() {
    private val client = LinNasProClient()
    private val state = SearchScreenState()
    private var job: Job? = null

    /** 每次检索自增的令牌:只有最后一次检索能写入结果 / 清掉 loading,取消不会被当成错误。 */
    private var searchToken = 0
    /** A-18:搜索结果动作单走 Compose 弹层,不再 new 一个 View 层 BottomSheetDialog。 */
    private val sheets = SheetHost(this)

    /**
     * 搜索结果长按动作单(A-06)。
     *
     * 与文件页同一套语义:打开、打开所在目录、收藏、详情;删除/移动等写操作仍回文件页完成,
     * 避免在搜索页维护第二套写动作表。
     */
    private fun showHitActions(hit: SearchHit) {
        lifecycleScope.launch {
            val fav = runCatching { ServerFavorites.isFavorite(this@SearchActivity, client, hit.vpath) }
                .getOrDefault(false)
            val items = mutableListOf<ActionItem>()
            items += ActionItem(getString(R.string.search_action_open), iconRes = R.drawable.ic_folder) {
                openHit(hit.vpath, hit.name, hit.size, hit.isDir)
            }
            val parent = hit.vpath.substringBeforeLast('/', "")
            if (parent.isNotEmpty()) {
                items += ActionItem(getString(R.string.search_action_open_parent), iconRes = R.drawable.ic_folder) {
                    InternalNav.requestOpenVpath(parent)
                    startActivity(
                        Intent(this@SearchActivity, MainActivity::class.java)
                            .putExtra("open_vpath", parent)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    )
                }
            }
            items += ActionItem(
                getString(if (fav) R.string.action_unfavorite else R.string.action_favorite),
                iconRes = R.drawable.ic_star,
            ) {
                lifecycleScope.launch {
                    val now = ServerFavorites.toggle(
                        this@SearchActivity,
                        client,
                        FavoritesStore.Ref(hit.vpath, hit.name, hit.isDir),
                    )
                    Snack.show(
                        getString(
                            when (now) {
                                null -> R.string.detail_failed
                                true -> R.string.ft_favorited
                                false -> R.string.vault_favorite_removed
                            }
                        )
                    )
                }
            }
            items += ActionItem(getString(R.string.action_detail), iconRes = R.drawable.ic_info) {
                FileDetailActivity.start(this@SearchActivity, hit.vpath, hit.name, hit.size)
            }
            items += ActionItem(getString(R.string.action_cancel), onClick = {})
            sheets.show {
                ActionSheet(ActionSheetState(title = hit.name, items = items), onDismiss = { sheets.dismiss() })
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        state.history = SearchHistory.list(this)
        loadLibs()
        intent.getStringExtra(EXTRA_QUERY)?.trim()?.takeIf { it.isNotEmpty() }?.let { runSearch(it, debounce = false) }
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
                    onScope = { sc ->
                        state.scope = sc
                        if (state.query.isNotBlank()) runSearch(state.query, debounce = false)
                    },
                    onLib = { id ->
                        state.lib = id
                        if (state.query.isNotBlank()) runSearch(state.query, debounce = false)
                    },
                    onContentOpen = { hit -> openHit(hit.vpath, hit.name, hit.size, isDir = false) },
                    onOpen = { hit -> openHit(hit.vpath, hit.name, hit.size, hit.isDir) },
                    onRowMore = { hit -> showHitActions(hit) },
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
            state.contentHits = emptyList()
            state.loading = false
            return
        }
        // 防抖期间就进入加载态,避免首字符输入后闪一下「无结果」空态。
        val token = ++searchToken
        state.loading = true
        val scope = state.scope
        val type = state.type
        val lib = state.lib
        val sort = when (state.sort) {
            SearchSort.Name -> "name"
            SearchSort.Time -> "mtime"
            SearchSort.Size -> "size"
        }
        job = lifecycleScope.launch {
            if (debounce) delay(300)
            if (token == searchToken) {
                // 真正发起检索前清掉上一次的结果,避免新关键词下短暂展示旧命中。
                state.results = emptyList()
                state.contentHits = emptyList()
            }
            try {
                val spec = searchSpecFor(scope, type)
                val (nameRes, contentRes) = withContext(Dispatchers.IO) {
                    coroutineScope {
                        val nameJob = spec.nameType?.let { t ->
                            async { safeCall { client.searchHits(q.trim(), limit = 200, type = t, lib = lib, sort = sort) } }
                        }
                        val contentJob = if (spec.wantsContent) {
                            async { safeCall { client.searchContent(q.trim(), limit = 50, lib = lib) } }
                        } else {
                            null
                        }
                        (nameJob?.await()) to (contentJob?.await())
                    }
                }
                if (token == searchToken) {
                    state.results = nameRes?.getOrDefault(emptyList()).orEmpty()
                    state.contentHits = contentRes?.getOrDefault(emptyList()).orEmpty()
                    val err = nameRes?.exceptionOrNull() ?: contentRes?.exceptionOrNull()
                    state.error = err?.let { ErrorText.friendlyText(applicationContext, it, R.string.search_failed) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (token == searchToken) {
                    state.results = emptyList()
                    state.contentHits = emptyList()
                    state.error = ErrorText.friendlyText(applicationContext, e, R.string.search_failed)
                }
            } finally {
                if (token == searchToken) state.loading = false
            }
        }
    }

    /** 并行请求里单独捕获单项失败(如正文索引未启用),另一项结果照常展示。 */
    private suspend fun <T> safeCall(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun openHit(vpath: String, name: String, size: Long, isDir: Boolean) {
        rememberQuery(state.query)
        if (!isDir) {
            FileDetailActivity.start(this, vpath, name, size)
            return
        }
        // 目录:直接回主页面并定位到该目录(收藏页用的是同一条 open_vpath 通道)。
        // 早期实现只把路径写剪贴板 + Toast,用户以为「点了没反应」。
        // P2-8: 先写入同进程内部通道,MainActivity 不再信任外部 Intent extra。
        InternalNav.requestOpenVpath(vpath)
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra("open_vpath", vpath)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        )
    }

    companion object {
        private const val EXTRA_QUERY = "query"

        /** [query] 非空时进页即搜(文件页的「更多 → 搜索历史」就是这么进来的)。 */
        fun start(ctx: Context, query: String = "") {
            ctx.startActivity(
                Intent(ctx, SearchActivity::class.java).putExtra(EXTRA_QUERY, query),
            )
        }
    }
}
