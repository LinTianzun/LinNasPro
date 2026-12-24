package com.linnaspro.app.ui.space

import com.linnaspro.app.SpaceAttachment
import com.linnaspro.app.SpaceMessage
import java.util.Locale

/**
 * 会话内「文件」聚合视图的纯逻辑（可单测）：把同一会话所有附件按
 * 图片 / 视频 / 文档 / 其他 分组，并提供类型判定与大小格式化。
 *
 * 口径与 Web 端 `web/src/features/space/spaceFiles.ts` 保持一致，避免两端显示不一致。
 */
enum class SpaceFileKind { IMAGE, VIDEO, DOC, OTHER }

/** 一条文件条目：附件本体 + 其所在消息的发送者 / 设备 / 时间（用于列表展示）。 */
data class SpaceFileEntry(
    val attachment: SpaceAttachment,
    val seq: Long,
    val sender: String,
    val deviceName: String,
    val created: Long,
)

data class SpaceFileGroup(
    val kind: SpaceFileKind,
    val items: List<SpaceFileEntry>,
)

/** 分组展示顺序固定：图片 → 视频 → 文档 → 其他。 */
private val groupOrder = listOf(
    SpaceFileKind.IMAGE,
    SpaceFileKind.VIDEO,
    SpaceFileKind.DOC,
    SpaceFileKind.OTHER,
)

private val imageExts = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif")
private val videoExts = setOf("mp4", "mov", "mkv", "webm", "avi", "m4v", "3gp", "ts", "flv", "wmv")
private val docExts = setOf(
    "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx",
    "txt", "md", "csv", "json", "xml", "html", "htm", "rtf",
)

private fun extOf(name: String): String {
    val i = name.lastIndexOf('.')
    if (i < 0 || i == name.length - 1) return ""
    return name.substring(i + 1).lowercase()
}

/**
 * 判定附件类型。优先看 MIME（服务端可能缺失或为 octet-stream 时回落到扩展名）。
 * 音频、压缩包、可执行文件等统一归 [SpaceFileKind.OTHER]。
 */
fun fileKindOf(name: String, mime: String): SpaceFileKind {
    val m = mime.lowercase()
    if (m.startsWith("image/")) return SpaceFileKind.IMAGE
    if (m.startsWith("video/")) return SpaceFileKind.VIDEO
    if (m.startsWith("text/") ||
        m == "application/pdf" ||
        m == "application/msword" ||
        m == "application/vnd.openxmlformats-officedocument.wordprocessingml.document" ||
        m == "application/vnd.ms-excel" ||
        m == "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" ||
        m == "application/vnd.ms-powerpoint" ||
        m == "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    ) return SpaceFileKind.DOC
    val ext = extOf(name)
    return when {
        ext in imageExts -> SpaceFileKind.IMAGE
        ext in videoExts -> SpaceFileKind.VIDEO
        ext in docExts -> SpaceFileKind.DOC
        else -> SpaceFileKind.OTHER
    }
}

/** 人类可读大小：1024 进位，整数字节不加小数，其余保留 1 位（≥100 时取整）。 */
fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    var v = bytes.toDouble()
    var i = 0
    while (v >= 1024.0 && i < units.size - 1) {
        v /= 1024.0
        i += 1
    }
    if (i == 0) return "${Math.round(v)} ${units[i]}"
    val shown = if (v >= 100) Math.round(v).toString() else String.format(Locale.US, "%.1f", v)
    return "$shown ${units[i]}"
}

/** 从一组消息里摊平出所有附件条目（按附件 id 去重，保留首次出现顺序）。 */
fun collectSpaceFileEntries(messages: List<SpaceMessage>): List<SpaceFileEntry> {
    val seen = LinkedHashMap<String, SpaceFileEntry>()
    for (msg in messages) {
        for (att in msg.attachments) {
            if (seen.containsKey(att.id)) continue
            seen[att.id] = SpaceFileEntry(
                attachment = att,
                seq = msg.seq,
                sender = msg.sender,
                deviceName = msg.deviceName,
                created = if (att.created > 0) att.created else msg.created,
            )
        }
    }
    return seen.values.toList()
}

/** 按类型分组；组内按时间倒序（新→旧），空组不返回。 */
fun groupSpaceFiles(entries: List<SpaceFileEntry>): List<SpaceFileGroup> {
    val byKind = entries.groupBy { fileKindOf(it.attachment.name, it.attachment.mime) }
    return groupOrder.mapNotNull { kind ->
        val items = byKind[kind]?.sortedByDescending { it.created } ?: return@mapNotNull null
        if (items.isEmpty()) null else SpaceFileGroup(kind, items)
    }
}

/** 便捷入口：消息 → 分组（聚合视图直接调用）。 */
fun groupSpaceFilesFromMessages(messages: List<SpaceMessage>): List<SpaceFileGroup> =
    groupSpaceFiles(collectSpaceFileEntries(messages))
