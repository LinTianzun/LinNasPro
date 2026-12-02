package com.linnaspro.app.ui.home

import android.content.Context
import com.linnaspro.app.Prefs
import com.linnaspro.app.data.NasRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * 首页数据装载:overview + 继续观看 + 本机最近文件。
 * 页面只读 [HomeUiState],刷新失败时保留上一次状态并回传提示(不闪空)。
 */
class HomeTabController(
    private val ctx: Context,
    private val scope: CoroutineScope,
    private val repo: NasRepository,
    private val onState: (HomeUiState) -> Unit,
    private val onOverview: (com.linnaspro.app.data.Overview) -> Unit = {},
    private val onError: (String) -> Unit = {},
) {
    fun refresh() {
        scope.launch {
            try {
                val overview = repo.overview()
                onOverview(overview)
                val recent = runCatching { repo.playbackRecent(limit = 20) }.getOrDefault(emptyList())
                val watch = watchRowsOf(recent.map { Triple(it.vpath, it.position, it.duration) })
                val base = homeStateOf(
                    overview = overview,
                    hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
                    activeTasks = 0,
                    backupsOk = 0,
                    backupsTotal = 0,
                    serverName = Prefs.get("server_name", ""),
                )
                onState(base.copy(watch = watch))
            } catch (e: Exception) {
                onError(e.message ?: "")
            }
        }
    }
}
