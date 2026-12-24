package com.linnaspro.app.data

import com.linnaspro.app.*
import com.linnaspro.app.Entry
import com.linnaspro.app.Library
import com.linnaspro.app.LinNasProClient
import com.linnaspro.app.LsResp
import com.linnaspro.app.MeResp
import dagger.hilt.android.scopes.ActivityRetainedScoped
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import com.linnaspro.app.authMe
import com.linnaspro.app.authStatus
import com.linnaspro.app.health
import com.linnaspro.app.libs
import com.linnaspro.app.ls
import com.linnaspro.app.ui.offline.NetworkStatus

/**
 * 仓库层 —— Phase A 渐进式现代化:把 [LinNasProClient] 的同步 OkHttp 调用包装成 suspend,
 * 统一切到 Dispatchers.IO。ViewModel/新代码只依赖本层;旧页面的
 * `lifecycleScope.launch { withContext(Dispatchers.IO) { client.x() } }` 惯用法
 * 按页面逐步迁移,期间两套并存([raw] 是过渡出口)。
 *
 * 仓库层不做 UI 相关决策(弹窗/跳转),只返回数据或抛出异常。
 *
 * Phase C3:Hilt 注入 —— 客户端经 [AppModule] 提供,本仓库由 Hilt 构造并跨 Activity 复用;
 * 无行为变化(原各调用点 `NasRepository(client)` / `NasRepository()` 等价)。
 */
@ActivityRetainedScoped
class NasRepository @Inject constructor(
    private val client: LinNasProClient,
) {

    /** 过渡出口:尚未迁移的旧调用点可直接用原始客户端。 */
    val raw: LinNasProClient get() = client

    // ---------- 连接与会话 ----------

    /** GET /api/health;失败返回 false(客户端已内部捕获)。 */
    suspend fun health(): Boolean = withContext(Dispatchers.IO) {
        val ok = client.health()
        // health 内部吞异常返回 false:失败一律按网络级上报,用于恢复探测与离线横幅。
        if (ok) NetworkStatus.recordSuccess() else NetworkStatus.recordFailure(0)
        ok
    }

    /** GET /api/auth/status;网络/解析失败返回 null(调用方自行降级)。 */
    suspend fun authStatus(): JSONObject? = io { runCatching { client.authStatus() }.getOrNull() }

    /** GET /api/auth/me;失败返回 null。 */
    suspend fun authMe(): MeResp? = io { runCatching { client.authMe() }.getOrNull() }

    // ---------- 存储库与浏览 ----------

    /** GET /api/libs;失败返回空表(客户端已内部捕获)。 */
    suspend fun libs(): List<Library> = withContext(Dispatchers.IO) { client.libs() }

    /** GET /api/ls;失败抛异常(调用方 catch 后自行提示)。 */
    suspend fun ls(vpath: String): LsResp = io { client.ls(vpath) }


    // ---------- 文件 / 传输(C④:页面统一走仓库,不再直接调客户端) ----------

    suspend fun shareSpaceFile(vpath: String, clientId: String = "") =
        io { client.shareSpaceFile(vpath, clientId) }

    suspend fun mediaHide(vpath: String, hidden: Boolean) = io { client.mediaHide(vpath, hidden) }

    suspend fun archiveExtract(vpath: String, dest: String, subdir: String = "") =
        io { client.archiveExtract(vpath, dest, subdir) }

    suspend fun archiveExtractStatus(id: String) = io { client.archiveExtractStatus(id) }

    suspend fun archiveList(vpath: String, dir: String = "") = io { client.archiveList(vpath, dir) }

    suspend fun info(vpath: String) = io { client.info(vpath) }

    suspend fun playbackRecent(limit: Int = 20) = io { client.playbackRecent(limit) }
    suspend fun playbackRemove(vpath: String) = io { client.playbackRemove(vpath) }

    /** 首页概览(/api/overview)。 */
    suspend fun overview(): com.linnaspro.app.data.Overview = io { client.overview() }

    suspend fun searchContent(q: String, limit: Int = 50) = io { client.searchContent(q, limit) }

    suspend fun search(q: String, limit: Int = 100) = io { client.search(q, limit) }

    suspend fun media(type: String, offset: Int = 0, limit: Int = 200, lib: String? = null, sort: String = "") =
        io { client.media(type, offset, limit, lib, sort) }

    /** 分页拉取全部文档(小说书架 / 藏书数);失败向上抛出,最多 [max] 本。 */
    suspend fun allDocs(max: Int = 5000, lib: String? = null) = io { client.allDocs(max, lib) }

    /** 文档正文(/api/media/doc);不缓存,文档文件可能被外部编辑。 */
    suspend fun docRead(vpath: String) = io { client.docRead(vpath) }

    suspend fun delete(vpath: String) = io { client.delete(vpath) }

    suspend fun move(vpaths: List<String>, dest: String) = io { client.move(vpaths, dest) }

    suspend fun copy(vpaths: List<String>, dest: String) = io { client.copy(vpaths, dest) }

    suspend fun mkdir(vpath: String) = io { client.mkdir(vpath) }

    suspend fun rename(vpath: String, newName: String) = io { client.rename(vpath, newName) }

    suspend fun fsDirs(path: String) = io { client.fsDirs(path) }

    // ---------- 保险箱 ----------

    suspend fun vaultUnlock(password: String) = io { client.vaultUnlock(password) }

    suspend fun vaultList(vt: String, path: String = "") = io { client.vaultList(vt, path) }

    suspend fun vaultImportAsync(vt: String, vpaths: List<String>, dest: String = "") =
        io { client.vaultImportAsync(vt, vpaths, dest) }

    suspend fun vaultTask(vt: String, id: String) = io { client.vaultTask(vt, id) }

    // ---------- 账号 / 设置 / 备份 ----------

    suspend fun changeMyPassword(old: String, new: String) = io { client.changeMyPassword(old, new) }

    suspend fun logout() = io { client.logout() }

    suspend fun updateToken(newToken: String) = io { client.updateToken(newToken) }

    suspend fun settingsInfo() = io { client.settingsInfo() }

    /** POST /api/settings:部分更新(传输策略等)。 */
    suspend fun settingsUpdate(fields: Map<String, Any>) = io { client.settingsUpdate(fields) }

    suspend fun backupPrefs() = io { client.backupPrefs() }

    suspend fun backupSave(dir: String? = null, clearKeys: Boolean = false) =
        io { client.backupSave(dir = dir, clearKeys = clearKeys) }

    suspend fun backupReport(
        enabled: Boolean,
        wifiOnly: Boolean,
        dir: String,
        result: String,
        keys: Int = 0,
        lastTs: Long = 0,
    ) = io {
        client.backupReport(
            enabled = enabled,
            wifiOnly = wifiOnly,
            dir = dir,
            result = result,
            keys = keys,
            lastTs = lastTs,
        )
    }

    suspend fun backupDevices() = io { client.backupDevices() }
    suspend fun serverBackupStatus(): ServerBackupStatus = io { client.serverBackupStatus() }
    suspend fun serverBackupRun(): Boolean = io { client.serverBackupRun() }
    suspend fun serverBackupVerify(file: String = ""): String = io { client.serverBackupVerify(file) }

    // ---------- 概览 / 版本 ----------

    suspend fun spaceStatus() = io { client.spaceStatus() }

    // ---------- 个人资料 / 字幕 / 网络唤醒(主线程网络修复 A-P1-1 / A-P1-2 / P1-8) ----------

    /** GET /api/auth/profile(个人中心展示名与头像)。 */
    suspend fun profile(): ServerProfile = io { client.profile() }

    /** GET /api/subtitle?vpath= → 同目录可用字幕轨(srt/ass/ssa/vtt)。 */
    suspend fun subtitles(vpath: String): List<SubtitleTrack> = io { client.subtitles(vpath) }

    suspend fun wolList(): List<WolHost> = io { client.wolList() }
    suspend fun wolAdd(name: String, mac: String): WolHost = io { client.wolAdd(name, mac) }
    suspend fun wolDelete(id: String) = io { client.wolDelete(id) }
    suspend fun wolSend(mac: String, addr: String = "") = io { client.wolSend(mac, addr) }

    suspend fun disks() = io { client.disks() }

    /** 服务端任务中心(传输页「服务端任务」段,只读)。 */
    suspend fun serverTasks() = io { client.serverTasks() }

    suspend fun version() = io { client.version() }

    suspend fun serverName() = io { client.serverName() }

    // ---------- URL 拼装(纯字符串拼接,主线程安全) ----------

    fun thumbUrl(vpath: String, width: Int = 320): String = client.thumbUrl(vpath, width)

    fun rawUrl(vpath: String, download: Boolean = false): String = client.rawUrl(vpath, download)

    fun streamUrl(vpath: String, startSec: Long = 0, forceTranscode: Boolean = false): String =
        client.streamUrl(vpath, startSec, forceTranscode)

    fun zipUrl(vpaths: List<String>, name: String = ""): String = client.zipUrl(vpaths, name)

    fun absoluteUrl(relativePath: String): String = client.absoluteUrl(relativePath)

    // ---------- 通用 ----------

    /** 在 IO 线程执行任意挂起块的便捷入口(迁移期兜底)。 */
    suspend fun <T> call(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        try {
            block().also { NetworkStatus.recordSuccess() }
        } catch (e: Throwable) {
            reportNetwork(e)
            throw e
        }
    }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) {
        try {
            block().also { NetworkStatus.recordSuccess() }
        } catch (e: Throwable) {
            reportNetwork(e)
            throw e
        }
    }

    /** 把一次失败上报给全局离线状态:ApiException.code>0 说明拿到了 HTTP 响应(服务可达),
     *  其余(IOException / 超时 / code<=0)属于网络级失败,累计到 degraded。 */
    private fun reportNetwork(e: Throwable) {
        NetworkStatus.recordFailure((e as? ApiException)?.code ?: 0)
    }
}
