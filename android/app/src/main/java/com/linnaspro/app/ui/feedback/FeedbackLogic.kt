package com.linnaspro.app.ui.feedback

/** 反馈表单的纯规则(便于 JVM 单测),字符串文案由界面按资源 id 映射。 */
enum class FeedbackCategory(val wire: String) {
    Bug("bug"),
    Feature("feature"),
    Experience("experience"),
    Other("other"),
}

enum class FeedbackValidation {
    Category,
    TitleShort,
    TitleLong,
    ContentShort,
    ContentLong,
    ContactLong,
}

object FeedbackRules {
    const val TITLE_MIN = 2
    const val TITLE_MAX = 100
    const val CONTENT_MIN = 10
    const val CONTENT_MAX = 4000
    const val CONTACT_MAX = 100
    const val CLIENT_VERSION_MAX = 40
    const val DIAGNOSTICS_MAX = 2000

    fun charCount(s: String): Int = s.codePointCount(0, s.length)

    /** 标题按服务端口径压成单行(空白折叠),避免换行破坏 Issue 标题。 */
    fun singleLine(s: String): String = s.trim().replace(Regex("\\s+"), " ")

    fun validationOf(
        category: String,
        title: String,
        content: String,
        contact: String,
    ): FeedbackValidation? {
        if (FeedbackCategory.entries.none { it.wire == category }) return FeedbackValidation.Category
        val t = singleLine(title)
        val c = content.trim()
        val ct = singleLine(contact)
        return when {
            charCount(t) < TITLE_MIN -> FeedbackValidation.TitleShort
            charCount(t) > TITLE_MAX -> FeedbackValidation.TitleLong
            charCount(c) < CONTENT_MIN -> FeedbackValidation.ContentShort
            charCount(c) > CONTENT_MAX -> FeedbackValidation.ContentLong
            charCount(ct) > CONTACT_MAX -> FeedbackValidation.ContactLong
            else -> null
        }
    }

    fun truncate(s: String, max: Int): String {
        if (max <= 0 || charCount(s) <= max) return s
        val end = s.offsetByCodePoints(0, max)
        return s.substring(0, end)
    }

    fun diagnostics(
        clientVersion: String,
        androidRelease: String,
        manufacturer: String,
        model: String,
        locale: String,
    ): String = buildString {
        append("Android app ").append(clientVersion).append('\n')
        append("Device: ").append(manufacturer).append(' ').append(model).append('\n')
        append("OS: Android ").append(androidRelease).append('\n')
        append("Locale: ").append(locale)
    }.let { truncate(it, DIAGNOSTICS_MAX) }
}