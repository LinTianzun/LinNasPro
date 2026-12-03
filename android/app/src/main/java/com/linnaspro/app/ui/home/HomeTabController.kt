package com.linnaspro.app.ui.home

import android.content.Context
import com.linnaspro.app.Prefs
import com.linnaspro.app.data.NasRepository
import com.linnaspro.app.data.activeServerTaskCount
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
                // 「不在媒体库展示」(MediaHide)的文件/目录不得出现在「继续观看」「最近文件」
                val libs = runCatching { repo.libs() }.getOrDefault(emptyList())
                val recent = runCatching { repo.playbackRecent(limit = 20) }.getOrDefault(emptyList())
                    .filterNot { isMediaHidden(libs, it.vpath) }
                val recentFiles = runCatching { com.linnaspro.app.FavoritesStore.recents(ctx) }
                    .getOrDefault(emptyList())
                    .filterNot { isMediaHidden(libs, it.vpath) }
                val watch = watchRowsOf(recent.map { Triple(it.vpath, it.position, it.duration) })
                // 备份设备 / 服务端任务失败不影响首页其余部分(非管理员时接口可能 403)。
                // 首页「照片备份」只显示本机一行:按设备 ID 定位本机、同名记录合并,
                // 卸载重装产生的第二条记录不再重复列出,其余设备只计台数。
                val backupSummary = runCatching {
                    backupSummaryOf(
                        repo.backupDevices(),
                        selfId = Prefs.deviceId(),
                        selfName = com.linnaspro.app.backup.BackupConfig.defaultDeviceName(),
                    )
                }.getOrDefault(HomeBackupSummary())
                val backups = listOfNotNull(
                    backupSummary.self?.copy(
                        deviceName = com.linnaspro.app.backup.BackupConfig.deviceName(ctx),
                    ),
                )
                val tasks = runCatching { repo.serverTasks() }.getOrDefault(emptyList())
                val taskRows = homeTaskRowsFrom(
                    tasks,
                    kindLabel = { k -> when (k.lowercase()) {
                        "upload" -> ctx.getString(com.linnaspro.app.R.string.home_kind_upload)
                        "download" -> ctx.getString(com.linnaspro.app.R.string.home_kind_download)
                        "scan" -> ctx.getString(com.linnaspro.app.R.string.home_kind_scan)
                        "backup" -> ctx.getString(com.linnaspro.app.R.string.home_kind_backup)
                        else -> k
                    } },
                    stateLabel = { st -> when (st) {
                        "pending" -> ctx.getString(com.linnaspro.app.R.string.transfer_state_pending)
                        "running" -> ctx.getString(com.linnaspro.app.R.string.transfer_state_running)
                        "paused" -> ctx.getString(com.linnaspro.app.R.string.transfer_state_paused)
                        "failed" -> ctx.getString(com.linnaspro.app.R.string.transfer_state_failed)
                        else -> ""
                    } },
                    speed = { com.linnaspro.app.SpeedMeter.format(it) },
                )
                val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
                val greeting = greetingFor(hour)
                val base = homeStateOf(
                    overview = overview,
                    hour = hour,
                    activeTasks = activeServerTaskCount(tasks),
                    backupsOk = backupSummary.okCount,
                    backupsTotal = backupSummary.total,
                    serverName = Prefs.get("server_name", ""),
                )
                onState(
                    base.copy(
                        watch = watch,
                        tasks = taskRows,
                        recent = homeRecentRowsFrom(recentFiles),
                        backups = backups,
                        backupOthers = backupSummary.others,
                        greeting = greeting,
                        greetingRes = greetingResOf(greeting),
                        userName = Prefs.get("user", ""),
                        roleAdmin = Prefs.get("role", "user") == "admin",
                    ),
                )
            } catch (e: Exception) {
                onError(e.message ?: "")
            }
        }
    }
}
