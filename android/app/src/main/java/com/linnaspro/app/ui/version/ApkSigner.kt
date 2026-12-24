package com.linnaspro.app.ui.version

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest

/** APK 签名指纹核对结论。 */
internal enum class SignerVerdict { SAME, MISMATCH, UNKNOWN }

/**
 * 安装更新包前核对签名证书 SHA-256 与本机一致,防止被替换成同包名不同签名的包
 * (系统安装器最终也会拒绝,但提前拦下能给出明确提示并删掉坏包)。
 */
internal object ApkSigner {
    fun sha256Hex(bytes: ByteArray): String {
        val d = MessageDigest.getInstance("SHA-256").digest(bytes)
        return d.joinToString("") { "%02x".format(it) }
    }

    /**
     * 纯判定:本机证书指纹列表与 APK 指纹列表逐字节比对。
     * 任一侧读不到证书时返回 UNKNOWN(放行,避免旧系统/个别 ROM 读取失败导致无法更新);
     * APK 的每个签名都必须在当前安装签名集合里,否则 MISMATCH。
     */
    fun verdict(local: List<String>, apk: List<String>): SignerVerdict {
        if (local.isEmpty() || apk.isEmpty()) return SignerVerdict.UNKNOWN
        val set = local.map { it.lowercase() }.toSet()
        return if (apk.all { it.lowercase() in set }) SignerVerdict.SAME else SignerVerdict.MISMATCH
    }

    /** 读取本机已安装包的签名证书 SHA-256 列表。 */
    @Suppress("DEPRECATION")
    fun installedCertSha256(ctx: Context, packageName: String): List<String> = try {
        val pm = ctx.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        certDigests(pm.getPackageInfo(packageName, flags))
    } catch (_: Exception) {
        emptyList()
    }

    /** 读取 APK 文件内的签名证书 SHA-256 列表。 */
    @Suppress("DEPRECATION")
    fun archiveCertSha256(ctx: Context, apk: File): List<String> = try {
        val pm = ctx.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        certDigests(pm.getPackageArchiveInfo(apk.absolutePath, flags))
    } catch (_: Exception) {
        emptyList()
    }

    /** 安装前校验入口:只有明确不一致才返回 false。 */
    fun verify(ctx: Context, apk: File, packageName: String): Boolean =
        verdict(installedCertSha256(ctx, packageName), archiveCertSha256(ctx, apk)) != SignerVerdict.MISMATCH

    @Suppress("DEPRECATION")
    private fun certDigests(info: PackageInfo?): List<String> {
        if (info == null) return emptyList()
        val certs = if (Build.VERSION.SDK_INT >= 28) {
            val si = info.signingInfo ?: return emptyList()
            if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
        } else {
            info.signatures
        }
        return certs?.map { sha256Hex(it.toByteArray()) } ?: emptyList()
    }
}