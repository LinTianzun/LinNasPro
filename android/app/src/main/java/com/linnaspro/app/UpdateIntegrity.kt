package com.linnaspro.app

import java.io.File
import java.security.MessageDigest

/**
 * 更新包完整性校验(B16 #13:评审安全第 13 条「更新包无 hash 校验可降级」)。
 *
 * 服务端在 release/android-version.json 里写入 APK 的 sha256,客户端下载完逐字节比对;
 * 旧服务端没有该字段时 [matches] 返回 true —— 保持向后兼容,不让老服务端把升级路径堵死。
 */
object UpdateIntegrity {

    /** 计算字节数组的 SHA-256,返回小写十六进制。 */
    fun sha256Hex(bytes: ByteArray): String = toHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    /** 流式计算文件的 SHA-256(APK 几 MB,不整读进内存),返回小写十六进制。 */
    fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(128 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return toHex(md.digest())
    }

    /** 大小写不敏感比对;expected 为空视为「清单没给哈希」,返回 true。 */
    fun matches(expected: String, actual: String): Boolean {
        val e = expected.trim().lowercase()
        if (e.isEmpty()) return true
        return e == actual.trim().lowercase()
    }

    private fun toHex(digest: ByteArray): String {
        val hex = "0123456789abcdef"
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            val v = b.toInt() and 0xFF
            sb.append(hex[v ushr 4]).append(hex[v and 0x0F])
        }
        return sb.toString()
    }
}
