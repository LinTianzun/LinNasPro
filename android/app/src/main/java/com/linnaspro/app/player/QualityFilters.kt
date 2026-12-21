// media3 的 @UnstableApi 是 Java 的 @RequiresOptIn:编译期由下面的 @file:OptIn 约束,
// 而 lint 的 UnsafeOptInUsageError 只认 Java 注解,故在同一文件显式抑制,避免假错误。
@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")

package com.linnaspro.app.player

import com.linnaspro.app.ui.errtext.ErrorText

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.annotation.StringRes
import com.linnaspro.app.LinNasProClient
import com.linnaspro.app.PlayerController
import com.linnaspro.app.R
import com.linnaspro.app.isVaultAudioKey
import com.linnaspro.app.isVaultVpath
import com.linnaspro.app.dismissPlayerSheets
import com.linnaspro.app.logicalDuration
import com.linnaspro.app.logicalPosition
import com.linnaspro.app.prepareMedia
import com.linnaspro.app.ui.player.PlayerUiState
import java.net.URLDecoder
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * 滤镜规则 / 预设 / 请求解析(T08):与服务端 quality_profile.go 的 filterRange 及
 * Web qualityFilters.ts 的白名单、区间、预设参数保持一致。
 *
 * 纯函数集中在文件前半段,便于单测;后半段是 API 调用与播放器控制器扩展。
 */

/** 9 种滤镜种类及区间/默认值/步进/名称资源(顺序与 Web FILTER_KINDS 一致)。 */
enum class FilterKind(
    val id: String,
    val min: Double,
    val max: Double,
    val neutral: Double,
    val step: Double,
    @StringRes val labelRes: Int,
) {
    BRIGHTNESS("brightness", 0.0, 2.0, 1.0, 0.05, R.string.player_filter_brightness),
    CONTRAST("contrast", 0.0, 2.0, 1.0, 0.05, R.string.player_filter_contrast),
    SATURATE("saturate", 0.0, 2.0, 1.0, 0.05, R.string.player_filter_saturate),
    GRAYSCALE("grayscale", 0.0, 1.0, 0.0, 0.05, R.string.player_filter_grayscale),
    SEPIA("sepia", 0.0, 1.0, 0.0, 0.05, R.string.player_filter_sepia),
    HUE("hue", -180.0, 180.0, 0.0, 5.0, R.string.player_filter_hue),
    BLUR("blur", 0.0, 20.0, 0.0, 1.0, R.string.player_filter_blur),
    VIGNETTE("vignette", 0.0, 1.0, 0.0, 0.05, R.string.player_filter_vignette),
    SHARPEN("sharpen", 0.0, 2.0, 0.0, 0.05, R.string.player_filter_sharpen);

    companion object {
        /** 白名单有序列表(预览/请求输出顺序按它)。 */
        val ordered: List<FilterKind> = values().toList()

        fun byId(id: String): FilterKind? = values().firstOrNull { it.id == id }
    }
}

/**
 * 滤镜预设:全部由白名单 kind 与合法区间内的值组合而成。
 * 本地内置预设用 nameRes 做多语言;服务端下发的自定义预设(nameRes=0)用 label。
 */
internal data class FilterPreset(
    val id: String,
    @StringRes val nameRes: Int,
    val params: Map<FilterKind, Double>,
    val label: String = "",
)

/** 12 个通用滤镜预设(original + 11 个风格预设)。 */
internal val FILTER_PRESETS: List<FilterPreset> = listOf(
    FilterPreset("original", R.string.player_filter_preset_original, emptyMap()),
    FilterPreset(
        "vivid", R.string.player_filter_preset_vivid,
        mapOf(
            FilterKind.SATURATE to 1.3,
            FilterKind.CONTRAST to 1.08,
            FilterKind.SHARPEN to 0.3,
        ),
    ),
    FilterPreset(
        "warm", R.string.player_filter_preset_warm,
        mapOf(
            FilterKind.BRIGHTNESS to 1.08,
            FilterKind.SATURATE to 1.12,
            FilterKind.SEPIA to 0.15,
            FilterKind.SHARPEN to 0.2,
        ),
    ),
    FilterPreset(
        "film", R.string.player_filter_preset_film,
        mapOf(
            FilterKind.CONTRAST to 1.12,
            FilterKind.SATURATE to 0.85,
            FilterKind.SEPIA to 0.25,
            FilterKind.SHARPEN to 0.2,
        ),
    ),
    FilterPreset(
        "mono", R.string.player_filter_preset_mono,
        mapOf(
            FilterKind.GRAYSCALE to 1.0,
            FilterKind.CONTRAST to 1.15,
            FilterKind.SHARPEN to 0.3,
        ),
    ),
    FilterPreset(
        "soft", R.string.player_filter_preset_soft,
        mapOf(
            FilterKind.BRIGHTNESS to 1.04,
            FilterKind.CONTRAST to 0.96,
            FilterKind.SATURATE to 1.05,
            FilterKind.BLUR to 0.6,
        ),
    ),
    FilterPreset(
        "sharp", R.string.player_filter_preset_sharp,
        mapOf(
            FilterKind.SHARPEN to 0.8,
            FilterKind.CONTRAST to 1.08,
            FilterKind.SATURATE to 1.05,
        ),
    ),
    FilterPreset(
        "cool", R.string.player_filter_preset_cool,
        mapOf(
            FilterKind.HUE to -10.0,
            FilterKind.BRIGHTNESS to 1.03,
            FilterKind.CONTRAST to 1.06,
            FilterKind.SATURATE to 1.1,
        ),
    ),
    FilterPreset(
        "sunset", R.string.player_filter_preset_sunset,
        mapOf(
            FilterKind.BRIGHTNESS to 1.04,
            FilterKind.CONTRAST to 1.1,
            FilterKind.SATURATE to 1.22,
            FilterKind.HUE to -8.0,
            FilterKind.SEPIA to 0.12,
            FilterKind.VIGNETTE to 0.25,
        ),
    ),
    FilterPreset(
        "dream", R.string.player_filter_preset_dream,
        mapOf(
            FilterKind.BRIGHTNESS to 1.06,
            FilterKind.SATURATE to 1.15,
            FilterKind.BLUR to 0.5,
            FilterKind.HUE to 6.0,
            FilterKind.VIGNETTE to 0.15,
        ),
    ),
    FilterPreset(
        "noir", R.string.player_filter_preset_noir,
        mapOf(
            FilterKind.BRIGHTNESS to 0.95,
            FilterKind.CONTRAST to 1.2,
            FilterKind.SATURATE to 0.9,
            FilterKind.SHARPEN to 0.3,
            FilterKind.VIGNETTE to 0.5,
        ),
    ),
    FilterPreset(
        "vintage", R.string.player_filter_preset_vintage,
        mapOf(
            FilterKind.SEPIA to 0.35,
            FilterKind.SATURATE to 0.85,
            FilterKind.CONTRAST to 1.05,
            FilterKind.HUE to -5.0,
            FilterKind.VIGNETTE to 0.3,
        ),
    ),
)

/** 全部滤镜的中性值表:面板初始状态。 */
internal fun defaultFilterParams(): Map<FilterKind, Double> =
    FilterKind.ordered.associateWith { it.neutral }

/** 把任意输入夹到白名单区间;非有限数回落到中性值。 */
internal fun clampFilterValue(kind: FilterKind, value: Double): Double {
    if (!value.isFinite()) return kind.neutral
    return value.coerceIn(kind.min, kind.max)
}

/** 归一化一组参数:未知 kind 丢弃,缺失补中性值。 */
internal fun clampFilterParams(params: Map<FilterKind, Double>?): Map<FilterKind, Double> {
    val out = defaultFilterParams().toMutableMap()
    if (params != null) {
        for ((kind, value) in params) {
            if (kind in out) out[kind] = clampFilterValue(kind, value)
        }
    }
    return out
}

/** 生成一份只改动单个 kind 的新参数表(已 clamp)。 */
internal fun filterParamsWith(
    params: Map<FilterKind, Double>,
    kind: FilterKind,
    value: Double,
): Map<FilterKind, Double> = clampFilterParams(params).toMutableMap().apply {
    this[kind] = clampFilterValue(kind, value)
}

/** 滑杆取值吸附到规则步进并夹到区间内(避免 0.30000000000000004 之类浮点噪声)。 */
internal fun snapFilterSliderValue(kind: FilterKind, raw: Double): Double {
    if (!raw.isFinite()) return kind.neutral
    val snapped = Math.round(raw / kind.step) * kind.step
    val clean = Math.round(snapped * 1000.0) / 1000.0
    return clampFilterValue(kind, clean)
}

/** 滑杆旁数值文案:色相整数度、模糊整数像素,其余保留两位小数。 */
internal fun formatFilterValue(kind: FilterKind, value: Double): String {
    val v = clampFilterValue(kind, value)
    return when {
        kind == FilterKind.HUE -> String.format(Locale.US, "%.0f°", v)
        kind == FilterKind.BLUR -> String.format(Locale.US, "%.1fpx", v)
        else -> String.format(Locale.US, "%.2f", v)
    }
}

/** 请求用的单条滤镜(白名单 kind + 合法区间内数值)。 */
internal data class FilterSpec(
    val kind: FilterKind,
    val value: Double,
)

/** 把当前参数映射为服务端烧录用的滤镜列表:只输出非中性值、按白名单顺序、数值 clamp。 */
internal fun paramsToFilterSpecs(params: Map<FilterKind, Double>?): List<FilterSpec> {
    val p = clampFilterParams(params)
    val out = ArrayList<FilterSpec>()
    for (kind in FilterKind.ordered) {
        val v = p[kind] ?: kind.neutral
        if (abs(v - kind.neutral) <= 1e-9) continue
        out += FilterSpec(kind, v)
    }
    return out
}

/** 预设展开后的完整参数表(缺省补中性值)。 */
internal fun presetFilterParams(preset: FilterPreset): Map<FilterKind, Double> =
    clampFilterParams(defaultFilterParams() + preset.params)

internal fun filterPresetById(id: String, presets: List<FilterPreset> = FILTER_PRESETS): FilterPreset? =
    presets.firstOrNull { it.id == id }

/** 当前参数是否与某个预设逐项一致(按 clamp 后比较)。 */
internal fun matchesFilterPreset(params: Map<FilterKind, Double>, preset: FilterPreset): Boolean {
    val a = clampFilterParams(params)
    val b = presetFilterParams(preset)
    return FilterKind.ordered.all { k -> abs((a[k] ?: 0.0) - (b[k] ?: 0.0)) <= 1e-9 }
}

/** 当前参数命中的预设(没有则 null);用于选中态与请求 label。 */
internal fun matchedFilterPreset(
    params: Map<FilterKind, Double>,
    presets: List<FilterPreset> = FILTER_PRESETS,
): FilterPreset? = presets.firstOrNull { matchesFilterPreset(params, it) }

/** 把服务端档位的滤镜列表转为完整参数表(未知 kind 忽略、数值 clamp、缺省补中性值)。 */
internal fun filterParamsFromQualityFilters(filters: List<QualityFilter>): Map<FilterKind, Double> {
    val params = defaultFilterParams().toMutableMap()
    for (f in filters) {
        val kind = FilterKind.byId(f.kind) ?: continue
        params[kind] = clampFilterValue(kind, f.value)
    }
    return clampFilterParams(params)
}

/**
 * 服务端下发的滤镜预设(带 preset 标记、可用、纯滤镜档且带滤镜)-> 本地 FilterPreset 列表。
 * 内置预设 id 去掉 preset- 前缀以复用本地多语言名,自定义预设用服务端 label。
 * 服务端未下发预设时返回空列表,由 [filterPresetsFor] 回退本地内置预设。
 */
internal fun presetsFromProfiles(profiles: List<PublicProfile>): List<FilterPreset> {
    val out = ArrayList<FilterPreset>()
    for (p in profiles) {
        if (!p.available || !p.preset || !isFilterOnlyProfile(p) || p.filters.isEmpty()) continue
        val id = if (p.id.startsWith("preset-")) p.id.removePrefix("preset-") else p.id
        if (id.isBlank() || id == "original") continue
        val local = FILTER_PRESETS.firstOrNull { it.id == id }
        out += FilterPreset(
            id = id,
            nameRes = local?.nameRes ?: 0,
            params = filterParamsFromQualityFilters(p.filters),
            label = p.label.trim().ifEmpty { id },
        )
    }
    return out
}

/** 滤镜面板可选项:优先服务端预设并始终保留首位「原图」;服务端无预设时回退本地 FILTER_PRESETS。 */
internal fun filterPresetsFor(profiles: List<PublicProfile>): List<FilterPreset> {
    val remote = presetsFromProfiles(profiles)
    if (remote.isEmpty()) return FILTER_PRESETS
    val original = FILTER_PRESETS.first()
    return listOf(original) + remote.filter { it.id != original.id }
}

/**
 * 是否为对话空间附件地址(绝对或相对 /api/space/attachment?...)。
 * 这类地址是已签名直链,由服务端 handleSpaceAttachment 按 profile 转码/烧录。
 */
internal fun isSpaceAttachmentUrl(vpath: String): Boolean {
    val raw = vpath.trim()
    if (raw.isEmpty()) return false
    val path = raw.substringBefore('#').substringBefore('?')
    return path.endsWith("/api/space/attachment")
}

/** 当前播放键是否允许套用清晰度/滤镜档位(普通库、保险箱视频、对话空间视频附件)。 */
internal fun canApplyQualityToVpath(vpath: String): Boolean {
    val vaultVideo = isVaultVpath(vpath) && !isVaultAudioKey(vpath)
    val spaceVideo = isSpaceAttachmentUrl(vpath)
    return vpath.startsWith("/") || vaultVideo || spaceVideo
}

/**
 * 给对话空间附件等直链追加 profile/client 查询参数(纯函数便于单测):
 * 保留既有签名参数,替换已有 profile/client,不改动片段。
 */
internal fun withDirectStreamProfile(url: String, profileId: String): String {
    if (profileId.isBlank() || profileId == "original") return url
    val frag = if ('#' in url) url.substringAfter('#') else ""
    val base = url.substringBefore('#')
    val path = base.substringBefore('?')
    val q = if ('?' in base) base.substringAfter('?') else ""
    val parts = q.split('&')
        .filter { it.isNotEmpty() && !it.startsWith("profile=") && !it.startsWith("client=") }
        .toMutableList()
    parts += "profile=" + java.net.URLEncoder.encode(profileId, "UTF-8")
    parts += "client=android"
    val out = path + "?" + parts.joinToString("&")
    return if (frag.isNotEmpty()) "$out#$frag" else out
}

/**
 * POST /api/quality/filters/apply 请求体(纯函数便于单测):
 * {vpath, filters:[{kind,value}], client:"android", label} —— 令牌只走 X-Token 头。
 */
internal fun filterApplyBody(
    vpath: String,
    filters: List<FilterSpec>,
    label: String = "",
): String {
    val arr = JSONArray()
    filters.forEach { spec ->
        arr.put(
            JSONObject()
                .put("kind", spec.kind.id)
                .put("value", clampFilterValue(spec.kind, spec.value)),
        )
    }
    return JSONObject()
        .put("vpath", vpath)
        .put("filters", arr)
        .put("client", "android")
        .put("label", label)
        .toString()
}

/** 烧录滤镜接口响应 {ok, profileId, url, note, burnEnabled, available, label} + 错误 code/error。 */
internal data class FilterApplyResponse(
    val ok: Boolean = false,
    val profileId: String = "",
    val url: String = "",
    val note: String = "",
    val burnEnabled: Boolean = false,
    val available: Boolean = true,
    val label: String = "",
    val code: String = "",
    val error: String = "",
) {
    companion object {
        fun parse(text: String): FilterApplyResponse? = try {
            val o = JSONObject(text)
            FilterApplyResponse(
                ok = o.optBoolean("ok", false),
                profileId = o.optString("profileId"),
                url = o.optString("url"),
                note = o.optString("note"),
                burnEnabled = o.optBoolean("burnEnabled", false),
                available = o.optBoolean("available", true),
                label = o.optString("label"),
                code = o.optString("code"),
                error = o.optString("error"),
            )
        } catch (_: Exception) {
            null
        }
    }
}

/** 服务端错误码 → 本地化文案资源(滤镜接口补充 profile_invalid_field)。 */
@StringRes
internal fun filterErrorRes(code: String): Int = when (code) {
    "profile_invalid_field" -> R.string.player_filter_error_invalid
    "profile_not_found", "profile_disabled", "profile_not_applicable",
    "superres_disabled", "superres_unavailable" -> qualityErrorRes(code)
    else -> R.string.player_filter_error_generic
}

internal sealed interface FilterApplyResult {
    data class Ok(val response: FilterApplyResponse) : FilterApplyResult
    data class Error(val code: String, val message: String) : FilterApplyResult
}

/**
 * POST /api/quality/filters/apply(登录态,令牌走 X-Token 头,绝不进 URL/日志)。
 * 服务端白名单校验并归一化滤镜后保存为用户档位,返回可直接播放的 profileId。
 */
internal fun LinNasProClient.applyQualityFilters(
    vpath: String,
    filters: List<FilterSpec>,
    label: String = "",
): FilterApplyResult {
    return try {
        val body = filterApplyBody(vpath, filters, label)
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val req = Request.Builder()
            .url(url("/api/quality/filters/apply"))
            .post(body)
            .withSession()
            .build()
        http.newCall(req).execute().use { resp ->
            val text = resp.body?.string() ?: ""
            if (!resp.isSuccessful) {
                val o = runCatching { JSONObject(text) }.getOrNull()
                val code = o?.optString("code").orEmpty()
                val msg = o?.optString("error").orEmpty().ifBlank { "HTTP ${resp.code}" }
                FilterApplyResult.Error(code, msg)
            } else {
                val parsed = FilterApplyResponse.parse(text)
                if (parsed != null && parsed.ok && parsed.profileId.isNotBlank()) {
                    FilterApplyResult.Ok(parsed)
                } else if (parsed != null && parsed.code.isNotBlank()) {
                    FilterApplyResult.Error(parsed.code, parsed.error)
                } else {
                    FilterApplyResult.Error("", parsed?.error.orEmpty().ifBlank { "invalid response" })
                }
            }
        }
    } catch (e: Exception) {
        FilterApplyResult.Error("", ErrorText.reason(e))
    }
}

/**
 * 从 EXTRA_URL 里取 profile 查询参数(仅解析参数,不取/不带任何令牌)。
 * 支持普通查询串与 fragment 里的查询串;解析不到返回空串。
 */
internal fun deepLinkProfileId(url: String?): String {
    if (url.isNullOrBlank()) return ""
    val candidates = ArrayList<String>(2)
    val beforeHash = url.substringBefore('#')
    if ('?' in beforeHash) candidates += beforeHash.substringAfter('?')
    if ('#' in url) {
        val fragment = url.substringAfter('#')
        if ('?' in fragment) {
            candidates += fragment.substringAfter('?')
        } else if ('=' in fragment) {
            candidates += fragment
        }
    }
    for (query in candidates) {
        if (query.isBlank()) continue
        for (part in query.split('&')) {
            val idx = part.indexOf('=')
            if (idx <= 0) continue
            if (part.substring(0, idx) != "profile") continue
            val raw = part.substring(idx + 1)
            val value = try {
                URLDecoder.decode(raw, "UTF-8")
            } catch (_: Exception) {
                raw
            }
            val id = value.trim()
            if (id.isNotEmpty()) return id
        }
    }
    return ""
}

/**
 * 传输类型位掩码是否为蜂窝(有 TRANSPORT_CELLULAR 且没有 WiFi/以太网)。
 * 位掩码测试用 int 便于单测,不依赖真实 ConnectivityManager。
 */
internal fun isCellularTransport(transportMask: Int): Boolean {
    val cellular = 1 shl NetworkCapabilities.TRANSPORT_CELLULAR
    val faster = (1 shl NetworkCapabilities.TRANSPORT_WIFI) or (1 shl NetworkCapabilities.TRANSPORT_ETHERNET)
    return (transportMask and cellular) != 0 && (transportMask and faster) == 0
}

/**
 * 当前档位是否属于「高码率、蜂窝下建议切省流」:
 * id 为 720p / 1080p / enhance-* ,或 clarity 为 transcode 且 videoBps ≥ 1.5Mbps。
 */
internal fun shouldSuggestLowData(profile: PublicProfile?): Boolean {
    if (profile == null) return false
    val id = profile.id.trim().lowercase(Locale.US)
    if (id == "720p" || id == "1080p" || id.startsWith("enhance-")) return true
    return profile.clarity.mode == "transcode" && profile.clarity.videoBps >= 1_500_000
}

/** 读取当前活动网络的传输类型位掩码;拿不到时返回 0。 */
internal fun PlayerController.currentTransportMask(): Int {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return 0
    val network = cm.activeNetwork ?: return 0
    val caps = cm.getNetworkCapabilities(network) ?: return 0
    var mask = 0
    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
        mask = mask or (1 shl NetworkCapabilities.TRANSPORT_CELLULAR)
    }
    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
        mask = mask or (1 shl NetworkCapabilities.TRANSPORT_WIFI)
    }
    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
        mask = mask or (1 shl NetworkCapabilities.TRANSPORT_ETHERNET)
    }
    return mask
}

/**
 * 弱网提示:蜂窝网络 + 当前为高码率档位时仅 toast 提示可切省流档,绝不自动切换;
 * 每集 / 每次进入最多提示一次(由 [PlayerUiState.lowDataHintShown] 与换集重置配合保证)。
 */
internal fun PlayerController.maybeSuggestLowData(profileId: String, profiles: List<PublicProfile>) {
    if (profileId.isBlank() || uiState.lowDataHintShown) return
    if (!isCellularTransport(currentTransportMask())) return
    val profile = qualityMenuProfiles(profiles).firstOrNull { it.id == profileId } ?: return
    if (!shouldSuggestLowData(profile)) return
    uiState.lowDataHintShown = true
    toast(context.getString(R.string.player_filter_low_data_hint))
}

// ---------- 播放器控制器扩展:滤镜面板交互与应用 ----------

/** 拖动/点选某条滤镜滑杆:只改本地参数与清除错误,不发请求;应用期间忽略编辑。 */
internal fun PlayerController.setFilterValue(kind: FilterKind, value: Double) {
    if (uiState.filterApplying) return
    uiState.filterParams = filterParamsWith(uiState.filterParams, kind, value)
    uiState.filterError = ""
}

/** 一键套用预设参数(0 = 原图 / 中性值)。应用期间忽略编辑。 */
internal fun PlayerController.applyFilterPreset(presetId: String) {
    if (uiState.filterApplying) return
    val preset = filterPresetById(presetId, filterPresetsFor(uiState.qualityProfiles)) ?: return
    uiState.filterParams = presetFilterParams(preset)
    uiState.filterError = ""
}

/** 重置为全部中性值。 */
internal fun PlayerController.resetPlayerFilters() {
    if (uiState.filterApplying) return
    uiState.filterParams = defaultFilterParams()
    uiState.filterError = ""
}

/** 当前参数命中预设的本地化名;未命中回落「自定义滤镜」。 */
internal fun PlayerController.filterApplyLabel(): String {
    val preset = matchedFilterPreset(uiState.filterParams, filterPresetsFor(uiState.qualityProfiles))
    return when {
        preset == null -> context.getString(R.string.player_filter_custom_label)
        preset.nameRes != 0 -> context.getString(preset.nameRes)
        else -> preset.label.ifBlank { context.getString(R.string.player_filter_custom_label) }
    }
}

/** 按服务端返回构造一个可立即播放的用户滤镜档位。 */
internal fun syntheticFilterProfile(
    response: FilterApplyResponse,
    specs: List<FilterSpec>,
    label: String,
): PublicProfile = PublicProfile(
    id = response.profileId,
    label = response.label.ifBlank { label.ifBlank { response.profileId } },
    clarity = ClaritySpec(
        mode = "transcode",
        videoBps = 8_000_000,
        audioBps = 160_000,
        container = "frag-mp4",
    ),
    filters = specs.map { QualityFilter(it.kind.id, it.value) },
    superRes = SuperResSpec(mode = "off"),
    burnEnabled = response.burnEnabled,
    note = response.note,
    available = response.available,
    enabled = true,
)

/**
 * 关闭当前滤镜/恢复原画:滤镜面板做完预览后无法「只取消滤镜」时,在这里一键回到原画,
 * 保留进度与播放状态。只有当前档位确实带滤镜时才动作,避免把 720P 等清晰度档误降回原画。
 */
internal fun PlayerController.clearPlayerFilters() {
    val vp = playbackKey
    if (!canApplyQualityToVpath(vp) || uiState.filterApplying || uiState.qualitySwitchingTo.isNotBlank()) return
    val cur = uiState.qualityProfiles.firstOrNull { it.id == uiState.qualityProfileId }
    val hasFilters = cur != null && (cur.filters.isNotEmpty() || isFilterOnlyProfile(cur))
    if (!hasFilters) return
    val wasPlaying = player?.playWhenReady ?: true
    applyQualitySelection("original", uiState.qualityProfiles)
    dismissPlayerSheets()
    val pos = qualitySwitchPosition(logicalPosition(), logicalDuration())
    prepareMedia(vp, pos, currentSubtitleUrl, ignoreLocal = true, autoPlay = wasPlaying)
}

/**
 * 应用滤镜:POST /api/quality/filters/apply,成功后与服务端切档一致 ——
 * 记录当前逻辑位置与播放态、写入档位状态、换流并保留进度、toast note、关闭弹层。
 * 防重复点击;期间换集/退出则丢弃结果(播放键与请求代号双重校验)。
 */
internal fun PlayerController.applyPlayerFilter() {
    val vp = playbackKey
    if (!canApplyQualityToVpath(vp) || uiState.filterApplying || uiState.qualitySwitchingTo.isNotBlank()) return
    val specs = paramsToFilterSpecs(uiState.filterParams)
    if (specs.isEmpty()) {
        uiState.filterError = context.getString(R.string.player_filter_empty)
        return
    }
    val wasPlaying = player?.playWhenReady ?: true
    val label = filterApplyLabel()
    val requestId = uiState.filterRequestId + 1
    uiState.filterRequestId = requestId
    uiState.filterApplying = true
    uiState.filterError = ""
    host.scope.launch {
        val result = withContext(Dispatchers.IO) {
            runCatching { client.applyQualityFilters(vp, specs, label) }.getOrNull()
        }
        if (uiState.filterRequestId != requestId || playbackKey != vp) return@launch
        uiState.filterApplying = false
        when (result) {
            is FilterApplyResult.Ok -> {
                val resp = result.response
                if (!resp.available || resp.profileId.isBlank()) {
                    uiState.filterError = context.getString(R.string.player_filter_error_generic)
                    return@launch
                }
                val profile = syntheticFilterProfile(resp, specs, label)
                val current = uiState.qualityProfiles
                uiState.qualityProfiles = if (current.any { it.id == profile.id }) {
                    current.map { if (it.id == profile.id) profile else it }
                } else {
                    current + profile
                }
                applyQualitySelection(resp.profileId, uiState.qualityProfiles)
                dismissPlayerSheets()
                // 保持进度与播放/暂停状态:应用期间用户 seek 的位置以此刻为准。
                val pos = qualitySwitchPosition(logicalPosition(), logicalDuration())
                prepareMedia(vp, pos, currentSubtitleUrl, ignoreLocal = true, autoPlay = wasPlaying)
                if (resp.note.isNotBlank()) toast(resp.note)
            }
            is FilterApplyResult.Error -> {
                uiState.filterError = context.getString(filterErrorRes(result.code))
            }
            null -> {
                uiState.filterError = context.getString(R.string.player_filter_error_generic)
            }
        }
    }
}
