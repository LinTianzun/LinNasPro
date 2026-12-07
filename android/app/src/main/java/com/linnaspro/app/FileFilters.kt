package com.linnaspro.app

/**
 * v1.8.0 文件列表筛选策略(纯函数,不依赖 Android,便于单元测试)。
 * 维度:类型 / 大小 / 时间。文件夹不参与大小筛选;存储库行由调用方放行。
 */
object FileFilters {
    // A-16:扩展名分类只保留一份权威口径 —— 一律引用 FileKinds。
    // 之前这里另存了一套 VIDEO/IMAGE/AUDIO/ARCHIVE(IMAGE 缺 avif/svg、AUDIO 缺 opus/ape),
    // 与 FileKinds、回收站里的私有集合三处不一致,同一个文件在不同页面被判成不同类型。

    /** 服务端可预览 / 解压的归档扩展名(ZIP / TAR / TAR.GZ / TGZ / GZ)。 */
    val EXTRACTABLE = setOf("zip", "tar", "tgz", "gz")

    /** 是否为服务端支持的归档文件(按最后一段扩展名判断)。 */
    fun isExtractableArchive(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in EXTRACTABLE

    const val KB = 1024L
    const val MB = 1024L * 1024
    const val GB = 1024L * 1024 * 1024

    /**
     * @param type  all / dir / video / image / audio / archive / other
     * @param size  all / lt10m / b10_100m / b100m_1g / gt1g
     * @param time  all / today / 7d / 30d
     * @param now   当前时间戳(毫秒),便于测试注入
     */
    fun matches(e: Entry, type: String, size: String, time: String, now: Long): Boolean {
        val ext = e.name.substringAfterLast('.', "").lowercase()
        val okType = when (type) {
            "dir" -> e.isDir
            "video" -> !e.isDir && ext in FileKinds.VIDEO
            "image" -> !e.isDir && ext in FileKinds.IMAGE
            "audio" -> !e.isDir && ext in FileKinds.AUDIO
            "archive" -> !e.isDir && ext in FileKinds.ARCHIVE
            "other" -> !e.isDir && ext !in FileKinds.VIDEO && ext !in FileKinds.IMAGE && ext !in FileKinds.AUDIO
            else -> true   // "all" 或未知
        }
        if (!okType) return false

        if (!e.isDir && size != "all") {
            val okSize = when (size) {
                "lt10m" -> e.size < 10 * MB
                "b10_100m" -> e.size in (10 * MB) until (100 * MB)
                "b100m_1g" -> e.size in (100 * MB) until GB
                "gt1g" -> e.size >= GB
                else -> true
            }
            if (!okSize) return false
        }

        if (time != "all" && e.modTime > 0) {
            val span = when (time) {
                "today" -> 24L * 3600 * 1000
                "7d" -> 7L * 24 * 3600 * 1000
                "30d" -> 30L * 24 * 3600 * 1000
                else -> 0L
            }
            if (span > 0 && now - e.modTime > span) return false
        }
        return true
    }
}
