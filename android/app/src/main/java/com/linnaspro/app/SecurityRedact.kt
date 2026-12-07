package com.linnaspro.app

/**
 * 敏感串脱敏:崩溃堆栈、错误详情、剪贴板文本在离开 App 前统一过一遍。
 *
 * 为什么要做:OkHttp 的 IOException 消息里带完整请求 URL,而 rawUrl/thumbUrl 历史上把
 * 全局口令与保险箱会话拼在查询串上(`?token=...` / `?vt=...`)。用户按提示复制错误详情
 * 发给开发者或贴进群里时,凭据就随堆栈外泄。
 *
 * 只替换查询串里的凭据类参数与常见身份头,保留 URL 其余部分(路径、转码起点 `t=`
 * 对排查有用,不要抹掉)。
 */
object SecurityRedact {

    // 注意:本文件故意不用三引号原始字符串 —— I18nGuardTest 的中文字面量扫描遇到三引号会算错,
    // 把后续注释里的中文当成字符串内容。

    /** 查询串里的凭据参数(`?token=`、`&vt=`、`&ticket=`),保留参数名与分隔符。 */
    private val querySecret = Regex(
        "([?&])(token|vt|ticket|session|sess_token|access_token)=[^&\\s\"'<>)\\]]+",
        RegexOption.IGNORE_CASE,
    )

    /** 请求头形式的凭据(`X-Token: xxx`、`Authorization: Bearer xxx`、`Cookie: a=b`)。 */
    private val headerSecret = Regex(
        "(X-Token|Authorization|Cookie|Set-Cookie)\\s*:\\s*[^\\r\\n,\"'<>]+",
        RegexOption.IGNORE_CASE,
    )

    /** 脱敏后的文本可以直接落盘 / 进剪贴板 / 贴给开发者。 */
    fun redact(text: String): String =
        text.replace(querySecret) { "${it.groupValues[1]}${it.groupValues[2]}=***" }
            .replace(headerSecret) { "${it.groupValues[1]}: ***" }
}
