package com.linnaspro.app

import android.webkit.MimeTypeMap

/**
 * 下载落盘 / SAF 创建文档 / 打开文件共用的 MIME 判定。
 *
 * 不能只依赖 `MimeTypeMap`：部分定制 ROM 上 `.apk` / `.zip` 会返回 null 或被映射成
 * `application/x-zip-compressed`，SAF 的 `createDocument` 会因此返回 null，表现为
 * 「一点下载就操作失败」；系统下载器也会把 APK 存成无法识别的类型。
 */
object DownloadMime {
    /** 压缩包与安装包的扩展名（对话空间快捷入口与文件类型提示共用）。 */
    val ARCHIVE_EXTENSIONS: Set<String> = setOf(
        "zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "apk",
    )

    fun of(name: String): String {
        val ext = name.substringAfterLast('.', "").trim().lowercase()
        if (ext.isEmpty()) return "application/octet-stream"
        return when (ext) {
            "apk" -> "application/vnd.android.package-archive"
            "zip" -> "application/zip"
            "rar" -> "application/vnd.rar"
            "7z" -> "application/x-7z-compressed"
            "tar" -> "application/x-tar"
            "gz", "tgz" -> "application/gzip"
            "bz2" -> "application/x-bzip2"
            "xz" -> "application/x-xz"
            "iso" -> "application/x-iso9660-image"
            "pdf" -> "application/pdf"
            "txt", "log", "md", "json", "xml", "csv" -> "text/plain"
            "epub" -> "application/epub+zip"
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "mp3" -> "audio/mpeg"
            "flac" -> "audio/flac"
            "m4a" -> "audio/mp4"
            "wav" -> "audio/wav"
            "ogg" -> "audio/ogg"
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "gif" -> "image/gif"
            "webp" -> "image/webp"
            "bmp" -> "image/bmp"
            "heic" -> "image/heic"
            else -> runCatching {
                MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            }.getOrNull() ?: "application/octet-stream"
        }
    }

    /** 传入 SAF 选择器的 MIME 列表：压缩包 + APK，并带 octet-stream 兜底未知类型的来源。 */
    val ARCHIVE_PICKER_MIMES: Array<String> = arrayOf(
        "application/zip",
        "application/x-zip-compressed",
        "application/vnd.rar",
        "application/x-rar-compressed",
        "application/x-7z-compressed",
        "application/x-tar",
        "application/gzip",
        "application/x-bzip2",
        "application/x-xz",
        "application/vnd.android.package-archive",
        "application/octet-stream",
    )
}