package com.linnaspro.app.ui.onboard

import org.json.JSONArray

/**
 * 首启向导的纯逻辑:步骤模型、步骤导航、库解析、配对二维码内容选择。
 * 无 Android 依赖,便于单测。
 */

/** 四步:存储库 → 账号 → 连接手机 → 完成。 */
enum class OnboardStep { Storage, Account, Connect, Done }

val onboardSteps: List<OnboardStep> = listOf(
    OnboardStep.Storage,
    OnboardStep.Account,
    OnboardStep.Connect,
    OnboardStep.Done,
)

/** 步骤在向导中的序号(0 基);用于「第 n/4 步」与进度点。 */
fun onboardStepIndex(step: OnboardStep): Int = onboardSteps.indexOf(step).coerceAtLeast(0)

/** 下一步;已在最后一步时原样返回。 */
fun onboardNext(step: OnboardStep): OnboardStep {
    val i = onboardStepIndex(step)
    return onboardSteps.getOrElse(i + 1) { step }
}

/** 上一步;已在第一步时原样返回。 */
fun onboardBack(step: OnboardStep): OnboardStep {
    val i = onboardStepIndex(step)
    return if (i <= 0) step else onboardSteps[i - 1]
}

/**
 * 能否进入下一步。存储库步骤若一台库都没有,应引导用户先去建库,
 * 但仍允许「跳过」(跳过由 UI 直接调 finish,不走 canProceed)。
 */
fun onboardCanProceed(step: OnboardStep, hasLibrary: Boolean): Boolean = when (step) {
    OnboardStep.Storage -> hasLibrary
    else -> true
}

/** 存储库摘要项(name + path)。 */
data class OnboardLibrary(val name: String, val path: String)

private fun optString(o: org.json.JSONObject, key: String): String =
    if (o.has(key) && !o.isNull(key)) o.optString(key, "").trim() else ""

/** 解析 GET /api/libs 的 JSON 文本(裸数组);非法 JSON 返回空列表。 */
fun onboardLibrariesFromJson(text: String): List<OnboardLibrary> =
    runCatching { onboardParseLibraries(JSONArray(text)) }.getOrElse { emptyList() }

/** 从 JSONArray 解析库列表,跳过无名字的项。 */
fun onboardParseLibraries(arr: JSONArray?): List<OnboardLibrary> {
    if (arr == null) return emptyList()
    val out = ArrayList<OnboardLibrary>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val name = optString(o, "name")
        if (name.isEmpty()) continue
        out += OnboardLibrary(name = name, path = optString(o, "path"))
    }
    return out
}

/**
 * 连接手机步骤的二维码内容:优先带配对码的 uri,其次局域网 urls[0],最后回退 baseUrl。
 * 都为空返回 null(UI 显示「暂不可用」)。
 */
fun onboardPairContent(uri: String?, urls: List<String>, baseUrl: String?): String? {
    uri?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    urls.firstOrNull { it.isNotBlank() }?.let { return it }
    baseUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
    return null
}
