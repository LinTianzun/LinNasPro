package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText
import com.linnaspro.app.ui.version.VersionPhase
import com.linnaspro.app.ui.version.isRemoteNewer
import com.linnaspro.app.ui.version.ApkSigner
import com.linnaspro.app.ui.version.isGithubPermissionHint
import com.linnaspro.app.ui.version.parseServerVersion
import com.linnaspro.app.ui.version.parseServerError
import com.linnaspro.app.ui.version.githubRepoSettingsUrl
import com.linnaspro.app.ui.sheet.SheetHost
import com.linnaspro.app.ui.sheet.FormSheet
import com.linnaspro.app.ui.sheet.FormSheetState
import com.linnaspro.app.ui.sheet.FormAction
import com.linnaspro.app.ui.sheet.FormActionStyle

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
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import com.linnaspro.app.ui.common.SubSection
import com.linnaspro.app.ui.common.SubNote
import com.linnaspro.app.ui.common.SubKV
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubAction
import com.linnaspro.app.compose.LocalLinNasColors
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.Composable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import com.linnaspro.app.compose.LinNasType

/**
 * 版本检查页:显示本机 App 版本与服务端版本,支持**应用内直接下载并安装更新包**。
 *
 * 服务端接口 GET /api/app/version?token=... 返回
 * {versionName, versionCode, url, notes};若 versionCode 大于本机则可下载。
 * 下载在应用内完成(带进度与速度),完成后用系统安装器打开 APK —— 不用跳浏览器。
 */
class VersionCheckActivity : ScreenScaffold() {
    /** Activity 级 Compose 弹层宿主。 */
    private val sheets = SheetHost(this)


    private val http = TlsTrust.configure(OkHttpClient.Builder())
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

    /** 从 APK 包内读到的真实标识与版本(用于安装前核对,防止装到旧版本包)。 */
    private data class ApkInfo(
        val packageName: String,
        val versionName: String,
        val versionCode: Long,
    )

    override fun title() = getString(R.string.vc_title)

    internal val ui = com.linnaspro.app.ui.version.VersionUiState()

    override fun onCreateScreen() {
        composeScreen {
            com.linnaspro.app.ui.version.VersionScreen(
                ui = ui,
                apkDirectUrl = apkDirectUrl(),
                onCheck = { checkUpdate() },
                onShare = { shareApk() },
                onDownload = { downloadUpdate(it) },
                onOpenWeb = { openWebUpdate() },
                onCopyLink = { copyDirectLink() },
                onOpenGuide = { openGuide() },
            )
        }
        UpdateCheckWorker.dismiss(this)
        load()
    }

    private fun load() {
        lifecycleScope.launch {
            val local = readLocalVersion()
            ui.localLine = local.first
            ui.localCode = local.second
            ui.localName = localNameOf(local.first)
            val serverVersion = try {
                withContext(Dispatchers.IO) { client.version() }
            } catch (_: Exception) {
                ""
            }
            ui.serverLine = serverVersion
            // 「检查更新」只做辅助判断:更新日志默认就要完整显示,
            // 所以进页面时静默拉一次清单(失败不打扰用户)。
            val manifest = withContext(Dispatchers.IO) { runCatching { fetchVersion() }.getOrNull() }
            if (manifest != null) {
                ui.remote = manifest
                ui.channelLine = channelLabel(manifest.source)
                if (isGithubPermissionHint(manifest.message)) showGuide(manifest.message, manifest.repo)
                if (isRemoteNewer(ui.localName, ui.localCode, manifest) && ui.phase == VersionPhase.IDLE) {
                    ui.phase = VersionPhase.AVAILABLE
                }
            }
        }
    }

    /** 从 "v2.4.154 (版本码 364)" 取版本名，供 GitHub 回退缺 versionCode 时按语义版本比较。 */
    private fun localNameOf(line: String): String =
        line.trim().removePrefix("v").substringBefore(" ").substringBefore("(")

    private fun channelLabel(source: String): String = when (source) {
        "github" -> getString(R.string.vc_channel_github)
        "local" -> getString(R.string.vc_channel_local)
        else -> ""
    }

    /** 分享当前安装的 LinNasPro APK 给微信 / QQ / 邮件等 App。 */
    private fun shareApk() {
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
                toast(getString(R.string.vc_share_failed, ErrorText.friendlyText(applicationContext, e, R.string.vc_unknown)))
            }
        }
    }

    /** 浏览器打开更新页兜底(部分机型不允许应用内安装)。 */
    private fun openWebUpdate() {
        var base = ServerConfig.baseUrl.trimEnd('/')
        if (base.isNotBlank() && !base.startsWith("http")) base = "http://$base"
        if (base.isBlank()) {
            toast(getString(R.string.vc_need_server))
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(base)))
        } catch (e: Exception) {
            toast(getString(R.string.vc_cannot_open_browser, ErrorText.friendlyText(applicationContext, e, R.string.vc_unknown)))
        }
    }

    private fun copyDirectLink() {
        val direct = apkDirectUrl()
        if (direct.isNotBlank()) copyToClipboard(direct)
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
        val dest = java.io.File(shareDir(), "linnaspro-share-$verName.apk")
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

    private fun checkUpdate() {
        ui.phase = VersionPhase.CHECKING
        lifecycleScope.launch {
            try {
                val v = withContext(Dispatchers.IO) { fetchVersion(refresh = true) }
                ui.remote = v
                ui.channelLine = channelLabel(v.source)
                when {
                    v.code < 0 -> {
                        ui.errorLine = getString(R.string.vc_parse_failed)
                        ui.phase = VersionPhase.ERROR
                    }
                    isRemoteNewer(ui.localName, ui.localCode, v) -> ui.phase = VersionPhase.AVAILABLE
                    else -> {
                        ui.statusLine = getString(R.string.vc_up_to_date, v.name, v.code)
                        ui.phase = VersionPhase.UP_TO_DATE
                    }
                }
            } catch (e: Exception) {
                ui.errorLine = ErrorText.friendlyText(applicationContext, e, R.string.vc_check_failed)
                ui.phase = VersionPhase.ERROR
                val raw = e.message.orEmpty()
                if (isGithubPermissionHint(raw)) showGuide(raw, "")
            }
        }
    }

    /**
     * v1.8.1:应用内下载更新包 —— 不跳浏览器。
     * 进度与速度实时显示,下载完直接调起系统安装器。
     */
    private fun downloadUpdate(ver: com.linnaspro.app.ui.version.ServerVer) {
        ui.phase = VersionPhase.DOWNLOADING
        ui.progress = null
        ui.statusLine = getString(R.string.vc_prepare_download)
        lifecycleScope.launch {
            val speed = SpeedMeter()
            try {
                val file = withContext(Dispatchers.IO) {
                    downloadApk(ver, speed) { p, _ ->
                        ui.progress = if (p > 0) p / 100f else null
                        ui.statusLine = if (p > 0) {
                            getString(R.string.vc_downloaded_pct, p, SpeedMeter.format(speed.latest()))
                        } else {
                            getString(R.string.vc_downloaded, SpeedMeter.format(speed.latest()))
                        }
                    }
                }
                ui.statusLine = getString(R.string.vc_download_done, file.name, file.length() / 1024 / 1024)
                installApk(file, ver, null)
            } catch (e: Exception) {
                ui.statusLine = getString(R.string.vc_download_failed, ErrorText.friendlyText(applicationContext, e, R.string.vc_unknown))
                ui.errorLine = ui.statusLine
                ui.phase = VersionPhase.ERROR
            }
        }
    }

    /** 授权分享用的临时目录:FileProvider 只暴露 cacheDir 下的 share/ 与 update/(见 res/xml/file_paths.xml)。 */
    private fun shareDir(): File = File(cacheDir, "share").apply { mkdirs() }

    /** 更新包下载目录;与 share/ 分开,避免安装包被当作可分享文件。 */
    private fun updateDir(): File = File(cacheDir, "update").apply { mkdirs() }

    /**
     * 清理缓存目录里的历史更新包(linnaspro-update*.apk),可排除本次目标文件。
     * 只删非空文件;失败静默,避免影响下载/安装主流程。
     */
    private fun cleanCachedUpdateApks(except: File? = null) {
        try {
            updateDir().listFiles()?.forEach { f ->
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

    private fun downloadApk(ver: com.linnaspro.app.ui.version.ServerVer, speed: SpeedMeter, onProgress: (Int, Long) -> Unit): File {
        // B7 起令牌不再拼进 URL,下载同样要走 X-Token 头;漏掉这里会在 /api/app/apk 上拿到 401
        // (2.0.0 的内测反馈即此问题:能查到新版本,下载却报 "HTTP 401")。
        val token = ServerConfig.sessionToken.ifBlank { ServerConfig.token }
        val req = Request.Builder().url(ver.url).get().apply {
            if (token.isNotBlank()) header("X-Token", token)
        }.build()
        http.newCall(req).execute().use { resp ->
            if (resp.code == 401) throw ApiException(getString(R.string.vc_session_expired))
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
            val body = resp.body ?: throw IllegalStateException(getString(R.string.vc_empty_response))
            val total = body.contentLength()
            // 文件名按版本唯一化:不同版本落到不同文件,避免安装器/PackageInstaller 复用同一 content URI 对应的旧包。
            val out = File(updateDir(), "linnaspro-update-${ver.code}-${safeName(ver.name)}.apk")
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
            // B16 #13:清单给了 sha256 就必须逐字节对上 —— 防错误页、防半包、防传输中被替换。
            if (ver.sha256.isNotBlank()) {
                val actual = UpdateIntegrity.sha256Hex(out)
                if (!UpdateIntegrity.matches(ver.sha256, actual)) {
                    out.delete()
                    throw IllegalStateException(getString(R.string.vc_apk_hash_mismatch))
                }
            }
            return out
        }
    }

    /**
     * 校验下载的 APK 后拉起系统安装器。
     * 为什么要先校验:下载可能拿到的是错误页 / 被截断的文件,直接交给安装器往往毫无反应,
     * 用户会以为「点了没反应」。这里检查三件事 —— 存在、体积合理(>1MB)、文件头是 "PK"(APK 本质是 ZIP);
     * 任一不满足就删掉坏包并提示重新下载。
     */
    private fun installApk(file: File, expected: com.linnaspro.app.ui.version.ServerVer, status: TextView? = null) {
        if (!file.exists() || file.length() <= 1024L * 1024L || !hasZipHeader(file)) {
            file.delete()
            toast(getString(R.string.vc_apk_corrupt))
            return
        }
        // B16 #13:拒绝降级 —— 清单若指向比本机更旧的包(被替换 / 回滚),直接拦下。
        if (expected.code > 0 && ui.localCode > 0 && expected.code <= ui.localCode) {
            file.delete()
            toast(getString(R.string.vc_apk_downgrade_blocked))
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
        // 签名证书指纹与本机不一致:安装器也会拒绝,提前拦下并给出明确提示。
        if (!ApkSigner.verify(this, file, packageName)) {
            file.delete()
            toast(getString(R.string.vc_apk_signer_mismatch))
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
            sheets.show {
                FormSheet(
                    FormSheetState(
                        title = getString(R.string.vc_apk_version_mismatch),
                        subtitle = getString(
                            R.string.vc_apk_version_mismatch_sub,
                            info.versionName, info.versionCode, expected.name, expected.code,
                        ),
                        texts = listOf(getString(R.string.vc_apk_deleted_wrong)),
                        actions = listOf(
                            FormAction(getString(R.string.vc_check_again), FormActionStyle.Primary) { _, _ ->
                                sheets.dismiss()
                                checkUpdate()
                            },
                            FormAction(getString(R.string.vc_cancel), FormActionStyle.Tonal) { _, _ -> sheets.dismiss() },
                        ),
                    ),
                    onDismiss = { sheets.dismiss() },
                )
            }
            return
        }
        status?.text = getString(R.string.vc_verified, info.versionName, info.versionCode)
        // API 26+ 必须由用户显式允许「安装未知来源应用」,否则系统安装器会静默失败/被拒。
        if (!canInstallPackages()) {
            pendingInstallFile = file
            sheets.show {
                FormSheet(
                    FormSheetState(
                        title = getString(R.string.vc_need_install_permission),
                        subtitle = getString(R.string.vc_install_permission_sub),
                        texts = listOf(getString(R.string.vc_install_permission_detail)),
                        actions = listOf(
                            FormAction(getString(R.string.vc_go_enable), FormActionStyle.Primary) { _, _ ->
                                sheets.dismiss()
                                try {
                                    // 走 launcher:从设置页返回时会回调,若已授权就自动继续安装(否则用户还得再点一次「下载并安装」)。
                                    installPermissionLauncher.launch(
                                        Intent(
                                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                            Uri.parse("package:$packageName"),
                                        ),
                                    )
                                } catch (e: Exception) {
                                    toast(getString(R.string.vc_cannot_open_settings, ErrorText.friendlyText(applicationContext, e, R.string.vc_unknown)))
                                }
                            },
                            FormAction(getString(R.string.vc_cancel), FormActionStyle.Tonal) { _, _ ->
                                sheets.dismiss()
                                pendingInstallFile = null
                            },
                        ),
                    ),
                    onDismiss = { sheets.dismiss() },
                )
            }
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
            toast(getString(R.string.vc_cannot_open_installer, ErrorText.friendlyText(applicationContext, e, R.string.vc_unknown)))
        }
    }

    /** 服务端 APK 直链:与 fetchVersion 同样的 baseUrl 归一化规则。 */
    private fun apkDirectUrl(): String {
        var base = ServerConfig.baseUrl.trimEnd('/')
        if (base.isBlank()) return ""
        if (!base.startsWith("http")) base = "http://$base"
        return "$base/api/app/apk"
    }

    private fun copyToClipboard(text: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(getString(R.string.vc_link_label), text))
        toast(getString(R.string.vc_link_copied))
    }

    /** GET {baseUrl}/api/app/version,自行拼 URL(不改 LinNasProClient);B7 起令牌走 X-Token 头。 */
    private fun fetchVersion(refresh: Boolean = false): com.linnaspro.app.ui.version.ServerVer {
        var base = ServerConfig.baseUrl.trimEnd('/')
        if (base.isBlank()) throw ApiException(getString(R.string.vc_no_server_config))
        if (!base.startsWith("http")) base = "http://$base"
        val token = ServerConfig.sessionToken.ifBlank { ServerConfig.token }
        val url = "$base/api/app/version" + if (refresh) "?refresh=1" else ""
        val req = Request.Builder().url(url).get().apply {
            if (token.isNotBlank()) header("X-Token", token)
        }.build()
        http.newCall(req).execute().use { resp ->
            val body = resp.body?.string() ?: ""
            when {
                resp.code == 404 -> throw ApiException(parseServerError(body).ifBlank { getString(R.string.vc_server_unsupported) })
                resp.code == 401 -> throw ApiException(getString(R.string.vc_session_expired))
                !resp.isSuccessful -> throw ApiException(
                    getString(R.string.vc_http_failed, resp.code) + parseServerError(body).takeIf { it.isNotBlank() }?.let { ":$it" }.orEmpty(),
                )
            }
            return parseServerVersion(body)
        }
    }

    /** GitHub 通道权限不足时的引导:说明原因并给出仓库设置页链接。 */
    private fun showGuide(raw: String, repo: String) {
        if (ui.guideLine.isNotBlank()) return
        ui.guideLine = getString(R.string.vc_github_guide, raw.take(240))
        ui.guideUrl = githubRepoSettingsUrl(repo)
    }

    private fun openGuide() {
        val url = ui.guideUrl.ifBlank { githubRepoSettingsUrl("") }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            toast(getString(R.string.vc_cannot_open_browser, ErrorText.friendlyText(applicationContext, e, R.string.vc_unknown)))
        }
    }
}
