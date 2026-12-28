package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 下载 MIME 判定：APK / 压缩包必须走显式映射，不能依赖 ROM 的 MimeTypeMap。 */
class DownloadMimeTest {
    @Test fun apkAndArchivesHaveStableMime() {
        assertEquals("application/vnd.android.package-archive", DownloadMime.of("linNasProMax-0.20.1-release.apk"))
        assertEquals("application/vnd.android.package-archive", DownloadMime.of("APP.APK"))
        assertEquals("application/zip", DownloadMime.of("打包.zip"))
        assertEquals("application/vnd.rar", DownloadMime.of("a.rar"))
        assertEquals("application/x-7z-compressed", DownloadMime.of("a.7z"))
        assertEquals("application/x-tar", DownloadMime.of("a.tar"))
        assertEquals("application/gzip", DownloadMime.of("a.tar.gz"))
        assertEquals("application/epub+zip", DownloadMime.of("书.epub"))
        assertEquals("application/octet-stream", DownloadMime.of("noext"))
    }

    @Test fun archivePickerCoversApkAndZip() {
        val mimes = DownloadMime.ARCHIVE_PICKER_MIMES.toSet()
        assertTrue("application/vnd.android.package-archive" in mimes)
        assertTrue("application/zip" in mimes)
        assertTrue("application/x-7z-compressed" in mimes)
        assertTrue("application/octet-stream" in mimes)
        assertTrue("apk" in DownloadMime.ARCHIVE_EXTENSIONS)
        assertTrue("zip" in DownloadMime.ARCHIVE_EXTENSIONS)
    }
}