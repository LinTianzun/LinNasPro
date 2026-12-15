package com.linnaspro.app.ui.tabs

import android.content.Context
import android.net.Uri
import com.linnaspro.app.DiskInfo
import com.linnaspro.app.Entry
import com.linnaspro.app.Library
import com.linnaspro.app.LinNasProClient
import com.linnaspro.app.data.NasRepository
import kotlinx.coroutines.CoroutineScope
import com.linnaspro.app.vaultMove

/**
 * Phase A3b:Tab 控制器与宿主(MainActivity)之间的契约。
 *
 * 设计意图:把 4 个 Tab 的视图绑定 / 渲染 / 交互从 MainActivity 搬进各自的
 * Controller 后,控制器仍然需要少量**跨 Tab 共享**的能力(HTTP 客户端、协程作用域、
 * 播放器入口、播放列表推导、Toast、保险箱移动、目录选择、上传入队、传输能力)。
 * 这些能力通过本接口暴露,控制器只依赖接口,不依赖 MainActivity 具体类型——
 * 后续要把某个 Tab 抽成独立页面/可测单元时不必再动它。
 *
 * 约定:接口只放**跨 Tab 复用**的东西。只属于某个 Tab 的状态与视图一律留在该
 * Controller 内部,不要往这里加。
 */
interface TabHost {

    /** 用于 startActivity / resources / contentResolver 等需要 Context 的调用。 */
    val context: Context

    /** Activity 级的 Compose 弹层宿主(每个页面只挂一个,弹层内容自己 setContent)。 */
    val sheets: com.linnaspro.app.ui.sheet.SheetHost

    /** 全局唯一的 HTTP 客户端(带会话令牌与 UA)。 */
    val client: LinNasProClient

    /**
     * 数据入口(C④):页面读写服务端一律走仓库层,仓库负责 IO 线程切换。
     * 直接调 `client` 只保留给尚未迁移的入口与纯 URL 拼装(见 [NasRepository.raw])。
     */
    val repo: NasRepository

    /** 在 Activity 生命周期内跑协程(等价 lifecycleScope.launch)。 */
    fun launch(block: suspend CoroutineScope.() -> Unit)

    /** Activity 的 lifecycleScope(供 CollectionPicker 等需要显式作用域的组件)。 */
    val scope: CoroutineScope

    fun toast(msg: String)

    fun dp(v: Int): Int

    /** 可写角色判定(viewer 只读)。 */
    fun canWrite(): Boolean

    /** 打开「更多」动作单(原顶栏 ⋯ 菜单:扫描/连接其他服务器/合集/收藏/内容搜索/搜索历史/筛选…)。 */
    fun showOverflowMenu()

    /** 打开某个条目的动作单。媒体页长按 / 行尾「⋯」与搜索结果长按复用文件页同一套动作表(A-05/A-06)。 */
    fun showEntryActions(e: com.linnaspro.app.Entry)

    /** 切到底部导航 tab:0 文件 / 1 媒体 / 2 传输 / 3 设置。 */
    fun selectTab(index: Int)

    /** 打开「下载保存位置」对话框(需要 ActivityResultLauncher,只能在宿主里实现)。 */
    fun showDownloadDirDialog()

    /** 用应用内图片浏览器打开离线缓存(从离线列表点开图片)。 */
    fun openOfflineGallery(item: com.linnaspro.app.OfflineStore.Item)

    /** 按当前浏览上下文(文件目录 / 全局搜索 / 媒体页)推导播放列表,返回 (JSON 数组, 当前下标)。 */
    fun playlistFor(currentVpath: String): Pair<String, Int>

    /** 找同目录字幕(优先中文),返回可播放的 VTT 地址。挂起:内部走 NAS 仓库层(IO 线程)。 */
    suspend fun findSubtitle(vpath: String): String?

    fun startPlayer(
        url: String,
        title: String,
        vpath: String = "",
        subtitle: String? = null,
        playlist: String = "[]",
        playIndex: Int = -1,
    )

    // ---------- Phase A3b:跨 Tab 共享的只读状态(供 Settings / File 控制器使用) ----------

    /** 已加载的存储库列表(设置页 / 目录选择器 / 只读判定共用)。 */
    val libs: List<Library>

    /** 磁盘信息(设置页 / 文件页磁盘摘要共用)。 */
    val disks: List<DiskInfo>

    /** 服务端版本号(设置页「关于」展示)。 */
    val serverVersion: String

    /** 当前浏览路径(目录选择器默认起点 / 只读判定)。 */
    fun currentPath(): String

    /** 当前所在存储库是否只读(根目录或未知库按可写处理)。 */
    fun currentLibReadOnly(): Boolean

    // ---------- Phase A3b:跨 Tab 共享能力(由宿主委托到对应 Controller) ----------

    /** 移动 / 复制到指定目录的目录选择器。 */
    fun showDirPicker(onPick: (String) -> Unit)

    /** 「移入保险箱」单文件入口。 */
    fun vaultMove(vp: String)

    /** 发起 ZIP / 文件下载(委托 TransferTabController)。 */
    fun startDownload(url: String, name: String, kind: String)

    /** 切换离线缓存(委托 TransferTabController)。 */
    fun toggleOffline(vp: String, e: Entry)

    /** 将所选文件加入上传队列。 */
    fun enqueueUpload(uri: Uri)

    /** 刷新传输页(上传 / 下载 / 离线)。 */
    fun refreshTransfers()

    /** 重新拉取存储库配置(media-hide 等改动后刷新本地缓存与徽标)。 */
    suspend fun fetchLibs(): List<Library>?
}
