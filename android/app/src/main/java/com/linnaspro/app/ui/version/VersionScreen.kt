package com.linnaspro.app.ui.version

import androidx.compose.runtime.mutableLongStateOf

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubAction
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.SubKV
import com.linnaspro.app.ui.common.SubNote
import com.linnaspro.app.ui.common.SubSection
import com.linnaspro.app.ui.common.SubSwitch

/** 检查更新页的状态。 */
internal enum class VersionPhase { IDLE, CHECKING, AVAILABLE, DOWNLOADING, PAUSED, UP_TO_DATE, ERROR }

/** 服务端 `/api/app/version` 描述的一版可安装包。 */
internal data class ServerVer(
    val code: Long,
    val name: String,
    val url: String,
    val notes: String,
    /** APK 的 SHA-256(服务端清单给出时才有);用于下载后逐字节校验。 */
    val sha256: String = "",
    /** 历史版本日志:[{version,notes:[...]}];旧服务端没有该字段时为空。 */
    val history: List<Pair<String, List<String>>> = emptyList(),
    /** 更新来源:local（本机 release）/ github（GitHub Release）；旧服务端为空。 */
    val source: String = "",
    /** 服务端附带的说明(例如为何回退失败/权限不足);旧服务端为空。 */
    val message: String = "",
    /** 更新通道所用 GitHub 仓库(owner/name);旧服务端为空。 */
    val repo: String = "",
)

/** 检查更新页的界面状态(Activity 持有,Composable 只读)。 */
internal class VersionUiState {
    var phase by mutableStateOf(VersionPhase.IDLE)
    var localLine by mutableStateOf("")
    var localCode by mutableLongStateOf(0L)
    var localName by mutableStateOf("")
    var serverLine by mutableStateOf("")
    var statusLine by mutableStateOf("")
    var channelLine by mutableStateOf("")
    var progress by mutableStateOf<Float?>(null)
    var remote by mutableStateOf<ServerVer?>(null)
    var errorLine by mutableStateOf("")
    /** GitHub 通道权限不足时的引导文案与设置页链接;空串表示不显示引导。 */
    var guideLine by mutableStateOf("")
    var guideUrl by mutableStateOf("")
    /** 后台更新检查设置（由 UpdateSettingsStore 读写）。 */
    var bgEnabled by mutableStateOf(true)
    var bgIntervalHours by mutableIntStateOf(12)
    var bgWifiOnly by mutableStateOf(false)
    var bgNotify by mutableStateOf(true)
}

/** 按版本名比较形如 2.4.154 的语义版本;解析失败时返回 0。 */
internal fun compareVersionNames(a: String, b: String): Int {
    val asA = a.trim().split(".")
    val asB = b.trim().split(".")
    val n = maxOf(asA.size, asB.size)
    for (i in 0 until n) {
        val x = asA.getOrNull(i)?.toIntOrNull() ?: 0
        val y = asB.getOrNull(i)?.toIntOrNull() ?: 0
        if (x != y) return if (x > y) 1 else -1
    }
    return 0
}

/** 判断远端是否比本机新:双方都有 versionCode 时以它为准,否则按版本名比较(GitHub 回退缺清单时)。 */
internal fun isRemoteNewer(localName: String, localCode: Long, remote: ServerVer): Boolean {
    if (remote.code > 0 && localCode > 0) return remote.code > localCode
    if (remote.code > 0) return true
    return localName.isNotBlank() && compareVersionNames(remote.name, localName) > 0
}

/**
 * 检查更新页正文。纯展示 + 回调,不持网络/文件逻辑,
 * 所有动作由 Activity 传入(便于在 ComposeTestKit 里直接测这一屏)。
 */
@Composable
internal fun VersionScreen(
    ui: VersionUiState,
    apkDirectUrl: String,
    onCheck: () -> Unit,
    onShare: () -> Unit,
    onDownload: (ServerVer) -> Unit,
    onOpenWeb: () -> Unit,
    onCopyLink: () -> Unit,
    onOpenGuide: () -> Unit = {},
    onPauseDownload: () -> Unit = {},
    onResumeDownload: () -> Unit = {},
    onCancelDownload: () -> Unit = {},
    onBgEnabledChange: (Boolean) -> Unit = {},
    onBgIntervalChange: (Int) -> Unit = {},
    onBgWifiOnlyChange: (Boolean) -> Unit = {},
    onBgNotifyChange: (Boolean) -> Unit = {},
) {
    SubColumn {
        val ph = ui.phase
        SubSection(stringResource(R.string.vc_title))
        SubCard {
            SubKV(stringResource(R.string.vc_local_version), ui.localLine)
            SubKV(
                stringResource(R.string.vc_server_version),
                ui.serverLine.ifBlank { stringResource(R.string.vc_read_failed) },
            )
            SubKV(stringResource(R.string.vc_update_channel), ui.channelLine.ifBlank { stringResource(R.string.vc_channel_local) })
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.weight(1f)) {
                SubAction(text = stringResource(R.string.vc_check_update), primary = true, onClick = onCheck)
            }
            Box(Modifier.weight(1f)) {
                SubAction(stringResource(R.string.vc_share_apk_short), onClick = onShare)
            }
        }
        when (ph) {
            VersionPhase.CHECKING -> SubNote(stringResource(R.string.vc_checking))

            VersionPhase.AVAILABLE -> {
                val v = ui.remote
                if (v != null) {
                    SubSection(stringResource(R.string.vc_new_version))
                    SubCard {
                        SubKV(
                            stringResource(R.string.vc_new_version),
                            stringResource(R.string.vc_version_line, v.name, v.code),
                        )
                        if (v.url.isNotBlank()) {
                            SubAction(
                                text = stringResource(R.string.vc_download_install),
                                primary = true,
                            ) { onDownload(v) }
                        } else {
                            SubNote(stringResource(R.string.vc_no_download_url))
                        }
                        SubAction(stringResource(R.string.vc_open_web_update), onClick = onOpenWeb)
                        if (apkDirectUrl.isNotBlank()) {
                            SubNote(stringResource(R.string.vc_direct_link, apkDirectUrl))
                            SubAction(stringResource(R.string.vc_copy_link), onClick = onCopyLink)
                        }
                    }
                }
            }

            VersionPhase.DOWNLOADING -> {
                DownloadProgress(ui.progress)
                SubNote(ui.statusLine)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.weight(1f)) {
                        SubAction(stringResource(R.string.vc_pause_download), onClick = onPauseDownload)
                    }
                    Box(Modifier.weight(1f)) {
                        SubAction(stringResource(R.string.vc_cancel_download), onClick = onCancelDownload)
                    }
                }
            }

            VersionPhase.PAUSED -> {
                DownloadProgress(ui.progress)
                SubNote(ui.statusLine)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(Modifier.weight(1f)) {
                        SubAction(stringResource(R.string.vc_resume_download), primary = true, onClick = onResumeDownload)
                    }
                    Box(Modifier.weight(1f)) {
                        SubAction(stringResource(R.string.vc_cancel_download), onClick = onCancelDownload)
                    }
                }
            }

            VersionPhase.UP_TO_DATE -> SubNote(ui.statusLine)

            VersionPhase.ERROR -> {
                SubNote(ui.errorLine)
                SubAction(stringResource(R.string.vc_check_update), onClick = onCheck)
            }
            VersionPhase.IDLE -> Unit
        }
        if (ui.guideLine.isNotBlank()) {
            SubSection(stringResource(R.string.vc_github_guide_title))
            SubCard {
                SubNote(ui.guideLine)
                if (ui.guideUrl.isNotBlank()) {
                    SubAction(stringResource(R.string.vc_open_github_settings), onClick = onOpenGuide)
                }
            }
        }
        SubSection(stringResource(R.string.vc_bg_title))
        SubCard {
            SubSwitch(
                title = stringResource(R.string.vc_bg_check),
                subtitle = stringResource(R.string.vc_bg_check_sub),
                checked = ui.bgEnabled,
                onCheckedChange = onBgEnabledChange,
            )
            if (ui.bgEnabled) {
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(
                        text = stringResource(R.string.vc_bg_interval),
                        fontSize = LinNasType.BODY_SMALL.sp,
                        color = LocalLinNasColors.current.text,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(6.dp))
                    IntervalChips(selected = ui.bgIntervalHours, onSelect = onBgIntervalChange)
                }
                SubSwitch(
                    title = stringResource(R.string.vc_bg_wifi),
                    subtitle = stringResource(R.string.vc_bg_wifi_sub),
                    checked = ui.bgWifiOnly,
                    onCheckedChange = onBgWifiOnlyChange,
                )
                SubSwitch(
                    title = stringResource(R.string.vc_bg_notify),
                    subtitle = stringResource(R.string.vc_bg_notify_sub),
                    checked = ui.bgNotify,
                    onCheckedChange = onBgNotifyChange,
                )
            }
        }
        SubSection(stringResource(R.string.vc_changelog))
        val ver = ui.remote
        val pending = ver != null && isRemoteNewer(ui.localName, ui.localCode, ver)
        // 待装版本的内容已经在上面的「临时条目」里显示过了,正式日志里就不再重复同一节。
        val hist = ver?.history.orEmpty()
            .filter { !(pending && it.first == ver?.name) }
        // 有待装的新版本时,先在日志区顶部放一条醒目的临时日志(只提醒本版更新内容);
        // 装完以后这条自然变成下方正式更新日志里的一节——服务端清单里它就排在 history 首位。
        if (pending) {
            ver?.let {
                PendingLogCard(it, onDownload)
                Spacer(Modifier.height(10.dp))
            }
        }
        if (hist.isEmpty() && !pending) {
            SubCard {
                SubNote(stringResource(R.string.vc_log_149))
                SubNote(stringResource(R.string.vc_log_148))
                SubNote(stringResource(R.string.vc_log_147))
            }
        } else {
            SubCard {
                // 正式更新日志:每版一节,完整铺开(页面本身可滚,不再做卡片内小滚动区)。
                val rowColors = LocalLinNasColors.current
                Column(Modifier.fillMaxWidth()) {
                    hist.forEachIndexed { idx, (hver, points) ->
                        if (idx > 0) {
                            Spacer(Modifier.height(12.dp))
                            Box(
                                Modifier.fillMaxWidth().height(1.dp)
                                    .background(rowColors.outline.copy(alpha = 0.45f)),
                            )
                            Spacer(Modifier.height(10.dp))
                        }
                        Text(
                            text = "v$hver",
                            fontSize = LinNasType.BODY_SMALL.sp,
                            fontWeight = FontWeight.Bold,
                            color = rowColors.primary,
                        )
                        points.forEach { pt ->
                            Text(
                                text = "· $pt",
                                fontSize = LinNasType.CAPTION.sp,
                                color = rowColors.textDim,
                                modifier = Modifier.padding(top = 3.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 待装版本的要点:优先 notes(发布脚本写入的多行),否则回退到 history 里同名那一节。 */
internal fun pointsOf(v: ServerVer): List<String> {
    val fromNotes = v.notes.split('\n')
        .map { it.trim().trimStart('-', '·').trim() }
        .filter { it.isNotBlank() && !it.matches(Regex("LinNasPro Android [\\d.]+")) }
    if (fromNotes.isNotEmpty()) return fromNotes
    return v.history.firstOrNull { it.first == v.name }?.second.orEmpty()
}

@Composable
private fun DownloadProgress(progress: Float?) {
    val p = progress ?: return
    val colors = LocalLinNasColors.current
    LinearProgressIndicator(
        progress = { p },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        color = colors.primary,
        trackColor = colors.surfaceHigh,
    )
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun IntervalChips(selected: Int, onSelect: (Int) -> Unit) {
    val colors = LocalLinNasColors.current
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        UPDATE_INTERVAL_OPTIONS.forEach { hours ->
            val active = hours == selected
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (active) colors.primary.copy(alpha = 0.18f) else colors.surfaceHigh)
                    .clickable { onSelect(hours) }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.vc_bg_hours, hours),
                    fontSize = LinNasType.CAPTION.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (active) colors.primary else colors.textDim,
                )
            }
        }
    }
}

/** 待更新版本的醒目临时日志:更新前只在这里提醒,装完即并入下方正式日志。 */
@Composable
private fun PendingLogCard(v: ServerVer, onDownload: (ServerVer) -> Unit) {
    val lin = LocalLinNasColors.current
    SubCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(7.dp).clip(RoundedCornerShape(999.dp)).background(lin.primary),
            )
            Text(
                text = stringResource(R.string.vc_pending_title, v.name, v.code),
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.Bold,
                color = lin.primary,
                modifier = Modifier.padding(start = 8.dp),
            )
            Spacer(Modifier.weight(1f))
            Box(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(lin.primary.copy(alpha = 0.14f))
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    text = stringResource(R.string.vc_pending_badge),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = lin.primary,
                )
            }
        }
        Text(
            text = stringResource(R.string.vc_pending_hint),
            fontSize = 11.sp,
            color = lin.textDim,
            modifier = Modifier.padding(top = 4.dp),
        )
        pointsOf(v).forEach { pt ->
            Text(
                text = "· $pt",
                fontSize = 12.sp,
                color = lin.text,
                modifier = Modifier.padding(top = 5.dp),
            )
        }
        if (v.url.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            SubAction(text = stringResource(R.string.vc_download_install), primary = true) { onDownload(v) }
        }
    }
}