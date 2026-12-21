// media3 的 @UnstableApi 是 Java 的 @RequiresOptIn:编译期由下面的 @file:OptIn 约束,
// 而 lint 的 UnsafeOptInUsageError 只认 Java 注解,故在同一文件显式抑制,避免假错误。
@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")

package com.linnaspro.app.player

import com.linnaspro.app.ui.errtext.ErrorText

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.PlayerController
import com.linnaspro.app.R
import com.linnaspro.app.isVaultAudioKey
import com.linnaspro.app.isVaultVpath
import com.linnaspro.app.LinNasProClient
import com.linnaspro.app.ServerConfig
import com.linnaspro.app.dismissPlayerSheets
import com.linnaspro.app.logicalDuration
import com.linnaspro.app.logicalPosition
import com.linnaspro.app.prepareMedia
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.player.OptionBorder
import com.linnaspro.app.ui.player.OptionFill
import com.linnaspro.app.ui.player.PlayerSheetCard
import com.linnaspro.app.ui.player.PlayerUiState
import com.linnaspro.app.ui.player.SheetHeader
import com.linnaspro.app.ui.player.TextDim
import com.linnaspro.app.ui.player.TextStrong
import com.linnaspro.app.ui.sheet.SheetDragState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** 用户选过的清晰度档位(本机 uiPrefs 记住;按服务端可用列表再校验)。 */
internal const val PREF_QUALITY_PROFILE = "player_quality_profile"

/**
 * 是否为「纯滤镜档」:保留源分辨率、只烧录滤镜的转码档(preset-* 预设 / filter-* 用户滤镜)。
 * 优先用服务端下发的 kind;旧服务端没有该字段时按「无分辨率上限 + 带滤镜」兜底。
 */
internal fun isFilterOnlyProfile(profile: PublicProfile?): Boolean {
    if (profile == null) return false
    if (profile.kind == "filter") return true
    if (profile.kind == "clarity") return false
    return profile.clarity.mode == "transcode" &&
        profile.clarity.maxWidth == 0 &&
        profile.clarity.maxHeight == 0 &&
        profile.filters.isNotEmpty()
}

/**
 * 清晰度菜单列表过滤:只展示可用且启用的「清晰度」档位(剔除纯滤镜档),并去掉重复 id。
 * 顺序保持服务端下发顺序(与 Web / 服务端配置一致)。
 */
internal fun qualityMenuProfiles(profiles: List<PublicProfile>): List<PublicProfile> =
    profiles.filter {
        it.id.isNotBlank() && it.id != "null" && it.enabled && it.available && !isFilterOnlyProfile(it)
    }
        .distinctBy { it.id }

/** 初始 / 回退档位:本机记忆 → 服务端默认 → 第一个可用;都不行返回 empty。 */
internal fun resolveQualityProfile(
    profiles: List<PublicProfile>,
    preferredId: String,
    defaultId: String,
): String {
    val menu = qualityMenuProfiles(profiles)
    if (menu.isEmpty()) return ""
    if (preferredId.isNotBlank() && menu.any { it.id == preferredId }) return preferredId
    if (defaultId.isNotBlank() && menu.any { it.id == defaultId }) return defaultId
    return menu.first().id
}

/** 切档时保留播放位置:把当前逻辑位置夹到 [0, duration](时长未知时只做非负保护)。 */
internal fun qualitySwitchPosition(positionMs: Long, durationMs: Long): Long {
    val p = positionMs.coerceAtLeast(0L)
    return if (durationMs > 0) p.coerceAtMost(durationMs) else p
}

/** 当前选中档位的展示名;未选或列表未加载时回退到给定文案(如「自动」)。 */
internal fun qualityProfileLabel(
    profiles: List<PublicProfile>,
    profileId: String,
    fallback: String,
): String = profiles.firstOrNull { it.id == profileId }?.label?.takeIf { it.isNotBlank() } ?: fallback

/** 服务端错误码 → 本地化文案资源。 */
@StringRes
internal fun qualityErrorRes(code: String): Int = when (code) {
    "profile_not_found" -> R.string.player_quality_error_not_found
    "profile_disabled" -> R.string.player_quality_error_disabled
    "profile_not_applicable" -> R.string.player_quality_error_not_applicable
    "superres_disabled", "superres_unavailable" -> R.string.player_quality_error_superres
    else -> R.string.player_quality_error_generic
}

/** 服务端 GET /api/quality/available?client=android;失败返回 null(不打扰播放)。 */
internal fun LinNasProClient.qualityAvailable(): QualityAvailable? = try {
    QualityAvailable.parse(get("/api/quality/available", mapOf("client" to "android")))
} catch (_: Exception) {
    null
}

/** 激活档位的返回:成功带服务端响应,失败带稳定错误码(profile_not_found 等)。 */
internal sealed interface QualityActivateResult {
    data class Ok(val response: ActivateResponse) : QualityActivateResult
    data class Error(val code: String, val message: String) : QualityActivateResult
}

/** 激活请求体(纯函数便于单测):只含 vpath/profileId/client,令牌只走 X-Token 头。 */
internal fun qualityActivateBody(vpath: String, profileId: String): String = JSONObject()
    .put("vpath", vpath)
    .put("profileId", profileId)
    .put("client", "android")
    .toString()

/**
 * POST /api/quality/activate(登录态,令牌走 X-Token 头,绝不进 URL/日志)。
 * 请求体 {vpath, profileId, client:"android"} —— 与服务端契约一致。
 */
internal fun LinNasProClient.activateQuality(vpath: String, profileId: String): QualityActivateResult {
    return try {
        val body = qualityActivateBody(vpath, profileId)
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder()
            .url(url("/api/quality/activate"))
            .post(body)
            .withSession()
            .build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string() ?: ""
            if (!resp.isSuccessful) {
                val o = runCatching { JSONObject(text) }.getOrNull()
                val code = o?.optString("code").orEmpty()
                val msg = o?.optString("error").orEmpty().ifBlank { "HTTP ${resp.code}" }
                QualityActivateResult.Error(code, msg)
            } else {
                val parsed = ActivateResponse.parse(text)
                if (parsed != null) {
                    QualityActivateResult.Ok(parsed)
                } else {
                    QualityActivateResult.Error("", "invalid response")
                }
            }
        }
    } catch (e: Exception) {
        QualityActivateResult.Error("", ErrorText.reason(e))
    }
}

/** 档位是否需要走服务端画质管线(clarity=transcode,或 direct 但带滤镜/锐化);与 server profileNeedsQualityPipeline 一致。 */
internal fun qualityProfileNeedsPipeline(profile: PublicProfile?): Boolean {
    if (profile == null || profile.id == "original") return false
    return profile.clarity.mode == "transcode" ||
        profile.filters.isNotEmpty() ||
        profile.superRes.mode == "sharpen"
}

/** 当前档位 id(包含 original):显式传 profile 才能覆盖服务端默认档;空 = 尚未解析,旧行为。 */
internal fun PlayerController.qualityStreamProfileId(): String = qualityProfileId

/** 换集 / 非虚拟路径时重置画质档位状态,避免上一集的档位与切换错误串到新集。 */
internal fun PlayerController.resetQualityForPlayback() {
    qualityProfileId = "original"
    qualityProfileTranscode = false
    uiState.qualityProfiles = emptyList()
    uiState.qualityDefaultProfile = ""
    uiState.qualityProfileId = ""
    uiState.quality = context.getString(R.string.player_quality_auto)
    uiState.qualityLoading = false
    uiState.qualityError = ""
    uiState.qualitySwitchingTo = ""
    uiState.qualitySwitchError = ""
    uiState.vaultExportPercent = -1
    uiState.vaultExportNote = ""
    // T08:换集时清掉上一集的滤镜参数、应用状态与弱网提示标记。
    uiState.filterParams = defaultFilterParams()
    uiState.filterApplying = false
    uiState.filterError = ""
    uiState.filterRequestId += 1
    uiState.lowDataHintShown = false
}

/** 播放页绑定后异步拉取档位列表;失败时保持旧播放行为,不阻塞起播。 */
internal fun PlayerController.loadQualityProfiles() {
    val vp = playbackKey
    // 保险箱视频(vault:键)同样接入清晰度/滤镜:切到非原画时由 prepareMediaEx 走临时源转码。
    val vaultVideo = isVaultVpath(vp) && !isVaultAudioKey(vp)
    if (!vp.startsWith("/") && !vaultVideo) {
        resetQualityForPlayback()
        return
    }
    if (uiState.qualityLoading) return
    uiState.qualityLoading = true
    uiState.qualityError = ""
    host.scope.launch {
        val available = withContext(Dispatchers.IO) {
            runCatching { client.qualityAvailable() }.getOrNull()
        }
        if (playbackKey != vp) return@launch
        uiState.qualityLoading = false
        if (available == null) {
            uiState.qualityError = context.getString(R.string.player_quality_error_load)
            return@launch
        }
        uiState.qualityProfiles = available.profiles
        uiState.qualityDefaultProfile = available.defaultProfile
        // T08:深链 EXTRA_URL 的 profile 参数优先(仅当该档位在可用列表里);
        val deepLink = deepLinkProfileId(activity.intent.getStringExtra(PlayerController.EXTRA_URL))
        val deepPreferred = qualityMenuProfiles(available.profiles)
            .firstOrNull { it.id == deepLink }?.id.orEmpty()
        // 局域网自动原画(2.4.105):不再把记忆的转码档位自动套到每个视频上——
        // 局域网带宽足够直连,自动转码反而让起播变慢并吃服务端 CPU/GPU;
        // 记忆偏好仍保留,换到外网 / 手动在清晰度菜单选择时照常生效。
        val lan = isLanServerUrl(ServerConfig.baseUrl)
        val rememberedRaw = qualityProfileId.takeIf { it.isNotBlank() && it != "original" }
            ?: uiPrefs.getString(PREF_QUALITY_PROFILE, "").orEmpty()
        // 纯滤镜档不参与清晰度记忆,避免下一集/启动时被当成默认清晰度。
        val remembered = rememberedRaw.takeIf { id ->
            id.isNotBlank() && available.profiles.none { it.id == id && isFilterOnlyProfile(it) }
        }.orEmpty()
        val preferred = qualityInitialPreferred(deepPreferred, remembered, lan)
        val initial = resolveQualityProfile(available.profiles, preferred, available.defaultProfile)
        if (initial.isNotBlank()) {
            val changed = initial != qualityProfileId
            val wasPlaying = player?.playWhenReady ?: true
            applyQualitySelection(initial, available.profiles)
            maybeSuggestLowData(initial, available.profiles)
            if (lan && deepPreferred.isBlank() && initial == "original" &&
                remembered.isNotBlank() && remembered != "original" && !uiState.qualityLanHintShown
            ) {
                uiState.qualityLanHintShown = true
                val label = qualityProfileLabel(available.profiles, remembered, remembered)
                toast(context.getString(R.string.ui_quality_lan_original_hint, label))
            }
            // 档位变化(含回退到原画)时按当前逻辑位置重载一次流,不丢进度也不改变播放/暂停状态。
            if (changed) {
                val pos = qualitySwitchPosition(logicalPosition(), logicalDuration())
                prepareMedia(vp, pos, currentSubtitleUrl, ignoreLocal = initial != "original", autoPlay = wasPlaying)
            }
        }
    }
}

/**
 * 当前服务端地址是否在局域网内(私有 IPv4 / 回环 / .local / IPv6 链路本地与 ULA)。
 * 只用于「局域网默认原画」策略,不参与鉴权;解析失败按非局域网处理(保守走原逻辑)。
 */
internal fun isLanServerUrl(base: String): Boolean {
    val raw = base.trim()
    if (raw.isEmpty()) return false
    val host = try {
        val uri = java.net.URI(if (raw.contains("://")) raw else "http://$raw")
        uri.host?.lowercase().orEmpty().trim('[', ']')
    } catch (_: Exception) {
        return false
    }
    if (host.isEmpty()) return false
    if (host == "localhost" || host.endsWith(".local") || host.endsWith(".lan")) return true
    if (host.contains(':')) {
        // IPv6:链路本地 fe80::/10 与唯一本地 fc00::/7
        return host.startsWith("fe80:") || host.startsWith("fc") || host.startsWith("fd")
    }
    val parts = host.split('.')
    if (parts.size != 4) return false
    val a = parts[0].toIntOrNull() ?: return false
    val b = parts[1].toIntOrNull() ?: return false
    if (parts.any { it.isEmpty() || (it.toIntOrNull() ?: -1) !in 0..255 }) return false
    return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31)
}

/**
 * 初始清晰度档位选择(纯函数便于单测):
 *  - 深链显式指定的档位永远优先;
 *  - 局域网内无论记忆偏好是什么,都先用原画(避免每个视频都被自动转码);
 *  - 外网沿用记忆的档位;返回空串表示交给服务端默认档。
 */
internal fun qualityInitialPreferred(deepPreferred: String, remembered: String, lan: Boolean): String {
    if (deepPreferred.isNotBlank()) return deepPreferred
    if (lan) return "original"
    return remembered.takeIf { it.isNotBlank() && it != "original" } ?: ""
}

/** 把选中的档位写入控制器状态、UI 文案与本地偏好。 */
internal fun PlayerController.applyQualitySelection(profileId: String, profiles: List<PublicProfile>) {
    val profile = profiles.firstOrNull { it.id == profileId }
    qualityProfileId = profileId
    qualityProfileTranscode = qualityProfileNeedsPipeline(profile)
    uiState.qualityProfileId = profileId
    val fallback = if (profileId == "original") {
        context.getString(R.string.player_quality_original)
    } else {
        context.getString(R.string.player_quality_auto)
    }
    // 纯滤镜档保留源分辨率,清晰度仍按原画显示,不让底栏清晰度胶囊冒出滤镜名。
    val clarityLabel = if (isFilterOnlyProfile(profile)) {
        qualityProfileLabel(profiles, "original", context.getString(R.string.player_quality_original))
    } else {
        qualityProfileLabel(profiles, profileId, fallback)
    }
    uiState.quality = clarityLabel
}

/**
 * 用户手动切档:先激活(POST /api/quality/activate),成功后记录当前位置并换流。
 * 切档过程中忽略重复点击;若期间换集/退出则丢弃结果,避免把新视频顶掉。
 */
internal fun PlayerController.pickQualityProfile(profileId: String) {
    val profiles = uiState.qualityProfiles
    val profile = qualityMenuProfiles(profiles).firstOrNull { it.id == profileId } ?: return
    val vp = playbackKey
    // 保险箱视频同样允许手动切档(普通视频以 / 开头,保险箱用 vault: 前缀)。
    val vaultVideo = isVaultVpath(vp) && !isVaultAudioKey(vp)
    if ((!vp.startsWith("/") && !vaultVideo) || uiState.qualitySwitchingTo.isNotBlank() || uiState.filterApplying) return
    if (profileId == qualityProfileId) return
    val wasPlaying = player?.playWhenReady ?: true
    uiState.qualitySwitchingTo = profileId
    uiState.qualitySwitchError = ""
    host.scope.launch {
        val result = withContext(Dispatchers.IO) {
            runCatching { client.activateQuality(vp, profileId) }.getOrNull()
        }
        if (playbackKey != vp) {
            if (uiState.qualitySwitchingTo == profileId) uiState.qualitySwitchingTo = ""
            return@launch
        }
        when (result) {
            is QualityActivateResult.Ok -> {
                if (!result.response.available) {
                    if (uiState.qualitySwitchingTo == profileId) uiState.qualitySwitchingTo = ""
                    uiState.qualitySwitchError = context.getString(qualityErrorRes("profile_not_applicable"))
                    return@launch
                }
                if (uiState.qualitySwitchingTo == profileId) uiState.qualitySwitchingTo = ""
                uiPrefs.edit().putString(PREF_QUALITY_PROFILE, profileId).apply()
                applyQualitySelection(profileId, profiles)
                maybeSuggestLowData(profileId, profiles)
                dismissPlayerSheets()
                // 局域网内手动选了要转码的档位:明确提示可能变慢,可随时切回原画。
                if (isLanServerUrl(ServerConfig.baseUrl) && qualityProfileNeedsPipeline(profile)) {
                    toast(context.getString(R.string.ui_quality_lan_transcode_hint))
                }
                // 保持进度与播放/暂停状态:激活期间用户 seek 的位置以此刻为准。
                val pos = qualitySwitchPosition(logicalPosition(), logicalDuration())
                prepareMedia(vp, pos, currentSubtitleUrl, ignoreLocal = profileId != "original", autoPlay = wasPlaying)
                if (result.response.note.isNotBlank() && result.response.note != profile.note) {
                    toast(result.response.note)
                }
            }
            is QualityActivateResult.Error -> {
                if (uiState.qualitySwitchingTo == profileId) uiState.qualitySwitchingTo = ""
                uiState.qualitySwitchError = context.getString(qualityErrorRes(result.code))
            }
            null -> {
                if (uiState.qualitySwitchingTo == profileId) uiState.qualitySwitchingTo = ""
                uiState.qualitySwitchError = context.getString(R.string.player_quality_switch_failed)
            }
        }
    }
}

/** 竖屏清晰度底部弹层。 */
@Composable
internal fun QualitySheet(
    ui: PlayerUiState,
    bottomInsetPx: Int = 0,
    drag: SheetDragState? = null,
    onPick: (String) -> Unit,
    onRetry: () -> Unit,
    onClose: () -> Unit,
) {
    PlayerSheetCard(bottomInsetPx, drag = drag) {
        SheetHeader(stringResource(R.string.player_quality_title), onClose)
        QualitySections(ui, onPick, onRetry)
    }
}

/** 竖屏玻璃卡与横屏右侧面板共用的清晰度列表内容。 */
@Composable
internal fun ColumnScope.QualitySections(
    ui: PlayerUiState,
    onPick: (String) -> Unit,
    onRetry: () -> Unit,
) {
    val entries = qualityMenuProfiles(ui.qualityProfiles)
    val maxHeight = LocalConfiguration.current.screenHeightDp.dp * 0.62f
    when {
        ui.qualityLoading && entries.isEmpty() -> QualityHint(stringResource(R.string.player_quality_loading))
        ui.qualityError.isNotBlank() && entries.isEmpty() -> {
            QualityHint(ui.qualityError)
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.player_quality_retry),
                color = TextStrong,
                fontSize = LinNasType.BODY.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, OptionBorder, RoundedCornerShape(12.dp))
                    .clickable(onClick = onRetry)
                    .padding(horizontal = 18.dp, vertical = 8.dp),
            )
        }
        entries.isEmpty() -> QualityHint(stringResource(R.string.player_quality_empty))
        else -> Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = maxHeight)
                .verticalScroll(rememberScrollState())
                .padding(top = 4.dp, bottom = 8.dp),
        ) {
            // 当前档位摘要:菜单顶部固定显示正在播放的档位,切档中也能看到目标。
            val activeLabel = qualityMenuProfiles(entries)
                .firstOrNull { it.id == ui.qualityProfileId }?.label
                ?: ui.quality.ifBlank { stringResource(R.string.player_quality_original) }
            Text(
                text = stringResource(R.string.player_quality_current_summary, activeLabel),
                color = TextDim,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
            entries.forEach { profile ->
                QualityOptionRow(
                    profile = profile,
                    selected = profile.id == ui.qualityProfileId,
                    switching = profile.id == ui.qualitySwitchingTo,
                    enabled = ui.qualitySwitchingTo.isBlank(),
                    onClick = { onPick(profile.id) },
                )
            }
        }
    }
    if (ui.qualitySwitchError.isNotBlank()) {
        Text(
            text = ui.qualitySwitchError,
            color = TextDim,
            fontSize = LinNasType.CAPTION.sp,
            modifier = Modifier.padding(start = 16.dp, top = 6.dp, end = 16.dp, bottom = 4.dp),
        )
    }
}

@Composable
private fun QualityHint(text: String) {
    Text(
        text = text,
        color = TextDim,
        fontSize = LinNasType.BODY_SMALL.sp,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 18.dp),
    )
}

/** 单选档位行:名称 + 服务端 note(两行截断);选中态沿用播放器玻璃样式。 */
@Composable
private fun QualityOptionRow(
    profile: PublicProfile,
    selected: Boolean,
    switching: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val colors = LocalLinNasColors.current
    val shape = RoundedCornerShape(14.dp)
    val tags = buildList {
        if (profile.superRes.mode == "sharpen") add(stringResource(R.string.player_quality_tag_sharpen))
        if (profile.burnEnabled) add(stringResource(R.string.player_quality_tag_burn))
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, top = 3.dp, end = 12.dp, bottom = 3.dp)
            .clip(shape)
            .background(if (selected) colors.primary.copy(alpha = 0.14f) else OptionFill)
            .then(if (selected) Modifier.border(1.dp, colors.primary.copy(alpha = 0.6f), shape) else Modifier.border(1.dp, OptionBorder, shape))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 单选指示点:选中态主色实心 + 外圈,未选中空心描边。
            Box(
                Modifier
                    .size(18.dp)
                    .clip(RoundedCornerShape(percent = 50))
                    .background(if (selected) colors.primary else androidx.compose.ui.graphics.Color.Transparent)
                    .then(if (selected) Modifier else Modifier.border(1.5.dp, TextDim, RoundedCornerShape(percent = 50))),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(
                        Modifier
                            .size(6.dp)
                            .clip(RoundedCornerShape(percent = 50))
                            .background(colors.onPrimary),
                    )
                }
            }
            Text(
                text = profile.label,
                color = if (selected) colors.primary else TextStrong,
                fontSize = LinNasType.BODY.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 10.dp),
            )
            if (switching) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.player_quality_switching),
                    color = TextDim,
                    fontSize = LinNasType.CAPTION.sp,
                    maxLines = 1,
                )
            }
        }
        if (tags.isNotEmpty()) {
            Text(
                text = tags.joinToString(" · "),
                color = TextDim,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 1,
                modifier = Modifier.padding(start = 28.dp, top = 3.dp),
            )
        }
        if (profile.note.isNotBlank()) {
            Text(
                text = profile.note,
                color = TextDim,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 28.dp, top = 3.dp),
            )
        }
    }
}
