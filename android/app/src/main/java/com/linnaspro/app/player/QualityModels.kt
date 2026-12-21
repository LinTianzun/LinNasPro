package com.linnaspro.app.player

import org.json.JSONArray
import org.json.JSONObject

/**
 * 视频画质增强 P0 / T04:服务端清晰度档位契约(Video Quality §4.5 / §5.1 / §8)。
 *
 * `GET /api/quality/available?client=android` 返回 {profiles:[...], defaultProfile}；
 * `POST /api/quality/activate` 返回 {kind:"stream", url, note, available}。
 * 客户端只做展示与选择,档位的编解码参数 / 滤镜 / 超分全部由服务端决定。
 */
data class ClaritySpec(
    val mode: String = "direct",
    val maxWidth: Int = 0,
    val maxHeight: Int = 0,
    val videoBps: Int = 0,
    val audioBps: Int = 0,
    val container: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("mode", mode)
        .put("maxWidth", maxWidth)
        .put("maxHeight", maxHeight)
        .put("videoBps", videoBps)
        .put("audioBps", audioBps)
        .put("container", container)

    companion object {
        fun parse(o: JSONObject?): ClaritySpec = ClaritySpec(
            mode = o?.optString("mode").orEmpty().ifBlank { "direct" },
            maxWidth = o?.optInt("maxWidth") ?: 0,
            maxHeight = o?.optInt("maxHeight") ?: 0,
            videoBps = o?.optInt("videoBps") ?: 0,
            audioBps = o?.optInt("audioBps") ?: 0,
            container = o?.optString("container").orEmpty(),
        )
    }
}

data class QualityFilter(
    val kind: String = "",
    val value: Double = 0.0,
) {
    fun toJson(): JSONObject = JSONObject().put("kind", kind).put("value", value)

    companion object {
        fun parse(o: JSONObject?): QualityFilter? {
            if (o == null) return null
            val kind = o.optString("kind")
            if (kind.isBlank()) return null
            return QualityFilter(kind, o.optDouble("value", 1.0))
        }
    }
}

data class SuperResSpec(
    val mode: String = "off",
    val modelId: String = "",
    val scale: Double = 0.0,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("mode", mode)
        .put("modelId", modelId)
        .put("scale", scale)

    companion object {
        fun parse(o: JSONObject?): SuperResSpec = SuperResSpec(
            mode = o?.optString("mode").orEmpty().ifBlank { "off" },
            modelId = o?.optString("modelId").orEmpty(),
            scale = o?.optDouble("scale", 0.0) ?: 0.0,
        )
    }
}

/** 公开可见的清晰度档位。[available] / [reason] 由服务端按文件 + 客户端能力计算。 */
data class PublicProfile(
    val id: String = "",
    /** clarity = 清晰度档;filter = 保留源分辨率只烧滤镜的纯滤镜档(不进清晰度菜单)。 */
    val kind: String = "",
    val label: String = "",
    val clarity: ClaritySpec = ClaritySpec(),
    val filters: List<QualityFilter> = emptyList(),
    val superRes: SuperResSpec = SuperResSpec(),
    val burnEnabled: Boolean = false,
    val note: String = "",
    val available: Boolean = true,
    val reason: String = "",
    /** 兼容本地 / 旧响应:`enabled=false` 的档位不展示。 */
    val enabled: Boolean = true,
    /** 内置/管理端的滤镜预设标记(服务端下发);用户烧录的 filter-* 档位不带此标记。 */
    val preset: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("kind", kind)
        .put("preset", preset)
        .put("label", label)
        .put("clarity", clarity.toJson())
        .put("filters", JSONArray().also { arr -> filters.forEach { arr.put(it.toJson()) } })
        .put("superRes", superRes.toJson())
        .put("burnEnabled", burnEnabled)
        .put("note", note)
        .put("available", available)
        .put("reason", reason)
        .put("enabled", enabled)

    companion object {
        fun parse(o: JSONObject?): PublicProfile? {
            if (o == null) return null
            val id = o.optString("id")
            if (id.isBlank()) return null
            val filters = o.optJSONArray("filters")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    QualityFilter.parse(arr.optJSONObject(i))
                }
            } ?: emptyList()
            return PublicProfile(
                id = id,
                kind = o.optString("kind"),
                label = o.optString("label").ifBlank { id },
                clarity = ClaritySpec.parse(o.optJSONObject("clarity")),
                filters = filters,
                superRes = SuperResSpec.parse(o.optJSONObject("superRes")),
                burnEnabled = o.optBoolean("burnEnabled", false),
                note = o.optString("note"),
                available = o.optBoolean("available", true),
                reason = o.optString("reason"),
                enabled = o.optBoolean("enabled", true),
                preset = o.optBoolean("preset", false),
            )
        }
    }
}

internal data class QualityAvailable(
    val profiles: List<PublicProfile> = emptyList(),
    val defaultProfile: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("profiles", JSONArray().also { arr -> profiles.forEach { arr.put(it.toJson()) } })
        .put("defaultProfile", defaultProfile)

    companion object {
        fun parse(text: String): QualityAvailable? = try {
            parse(JSONObject(text))
        } catch (_: Exception) {
            null
        }

        fun parse(o: JSONObject?): QualityAvailable? {
            if (o == null) return null
            val profiles = o.optJSONArray("profiles")?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    PublicProfile.parse(arr.optJSONObject(i))
                }
            } ?: emptyList()
            return QualityAvailable(profiles, o.optString("defaultProfile"))
        }
    }
}

internal data class ActivateResponse(
    val kind: String = "",
    val url: String = "",
    val note: String = "",
    val available: Boolean = true,
    /** 服务端错误码(profile_not_found/profile_disabled/profile_not_applicable/superres_disabled)。 */
    val code: String = "",
    val error: String = "",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("kind", kind)
        .put("url", url)
        .put("note", note)
        .put("available", available)
        .put("code", code)
        .put("error", error)

    companion object {
        fun parse(text: String): ActivateResponse? = try {
            val o = JSONObject(text)
            ActivateResponse(
                kind = o.optString("kind"),
                url = o.optString("url"),
                note = o.optString("note"),
                available = o.optBoolean("available", true),
                code = o.optString("code"),
                error = o.optString("error"),
            )
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * 画质增强白名单:客户端只接受这几个枚举值,防止服务端新配置在旧包上产生未知行为。
 * 与服务端 quality_profile.go 的 FilterKind / SuperResMode / clarity.mode 对齐。
 */
internal object QualityWhitelist {
    /** 滤镜 kind → 允许的区间(可选校验;[QualityFilter] 的 value 必须在区间内);与 Web / 服务端白名单一致。 */
    val filterRanges: Map<String, ClosedFloatingPointRange<Double>> = mapOf(
        "brightness" to 0.0..2.0,
        "contrast" to 0.0..2.0,
        "saturate" to 0.0..2.0,
        "grayscale" to 0.0..1.0,
        "sepia" to 0.0..1.0,
        "hue" to -180.0..180.0,
        "blur" to 0.0..20.0,
        "vignette" to 0.0..1.0,
        "sharpen" to 0.0..2.0,
    )

    val filterKinds: Set<String> get() = filterRanges.keys
    val clarityModes: Set<String> = setOf("direct", "transcode")
    val superResModes: Set<String> = setOf("off", "sharpen", "ai")
    val containers: Set<String> = setOf("frag-mp4")
    val superResScales: Set<Int> = setOf(2, 3, 4)
    private val modelIdRe = Regex("^[a-z0-9][a-z0-9-]{0,63}$")

    fun isValidFilter(filter: QualityFilter): Boolean {
        val range = filterRanges[filter.kind] ?: return false
        return filter.value.isFinite() && filter.value in range
    }

    fun isValidClarity(clarity: ClaritySpec): Boolean {
        if (clarity.mode !in clarityModes) return false
        if (clarity.maxWidth !in 0..3840 || clarity.maxHeight !in 0..3840) return false
        if (clarity.mode == "direct") {
            return clarity.videoBps == 0 && clarity.audioBps == 0 && clarity.container.isBlank()
        }
        return clarity.videoBps in 200_000..20_000_000 &&
            clarity.audioBps in 32_000..320_000 &&
            clarity.container in containers
    }

    fun isValidSuperRes(superRes: SuperResSpec): Boolean = when (superRes.mode) {
        "off", "sharpen" -> superRes.scale == 0.0 && superRes.modelId.isBlank()
        "ai" -> superRes.scale.toInt().toDouble() == superRes.scale &&
            superRes.scale.toInt() in superResScales &&
            modelIdRe.matches(superRes.modelId)
        else -> false
    }

    /** 档位是否完全落在白名单内(未知滤镜 / 越界参数都返回 false)。 */
    fun isSupported(profile: PublicProfile): Boolean =
        isValidClarity(profile.clarity) &&
            isValidSuperRes(profile.superRes) &&
            profile.filters.all { isValidFilter(it) }

    /** 只判断滤镜 kind 是否都是已知类型(忽略数值区间)。 */
    fun hasKnownFilterKinds(profile: PublicProfile): Boolean =
        profile.filters.all { it.kind in filterKinds }
}
