package com.linnaspro.app

import java.util.Locale

/**
 * 文件页的一行:存储库 或 文件/目录。
 *
 * 自 B③-6 起从 `FileListAdapter` 抽出——列表已由 Compose 渲染,这里只保留数据与
 * 纯逻辑(扩展名分类、大小/日期格式化、行身份),供文件页、保险箱、回收站等共用。
 */
sealed class ListRow {
    data class Lib(val lib: Library) : ListRow()

    /**
     * @param hidden 已从媒体库隐藏(M27 MediaHide)。提交给列表时折进来,使隐藏状态
     *   参与内容比较——否则切换隐藏后列表内容「看起来没变」,徽标会停在旧状态。
     */
    data class FileRow(val e: Entry, val hidden: Boolean = false) : ListRow()
}

/**
 * 文件的「视觉语义」:类型 → 图标 + 是否用主色强调。
 *
 * 1.9.71 之前图标散落在文件页 / 媒体页 / 首页最近文件 / 传输行各写一份 `when`,
 * 同一个 mkv 在一处是视频图标、另一处是图片图标;缩略图占位更是一律用图片图标。
 * 现在唯一口径在这里,新增类型只改这一处。
 */
enum class FileVisual { Folder, Video, Image, Audio, Document, Archive, Apk, Other }

/** 按扩展名分类:视频 / 图片 / 音频(播放、缩略图、MIME 判定共用)。 */
object FileKinds {
    val VIDEO = setOf("mp4", "mkv", "mov", "avi", "webm", "m4v", "3gp", "ts", "m2ts", "rmvb", "flv", "wmv", "mpg", "mpeg", "vob", "ogv", "asf")
    val IMAGE = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "avif", "svg")
    val AUDIO = setOf("mp3", "flac", "wav", "aac", "ogg", "m4a", "wma", "opus", "ape")

    /** 文档类:用「带横线的纸张」图标,而不是笼统的空白文件。 */
    val DOCUMENT = setOf(
        "pdf", "doc", "docx", "txt", "md", "rtf", "xls", "xlsx", "csv",
        "ppt", "pptx", "key", "pages", "numbers", "epub", "log", "json", "xml",
    )

    /** 压缩包 / 镜像。 */
    val ARCHIVE = setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "iso", "cab")

    /** 安装包。 */
    val APK = setOf("apk", "aab", "xapk", "ipa")

    /** 文件名的小写扩展名(无扩展名时为空串)。 */
    fun extOf(name: String): String = name.substringAfterLast('.', "").lowercase()

    /** 是否可播放(视频或音频)。 */
    fun isPlayable(name: String): Boolean = extOf(name).let { it in VIDEO || it in AUDIO }

    /** 是否可出缩略图(视频或图片)。 */
    fun hasThumb(name: String): Boolean = extOf(name).let { it in VIDEO || it in IMAGE }

    /** 视觉分类(目录优先)。 */
    fun visualOf(name: String, isDir: Boolean): FileVisual {
        if (isDir) return FileVisual.Folder
        return when (extOf(name)) {
            in VIDEO -> FileVisual.Video
            in IMAGE -> FileVisual.Image
            in AUDIO -> FileVisual.Audio
            in DOCUMENT -> FileVisual.Document
            in ARCHIVE -> FileVisual.Archive
            in APK -> FileVisual.Apk
            else -> FileVisual.Other
        }
    }

    /** 图标资源:与 [visualOf] 一一对应。 */
    fun iconOf(name: String, isDir: Boolean): Int = when (visualOf(name, isDir)) {
        FileVisual.Folder -> R.drawable.ic_folder
        FileVisual.Video -> R.drawable.ic_video
        FileVisual.Image -> R.drawable.ic_image
        FileVisual.Audio -> R.drawable.ic_music
        FileVisual.Document -> R.drawable.ic_doc
        FileVisual.Archive, FileVisual.Apk -> R.drawable.ic_archive
        FileVisual.Other -> R.drawable.ic_file
    }

    /** 媒体类(视频/图片/音频)用主色强调,其余走次级灰,让列表有主次层次。 */
    fun emphasized(name: String, isDir: Boolean): Boolean = when (visualOf(name, isDir)) {
        FileVisual.Video, FileVisual.Image, FileVisual.Audio, FileVisual.Folder -> true
        else -> false
    }

    /** 类型标签(最近文件 / 详情页副标题用):「视频 / 图片 / 文档…」。 */
    fun labelRes(name: String, isDir: Boolean): Int = when (visualOf(name, isDir)) {
        FileVisual.Folder -> R.string.kind_folder
        FileVisual.Video -> R.string.kind_video
        FileVisual.Image -> R.string.kind_image
        FileVisual.Audio -> R.string.kind_audio
        FileVisual.Document -> R.string.kind_document
        FileVisual.Archive -> R.string.kind_archive
        FileVisual.Apk -> R.string.kind_apk
        FileVisual.Other -> R.string.kind_other
    }

    /** 扩展名大写展示(无扩展名返回空串)。 */
    fun extLabel(name: String): String = extOf(name).uppercase(Locale.US)
}

/** 展示用格式化:文件大小与时间。 */
object FileFormat {
    fun size(n: Long): String {
        if (n <= 0) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var v = n.toDouble()
        var i = 0
        while (v >= 1024 && i < units.size - 1) {
            v /= 1024
            i++
        }
        return if (i == 0) "$n B" else String.format(Locale.US, "%.1f %s", v, units[i])
    }

    fun date(ts: Long): String {
        val now = System.currentTimeMillis() / 1000
        val d = java.util.Date(ts * 1000)
        val fmt = if (now - ts < 7 * 86400) "MM-dd HH:mm" else "yyyy-MM-dd"
        return java.text.SimpleDateFormat(fmt, java.util.Locale.getDefault()).format(d)
    }
}

/** 同一行的身份(库 / 条目),不含隐藏徽标,避免状态切换时列表动画错位。 */
internal fun listRowKey(row: ListRow): String = when (row) {
    is ListRow.Lib -> "lib:" + row.lib.id
    is ListRow.FileRow -> "file:" + (row.e.vpath ?: row.e.name)
}

internal fun listRowSameItem(a: ListRow, b: ListRow): Boolean = listRowKey(a) == listRowKey(b)

/** 内容是否一致(身份之外还包括隐藏徽标与条目字段)。 */
internal fun listRowSameContent(a: ListRow, b: ListRow): Boolean = a == b
