package com.linnaspro.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 版本检查页:显示本机 App 版本与服务端版本,支持**应用内直接下载并安装更新包**。
 *
 * 服务端接口 GET /api/app/version?token=... 返回
 * {versionName, versionCode, url, notes};若 versionCode 大于本机则可下载。
 * 下载在应用内完成(带进度与速度),完成后用系统安装器打开 APK —— 不用跳浏览器。
 */
class VersionCheckActivity : ScreenScaffold() {

    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()

    /** 待安装的 APK:用户去「未知来源」设置页授权后,回到本页自动重试安装一次。 */
    private var pendingInstallFile: File? = null

    /**
     * 为什么用 ActivityResultLauncher 而不是 onResume:
     * 「安装未知来源应用」只能由用户在系统设置页手动开启,代码无法直接授予。
     * 用 launcher 只在「从设置页返回」这一确切时机回调,避免首次显示页面或其他原因回到前台时误触发安装。
     * 回调里先清空 pendingInstallFile,保证无论用户是否开启都只自动重试一次,不会反复弹设置页形成死循环。
     */
    private val installPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        val file = pendingInstallFile
        pendingInstallFile = null
        if (file != null && file.exists()) {
            if (canInstallPackages()) {
                // 授权成功:自动继续安装一次。
                launchInstaller(file)
            } else {
                toast(getString(R.string.vc_install_permission_sub))
            }
        }
    }

    /**
     * 安装器返回后的回调:RESULT_OK 表示系统已接受安装,顺手清掉缓存里的更新包,
     * 避免 linnaspro-update*.apk 越堆越多,也避免旧包被安装器/包管理器再次复用。
     */
    private val installResultLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            cleanCachedUpdateApks()
        }
    }

    private data class ServerVer(
        val code: Long,
        val name: String,
        val url: String,
        val notes: String,
    )

    /** 从 APK 包内读到的真实标识与版本(用于安装前核对,防止装到旧版本包)。 */
    private data class ApkInfo(
        val packageName: String,
        val versionName: String,
        val versionCode: Long,
    )

    override fun title() = getString(R.string.vc_title)

    override fun onCreateScreen() {
        load()
    }

    private fun load() {
        clearContent()
        addText(getString(R.string.vc_loading))
        lifecycleScope.launch {
            val local = readLocalVersion()
            val serverVersion = try {
                withContext(Dispatchers.IO) { client.version() }
            } catch (_: Exception) {
                ""
            }
            clearContent()
            addRow(getString(R.string.vc_local_version), local.first)
            addRow(getString(R.string.vc_server_version), serverVersion.ifBlank { getString(R.string.vc_read_failed) })
            addButton(getString(R.string.vc_check_update)) { checkUpdate(local.second) }
            addShareApkButton()
        }
    }

    /** 分享当前安装的 LinNasPro APK 给微信 / QQ / 邮件等 App。 */
    private fun addShareApkButton() {
        addTonalButton(getString(R.string.vc_share_apk)) {
            lifecycleScope.launch {
                val file = withContext(Dispatchers.IO) { copyInstalledApk() }
                if (file == null) {
                    toast(getString(R.string.vc_cannot_read_apk))
                    return@launch
                }
                try {
                    val uri = FileProvider.getUriForFile(this@VersionCheckActivity, "$packageName.fileprovider", file)
                    val local = readLocalVersion()
                    startActivity(Intent(Intent.ACTION_SEND).apply {
                        type = "application/vnd.android.package-archive"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, "LinNasPro v${local.first}")
                        putExtra(Intent.EXTRA_TEXT, getString(R.string.vc_share_text))
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    })
                } catch (e: Exception) {
                    toast(getString(R.string.vc_share_failed, e.message ?: getString(R.string.vc_unknown)))
                }
            }
        }
    }

    /**
     * 把 `/data/app/.../base.apk` copy 到 cacheDir 并返回副本路径,供 FileProvider 授权分享。
     * 不直接暴露 sourceDir:FileProvider 不允许分享 root-path 以外的系统目录。
     * 副本命名 linnaspro-share-<versionName>-<code>.apk,便于接收方识别。
     */
    private fun copyInstalledApk(): File? {
        val src = packageManager.getApplicationInfo(packageName, 0).sourceDir
            ?: return null
        val srcFile = java.io.File(src)
        if (!srcFile.exists() || srcFile.length() <= 0) return null
        val local = readLocalVersion()
        val verName = safeName(local.first.substringBefore(" ("))
        val dest = java.io.File(cacheDir, "linnaspro-share-$verName.apk")
        if (dest.exists()) dest.delete()
        return try {
            java.io.FileInputStream(srcFile).use { input ->
                java.io.FileOutputStream(dest).use { output -> input.copyTo(output) }
            }
            if (dest.exists() && dest.length() > 0) dest else null
        } catch (_: Exception) {
            null
        }
    }

    /** 读取本机 versionName / versionCode(用 PackageManager,不用 BuildConfig)。 */
    private fun readLocalVersion(): Pair<String, Long> = try {
        val pm = applicationContext.packageManager
        val info = pm.getPackageInfo(applicationContext.packageName, 0)
        val name = info.versionName ?: getString(R.string.vc_unknown)
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        getString(R.string.vc_version_line, name, code) to code
    } catch (_: Exception) {
        getString(R.string.vc_unknown) to 0L
    }

    private fun checkUpdate(localCode: Long) {
        clearContent()
        addText(getString(R.string.vc_checking))
        lifecycleScope.launch {
            try {
                val ver = withContext(Dispatchers.IO) { fetchVersion() }
                clearContent()
                if (ver.code > localCode) {
                    addRow(getString(R.string.vc_new_version), getString(R.string.vc_version_line, ver.name, ver.code))
                    if (ver.notes.isNotBlank()) addText(getString(R.string.vc_release_notes, ver.notes))
                    if (ver.url.isNotBlank()) {
                        addButton(getString(R.string.vc_download_install)) { downloadUpdate(ver) }
                    } else {
                        addText(getString(R.string.vc_no_download_url))
                    }
                    // 兜底入口:应用内安装若被系统拦截(如未开未知来源、厂商限制),可改用浏览器下载安装。
                    addWebUpdateSection()
                } else if (ver.code < 0) {
                    addText(getString(R.string.vc_parse_failed))
                } else {
                    addText(getString(R.string.vc_up_to_date, ver.name, ver.code))
                }
                addButton(getString(R.string.vc_check_again)) { checkUpdate(localCode) }
                addShareApkButton()
            } catch (e: Exception) {
                clearContent()
                addText(e.message ?: getString(R.string.vc_check_failed))
                addButton(getString(R.string.vc_recheck)) { checkUpdate(localCode) }
                addShareApkButton()
            }
        }
    }

    /**
     * v1.8.1:应用内下载更新包 —— 不跳浏览器。
     * 进度与速度实时显示,下载完直接调起系统安装器。
     */
    private fun downloadUpdate(ver: ServerVer) {
        clearContent()
        addRow(getString(R.string.vc_downloading), getString(R.string.vc_version_line, ver.name, ver.code))
        val status = addLiveText(getString(R.string.vc_prepare_download))
        lifecycleScope.launch {
            val speed = SpeedMeter()
            try {
                val file = withContext(Dispatchers.IO) { downloadApk(ver, speed) { p, total ->
                    status.text = if (total > 0)
                        getString(R.string.vc_downloaded_pct, p, SpeedMeter.format(speed.latest()))
                    else getString(R.string.vc_downloaded, SpeedMeter.format(speed.latest()))
                } }
                status.text = getString(R.string.vc_download_done, file.name, file.length() / 1024 / 1024)
                installApk(file, ver, status)
            } catch (e: Exception) {
                status.text = getString(R.string.vc_download_failed, e.message ?: getString(R.string.vc_unknown))
                addButton(getString(R.string.vc_retry)) { downloadUpdate(ver) }
            }
        }
    }

    /** 加一行可实时更新的文本。 */
    private fun addLiveText(initial: String): TextView {
        val tv = TextView(this).apply {
            text = initial
            textSize = 13f
            setTextColor(ThemeColors.textDim(this@VersionCheckActivity))
            setPadding(0, dp(6), 0, dp(6))
        }
        content.addView(
            tv,
            android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )
        return tv
    }

    /**
     * 清理缓存目录里的历史更新包(linnaspro-update*.apk),可排除本次目标文件。
     * 只删非空文件;失败静默,避免影响下载/安装主流程。
     */
    private fun cleanCachedUpdateApks(except: File? = null) {
        try {
            cacheDir.listFiles()?.forEach { f ->
                if (f.isFile &&
                    f.name.startsWith("linnaspro-update") &&
                    (except == null || f.absolutePath != except.absolutePath) &&
                    f.length() > 0
                ) {
                    f.delete()
                }
            }
        } catch (_: Exception) {
        }
    }

    /** 版本名里的非字母数字点替换成 "_",用于安全地拼进文件名。 */
    private fun safeName(name: String): String {
        val s = name.replace(Regex("[^A-Za-z0-9.]"), "_")
        return s.ifBlank { "ver" }
    }

    /** 读取 APK 包内真实的应用标识与版本号;解析失败返回 null。 */
    private fun readApkInfo(file: File): ApkInfo? = try {
        val info = packageManager.getPackageArchiveInfo(file.absolutePath, 0)
        if (info == null) {
            null
        } else {
            val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
            ApkInfo(
                packageName = info.packageName ?: "",
                versionName = info.versionName ?: "",
                versionCode = code,
            )
        }
    } catch (_: Exception) {
        null
    }

    private fun downloadApk(ver: ServerVer, speed: SpeedMeter, onProgress: (Int, Long) -> Unit): File {
        val req = Request.Builder().url(ver.url).get().build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            val body = resp.body ?: throw IllegalStateException(getString(R.string.vc_empty_response))
            val total = body.contentLength()
            // 文件名按版本唯一化:不同版本落到不同文件,避免安装器/PackageInstaller 复用同一 content URI 对应的旧包。
            val out = File(cacheDir, "linnaspro-update-${ver.code}-${safeName(ver.name)}.apk")
            // 顺势清掉其它历史更新包(排除本次目标),防止旧包残留被安装器再次复用。
            cleanCachedUpdateApks(except = out)
            if (out.exists()) out.delete()
            var received = 0L
            var lastPct = -1
            val buf = ByteArray(128 * 1024)
            body.byteStream().use { input ->
                FileOutputStream(out).use { output ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        received += n
                        val pct = if (total > 0) ((received * 100) / total).toInt() else 0
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct, total)
                        }
                    }
                }
            }
            if (total > 0 && received != total) throw IllegalStateException(getString(R.string.vc_incomplete))
            return out
        }
    }

    /**
     * 校验下载的 APK 后拉起系统安装器。
     * 为什么要先校验:下载可能拿到的是错误页 / 被截断的文件,直接交给安装器往往毫无反应,
     * 用户会以为「点了没反应」。这里检查三件事 —— 存在、体积合理(>1MB)、文件头是 "PK"(APK 本质是 ZIP);
     * 任一不满足就删掉坏包并提示重新下载。
     */
    private fun installApk(file: File, expected: ServerVer, status: TextView? = null) {
        if (!file.exists() || file.length() <= 1024L * 1024L || !hasZipHeader(file)) {
            file.delete()
            toast(getString(R.string.vc_apk_corrupt))
            return
        }
        // 核心:安装前核对包内真实版本号,防止装到上一个版本的包(不能只靠界面显示)。
        val info = readApkInfo(file)
        if (info == null) {
            file.delete()
            toast(getString(R.string.vc_apk_unparsable))
            return
        }
        if (info.packageName != packageName) {
            file.delete()
            toast(getString(R.string.vc_apk_package_mismatch, info.packageName))
            return
        }
        val mismatch = if (expected.code > 0) {
            info.versionCode != expected.code
        } else {
            // 服务端未给版本码的兜底扫描模式:仅在双方版本名都非空且不一致时判定不符。
            expected.name.isNotBlank() && info.versionName.isNotBlank() && expected.name != info.versionName
        }
        if (mismatch) {
            file.delete()
            Sheet(
                this,
                getString(R.string.vc_apk_version_mismatch),
                getString(R.string.vc_apk_version_mismatch_sub, info.versionName, info.versionCode, expected.name, expected.code),
            )
                .text(getString(R.string.vc_apk_deleted_wrong))
                .primary(getString(R.string.vc_check_again)) { checkUpdate(readLocalVersion().second) }
                .tonal(getString(R.string.vc_cancel)) {}
                .show()
            return
        }
        status?.text = getString(R.string.vc_verified, info.versionName, info.versionCode)
        // API 26+ 必须由用户显式允许「安装未知来源应用」,否则系统安装器会静默失败/被拒。
        if (!canInstallPackages()) {
            pendingInstallFile = file
            Sheet(this, getString(R.string.vc_need_install_permission), getString(R.string.vc_install_permission_sub))
                .text(getString(R.string.vc_install_permission_detail))
                .primary(getString(R.string.vc_go_enable)) {
                    try {
                        // 走 launcher:从设置页返回时会回调,若已授权就自动继续安装(否则用户还得再点一次「下载并安装」)。
                        installPermissionLauncher.launch(
                            Intent(
                                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.parse("package:$packageName"),
                            ),
                        )
                    } catch (e: Exception) {
                        toast(getString(R.string.vc_cannot_open_settings, e.message ?: getString(R.string.vc_unknown)))
                    }
                }
                .tonal(getString(R.string.vc_cancel)) { pendingInstallFile = null }
                .show()
            return
        }
        launchInstaller(file)
    }

    /** API 26(O)以上才需要查询「是否允许安装未知来源应用」;更低版本默认允许。 */
    private fun canInstallPackages(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()

    /** 读取前两个字节判断是否为 ZIP(合法 APK 的魔数是 "PK")。 */
    private fun hasZipHeader(file: File): Boolean = try {
        file.inputStream().use { input ->
            val head = ByteArray(2)
            input.read(head) == 2 &&
                head[0] == 'P'.code.toByte() &&
                head[1] == 'K'.code.toByte()
        }
    } catch (_: Exception) {
        false
    }

    /** 真正拉起系统安装器;失败时给出具体原因并引导改用浏览器更新页。 */
    private fun launchInstaller(file: File) {
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            // setDataAndType 必须一次性设置:分两步 setData / setType 会互相清空(Android 7+ 常见坑)。
            // 走 installResultLauncher 以便安装结束(RESULT_OK)后清理缓存更新包。
            installResultLauncher.launch(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                // Activity 上下文不需要 FLAG_ACTIVITY_NEW_TASK,加上反而可能让返回落到桌面;只需临时读授权。
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        } catch (e: Exception) {
            toast(getString(R.string.vc_cannot_open_installer, e.message ?: getString(R.string.vc_unknown)))
        }
    }

    /** 服务端 APK 直链:与 fetchVersion 同样的 baseUrl 归一化规则。 */
    private fun apkDirectUrl(): String {
        var base = ServerConfig.baseUrl.trimEnd('/')
        if (base.isBlank()) return ""
        if (!base.startsWith("http")) base = "http://$base"
        return "$base/api/app/apk"
    }

    /**
     * 「网页更新」入口:跳系统浏览器打开更新页,并展示/复制 APK 直链。
     * 为什么要有它:部分机型(尤其 Android 14+/16)对应用内安装限制很严,浏览器下载再从「下载」点开
     * 是最稳妥的兜底路径,因此这里把它作为一等入口而不是隐藏文案。
     */
    private fun addWebUpdateSection() {
        var base = ServerConfig.baseUrl.trimEnd('/')
        if (base.isNotBlank() && !base.startsWith("http")) base = "http://$base"
        addTonalButton(getString(R.string.vc_open_web_update)) {
            if (base.isBlank()) {
                toast(getString(R.string.vc_need_server))
            } else {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(base)))
                } catch (e: Exception) {
                    toast(getString(R.string.vc_cannot_open_browser, e.message ?: getString(R.string.vc_unknown)))
                }
            }
        }
        val direct = apkDirectUrl()
        if (direct.isNotBlank()) {
            addText(getString(R.string.vc_direct_link, direct))
            addTonalButton(getString(R.string.vc_copy_link)) { copyToClipboard(direct) }
        }
        addText(getString(R.string.vc_web_hint))
    }

    private fun copyToClipboard(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(getString(R.string.vc_link_label), text))
        toast(getString(R.string.vc_link_copied))
    }

    /** GET {baseUrl}/api/app/version?token=...,自行拼 URL(不改 LinNasProClient)。 */
    private fun fetchVersion(): ServerVer {
        var base = ServerConfig.baseUrl.trimEnd('/')
        if (base.isBlank()) throw ApiException(getString(R.string.vc_no_server_config))
        if (!base.startsWith("http")) base = "http://$base"
        val token = ServerConfig.sessionToken.ifBlank { ServerConfig.token }
        val q = if (token.isBlank()) "" else "?token=" + URLEncoder.encode(token, "UTF-8")
        val req = Request.Builder().url("$base/api/app/version$q").get().build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string() ?: ""
            when {
                resp.code == 404 -> throw ApiException(getString(R.string.vc_server_unsupported))
                resp.code == 401 -> throw ApiException(getString(R.string.vc_session_expired))
                !resp.isSuccessful -> throw ApiException(getString(R.string.vc_http_failed, resp.code))
            }
            val o = JSONObject(body)
            return ServerVer(
                code = o.optLong("versionCode", -1L),
                name = o.optString("versionName", ""),
                url = o.optString("url", ""),
                notes = o.optString("notes", ""),
            )
        }
    }
}
