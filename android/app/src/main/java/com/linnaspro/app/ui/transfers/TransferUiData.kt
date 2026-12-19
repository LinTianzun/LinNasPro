package com.linnaspro.app.ui.transfers

import com.linnaspro.app.OfflineStore
import com.linnaspro.app.R
import com.linnaspro.app.SpeedMeter
import com.linnaspro.app.TransferFormat
import com.linnaspro.app.TransferStore
import com.linnaspro.app.data.ServerTask
import com.linnaspro.app.transfer.UploadRowUi
import com.linnaspro.app.upload.UploadService

/**
 * 行文案:资源 id + 参数,或已由上游纯函数拼好的字面串,或若干段拼接。
 *
 * 之所以不直接存 String:文案本地化后仍然要能「纯逻辑单测」——测试断言资源 id 与
 * 格式化参数,不需要 Android 资源环境;渲染层再用 [androidx.compose.ui.res.stringResource]
 * 真正解析。
 */
sealed interface RowText {
    /** `res/values/strings.xml` 里的一条词条;args 里可以再嵌 [RowText](渲染时递归解析)。 */
    data class Res(val id: Int, val args: List<Any> = emptyList()) : RowText

    /** 上游已拼好的字面串(上传行的状态来自 `transfer/UploadRows`,那里是纯函数)。 */
    data class Lit(val text: String) : RowText

    /** 多段拼接(剩余空间、` · 5.0 MB / 100.0 MB` 这类前后缀)。 */
    data class Join(val parts: List<RowText>) : RowText
}

/** 行图标语义:渲染层映射到 drawable(控制器与单测都不关心具体资源)。 */
enum class RowIcon { UPLOAD, DOWNLOAD, TRANSFER }

/** 行状态语气:渲染层映射到主题色(主色 / 灰 / 成功 / 危险)。 */
enum class RowTone { PRIMARY, DIM, SUCCESS, DANGER }

/** 页面分区:点击回调按「分区 + 行 key + 动作」派发,控制器据此选对应的服务。 */
enum class TransferSection { SERVER, UPLOAD, OFFLINE, DOWNLOAD }

/** 行内动作语义(同一动作在不同分区的落点不同,由控制器分派)。 */
enum class RowAction {
    /** 打开(离线缓存播放 / 下载任务打开文件)。 */
    OPEN,
    /** 暂停(上传 / 离线缓存 / 下载)。 */
    PAUSE,
    /** 继续(上传 / 离线缓存 / 下载)。 */
    RESUME,
    /** 重试(离线缓存失败)。 */
    RETRY,
    /** 取消(上传 / 服务端任务 / 下载)。 */
    CANCEL,
    /** 清除(上传完成记录 / 服务端终态任务)。 */
    CLEAR,
    /** 移除(离线缓存记录)。 */
    REMOVE,
    /** 删除(下载完成记录,需确认)。 */
    DELETE,
    /** 另存(离线缓存导出到下载目录)。 */
    SAVE_AS,
}

/** 顶部 hero 卡的四源概览(这里是三源:上传 / 下载 / 离线)。 */
data class TransferStats(val uploads: Int, val downloads: Int, val offline: Int)

/** 上传行的纯数据入参:id 决定行 key,row 来自 `transfer/UploadRows`,state 决定动作语义。 */
data class UploadInput(val id: String, val state: String, val row: UploadRowUi)

/**
 * 一条任务行的展示模型(无回调、可比较)。
 *
 * 控制器只在「数据真的变了」时把新列表写进 state:列表相等即不写,Compose 侧就不会重组。
 */
data class TransferRowUi(
    /** 稳定 key(服务端任务 id / 上传 id / 离线 vpath / 下载 id)。 */
    val key: String,
    val title: String,
    val icon: RowIcon,
    /** 图标砖着色:迁移前上传 / 下载 / 服务端任务用主色,离线缓存段用灰色。 */
    val iconTone: RowTone,
    /** 状态文案着色:迁移前只有离线缓存段按语义着色,其余段是灰。 */
    val stateTone: RowTone,
    val state: RowText,
    /** 速度文案;空串 = 隐藏(与迁移前的 `tspeed` GONE 语义一致)。 */
    val speedText: String,
    /** 进度 0-100。 */
    val progress: Int,
    /** 是否显示进度条(完成 / 排队态隐藏,与迁移前一致)。 */
    val showProgress: Boolean,
    /** 主按钮动作;null = 不显示主按钮。 */
    val action: RowAction?,
    val actionText: RowText?,
    /** 次要按钮(离线缓存的「另存」)。 */
    val secondary: RowAction?,
    val secondaryText: RowText?,
    /** 清除类按钮(清除 / 移除 / 取消 / 删除);null = 不显示。 */
    val clear: RowAction?,
    val clearText: RowText?,
    /** 长按整张卡片触发的动作(离线 / 下载的确认删除);null = 不注册长按。 */
    val longPress: RowAction?,
)

/**
 * 传输页的纯映射层:任务数据 → 行展示模型。
 *
 * 与 `ui/media/MediaGridData` 同一定位:所有「状态 → 文案 / 进度 / 按钮可见性 / 排序」
 * 的判断都在这里,Compose 只负责画,控制器只负责取数与执行动作。规则与迁移前的
 * `TransferTabController` 渲染代码逐条对齐(文案、隐藏条件、按钮语义都不变)。
 */
object TransferUiData {

    /**
     * 服务端任务段:进行中/暂停显示进度条,终态只留「清除」。
     *
     * 终态(done/failed/canceled)默认折叠掉——它们会永远堆在列表底部,把真正在跑的
     * 任务挤下去,用户看到的就是「传输页没有服务端任务」。传 [includeFinished] 才保留。
     */
    fun serverRows(tasks: List<ServerTask>, includeFinished: Boolean = false): List<TransferRowUi> {
        val list = if (includeFinished) tasks else tasks.filter { it.state !in FINISHED_STATES }
        return list.map { t ->
        val labelRes = when (t.state) {
            "pending" -> R.string.transfer_state_pending
            "running" -> R.string.transfer_state_running
            "paused" -> R.string.transfer_state_paused
            "done" -> R.string.transfer_state_done
            "failed" -> R.string.transfer_state_failed
            "canceled" -> R.string.transfer_cancelled
            else -> R.string.transfer_state_running
        }
        val state: RowText = if (t.error.isBlank()) {
            RowText.Res(labelRes)
        } else {
            RowText.Res(R.string.transfer_c_state_error, listOf(RowText.Res(labelRes), t.error))
        }
        // 保险箱导入/导出是服务端 vault_tasks.json 里的任务,这里只是投影过来看进度:
        // 暂停/恢复/清除都走不到统一任务接口,所以不显示任何按钮。
        val isVault = t.kind == "vault"
        val action = if (isVault) null else when (t.state) {
            "running" -> RowAction.PAUSE
            "paused" -> RowAction.RESUME
            "pending", "failed" -> RowAction.CANCEL
            else -> null
        }
        TransferRowUi(
            key = t.id,
            title = t.title.ifBlank { t.kind },
            icon = RowIcon.TRANSFER,
            iconTone = RowTone.PRIMARY,
            stateTone = RowTone.DIM,
            state = state,
            speedText = if (t.speedBps > 0) SpeedMeter.format(t.speedBps) else "",
            progress = (t.progress * 100).toInt(),
            showProgress = t.state == "running" || t.state == "paused",
            action = action,
            actionText = when (action) {
                RowAction.PAUSE -> RowText.Res(R.string.offline_action_pause)
                RowAction.RESUME -> RowText.Res(R.string.offline_action_resume)
                RowAction.CANCEL -> RowText.Res(R.string.action_cancel)
                else -> null
            },
            secondary = null,
            secondaryText = null,
            clear = if (action == null && !isVault) RowAction.CLEAR else null,
            clearText = if (action == null && !isVault) RowText.Res(R.string.action_clear) else null,
            longPress = null,
        )
        }
    }

    /** 已完成 / 已失败 / 已取消:不再推进,默认不占传输页的版面。 */
    private val FINISHED_STATES = setOf("done", "failed", "canceled")

    /** 上传段:文案与进度由 [com.linnaspro.app.transfer.UploadRows] 算好,这里只决定按钮语义。 */
    fun uploadRows(items: List<UploadInput>): List<TransferRowUi> = items.map { input ->
        val row = input.row
        val done = input.state == UploadService.ST_DONE
        val cancelled = input.state == UploadService.ST_CANCELLED
        val action = when {
            input.state == UploadService.ST_RUNNING || input.state == UploadService.ST_QUEUED ->
                RowAction.PAUSE
            input.state == UploadService.ST_PAUSED ||
                input.state.startsWith(UploadService.ST_FAILED) -> RowAction.RESUME
            else -> null // 已取消 / 已完成:不再有暂停 / 继续,只留删除
        }
        TransferRowUi(
            key = input.id,
            title = row.name,
            icon = RowIcon.DOWNLOAD,
            iconTone = RowTone.PRIMARY,
            stateTone = RowTone.DIM,
            state = RowText.Lit(row.stateText),
            speedText = row.speedText,
            progress = row.pct,
            showProgress = row.showBar,
            action = if (row.showAction) action else null,
            actionText = if (row.showAction && action != null) RowText.Lit(row.actionLabel) else null,
            secondary = null,
            secondaryText = null,
            // 上传行常驻「删除」:进行中/暂停/失败都能删(取消在途 + 清服务端 .part + 移除记录),
            // 完成态保持原来的「清除」。以前只有完成态才有按钮,用户看到进行中只有「暂停」。
            clear = if (done) RowAction.CLEAR else RowAction.DELETE,
            clearText = if (done) RowText.Res(R.string.action_clear) else RowText.Res(R.string.action_delete),
            longPress = null,
        )
    }

    /**
     * 离线缓存段。
     *
     * @param speeds 与 items 一一对应的速度文案(由控制器用 SpeedMeter 采样后传入)
     * @param treeName 另存目标目录名(空串 = 还没选过,文案回退到默认目录名)
     */
    fun offlineRows(
        items: List<OfflineStore.Item>,
        speeds: List<String>,
        treeName: String,
    ): List<TransferRowUi> = items.mapIndexed { index, o ->
        val pct = o.percent
        val state: RowText = when (o.status) {
            OfflineStore.ST_QUEUED -> RowText.Res(R.string.offline_status_queued)
            OfflineStore.ST_DOWNLOADING -> RowText.Res(R.string.transfer_c_caching, listOf(pct))
            OfflineStore.ST_PAUSED -> RowText.Res(R.string.transfer_c_paused_pct, listOf(pct))
            OfflineStore.ST_DONE -> if (o.savedUri.isNotBlank()) {
                RowText.Res(R.string.transfer_c_cached_saved, listOf(folderArg(treeName)))
            } else {
                RowText.Res(R.string.ui_cached_playable_only_in_this)
            }
            else -> RowText.Res(R.string.transfer_c_failed, listOf(o.msg))
        }
        val action = when (o.status) {
            OfflineStore.ST_DONE -> RowAction.OPEN
            OfflineStore.ST_PAUSED -> RowAction.RESUME
            OfflineStore.ST_FAILED -> RowAction.RETRY
            else -> RowAction.PAUSE
        }
        val actionText = when (action) {
            RowAction.OPEN -> RowText.Res(R.string.ui_open)
            RowAction.RESUME -> RowText.Res(R.string.ui_continue)
            RowAction.RETRY -> RowText.Res(R.string.offline_action_retry)
            else -> RowText.Res(R.string.offline_action_pause)
        }
        val canSaveAs = o.status == OfflineStore.ST_DONE && o.savedUri.isBlank()
        TransferRowUi(
            key = o.vpath,
            title = o.name,
            icon = RowIcon.DOWNLOAD,
            iconTone = RowTone.DIM,
            stateTone = when (o.status) {
                OfflineStore.ST_DONE -> RowTone.SUCCESS
                OfflineStore.ST_FAILED -> RowTone.DANGER
                else -> RowTone.PRIMARY
            },
            state = state,
            speedText = speeds.getOrElse(index) { "" },
            progress = pct,
            showProgress = o.status != OfflineStore.ST_DONE,
            action = action,
            actionText = actionText,
            secondary = if (canSaveAs) RowAction.SAVE_AS else null,
            secondaryText = if (canSaveAs) RowText.Res(R.string.transfer_save_as) else null,
            clear = RowAction.REMOVE,
            clearText = if (o.status == OfflineStore.ST_DONE) {
                RowText.Res(R.string.transfer_c_remove)
            } else {
                RowText.Res(R.string.action_cancel)
            },
            longPress = RowAction.REMOVE,
        )
    }

    /**
     * 下载段(按 createdAt 倒序,控制器传入的顺序即展示顺序)。
     *
     * @param speeds 与 items 一一对应的速度文案
     * @param treeName 目标 SAF 目录名(空串 = 应用私有目录 / 未选择)
     */
    fun downloadRows(
        items: List<TransferStore.Item>,
        speeds: List<String>,
        treeName: String,
    ): List<TransferRowUi> = items.mapIndexed { index, d ->
        val detail = bytesDetail(d.done, d.total)
        val state: RowText = when (d.state) {
            TransferStore.ST_DONE -> RowText.Join(
                listOf(
                    RowText.Res(R.string.ui_saved),
                    if (d.localUri.startsWith("content:")) {
                        folderArg(treeName, R.string.ui_selected_folder)
                    } else {
                        RowText.Res(R.string.ui_app_private_folder)
                    },
                    RowText.Lit(" · " + d.fileName),
                ),
            )
            TransferStore.ST_FAILED -> RowText.Res(R.string.transfer_c_failed_tight, listOf(d.error))
            TransferStore.ST_CANCELLED -> RowText.Res(R.string.ui_cancelled)
            TransferStore.ST_PAUSED -> RowText.Join(
                listOf(
                    RowText.Res(R.string.transfer_c_paused_pct, listOf(d.percent)),
                    RowText.Lit(detail),
                ),
            )
            TransferStore.ST_QUEUED -> RowText.Res(R.string.ui_queued)
            else -> RowText.Join(
                listOf(RowText.Lit("${d.percent}%"), RowText.Lit(detail)),
            )
        }
        val action = when (d.state) {
            TransferStore.ST_DONE -> RowAction.OPEN
            TransferStore.ST_PAUSED, TransferStore.ST_FAILED -> RowAction.RESUME
            TransferStore.ST_CANCELLED -> null
            else -> RowAction.PAUSE
        }
        val pct = if (d.total > 0 && d.state != TransferStore.ST_DONE) d.percent else 100
        val done = d.state == TransferStore.ST_DONE
        TransferRowUi(
            key = d.id,
            title = d.title,
            icon = if (d.kind == "upload") RowIcon.UPLOAD else RowIcon.DOWNLOAD,
            iconTone = RowTone.PRIMARY,
            stateTone = RowTone.DIM,
            state = state,
            speedText = speeds.getOrElse(index) { "" },
            progress = pct,
            showProgress = !done,
            action = action,
            actionText = when (action) {
                RowAction.OPEN -> RowText.Res(R.string.ui_open)
                RowAction.RESUME -> RowText.Res(R.string.ui_continue)
                RowAction.PAUSE -> RowText.Res(R.string.offline_action_pause)
                else -> null
            },
            secondary = null,
            secondaryText = null,
            clear = if (done) RowAction.DELETE else RowAction.CANCEL,
            clearText = if (done) {
                RowText.Res(R.string.transfer_c_delete)
            } else {
                RowText.Res(R.string.action_cancel)
            },
            longPress = RowAction.DELETE,
        )
    }

    /** 详细进度后缀:` · 5.0 MB / 100.0 MB`(总大小未知时为空)。 */
    fun bytesDetail(done: Long, total: Long): String =
        if (total > 0) " · ${TransferFormat.size(done)} / ${TransferFormat.size(total)}" else ""

    /** 另存目录名:用户选过就用目录名,否则回退到默认目录文案(离线缓存口径)。 */
    private fun folderArg(treeName: String): RowText =
        if (treeName.isBlank()) RowText.Res(R.string.download_dir_default) else RowText.Lit(treeName)

    /** 下载口径的目录回退文案不同(未选择时是「所选文件夹」)。 */
    private fun folderArg(treeName: String, fallback: Int): RowText =
        if (treeName.isBlank()) RowText.Res(fallback) else RowText.Lit(treeName)
}
