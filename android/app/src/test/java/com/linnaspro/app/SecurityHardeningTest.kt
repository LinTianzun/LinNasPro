package com.linnaspro.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 评审安全 #15 / #16 / #18 / #22 的源码护栏(纵深防御项)。
 *
 * 这些点都**不改用户可见的主流程**,一旦被回退也很难在测试里观察到,
 * 所以用文本断言把「关键一行」钉住;宁可测试脆弱,也不让防护悄悄消失。
 */
class SecurityHardeningTest {

    private fun readMain(relative: String): String {
        val candidates = listOf(
            File("src/main/$relative"),
            File("app/src/main/$relative"),
            File("../app/src/main/$relative"),
        )
        for (f in candidates) if (f.exists()) return f.readText()
        throw AssertionError("找不到源码文件: $relative")
    }

    @Test
    fun crossHostRedirectStripsCredentials() {
        val http = readMain("java/com/linnaspro/app/HttpCore.kt")
        // 拦截器存在,且按 host:port 判定不一致才处理
        assertTrue("应有 crossHostCredentialStripInterceptor", http.contains("fun crossHostCredentialStripInterceptor"))
        assertTrue("应比较 serverHostPort 与目标", http.contains("if (server != null && server != target)"))
        // 必须真的删掉令牌与设备标识头
        assertTrue(http.contains(".removeHeader(\"X-Token\")"))
        assertTrue(http.contains(".removeHeader(\"Authorization\")"))
        assertTrue(http.contains(".removeHeader(\"X-Device-Id\")"))
        // 必须注册在共享客户端里,且排在补令牌之前
        val stripAt = http.indexOf(".addInterceptor(crossHostCredentialStripInterceptor())")
        val tokenAt = http.indexOf(".addInterceptor(serverTokenInterceptor())")
        assertTrue("共享客户端未注册剥凭据拦截器", stripAt > 0)
        assertTrue("剥凭据拦截器必须排在补令牌之前", tokenAt > 0 && stripAt < tokenAt)
    }

    @Test
    fun sharedHttpHangsNetworkLevelCredentialStrip() {
        // N2-A-1:共享客户端此前只挂应用级剥头(整个 Call 只跑一次),
        // 跨主机 302 重定向的那一跳仍会把 X-Token 带给第三方。网络级拦截器必须也挂上。
        val http = readMain("java/com/linnaspro/app/HttpCore.kt")
        val shared = http.substringAfter("object SharedHttp").substringBefore("fun crossHostCredentialStripInterceptor")
        assertTrue(
            "SharedHttp 必须挂网络级剥凭据拦截器",
            shared.contains(".addNetworkInterceptor(crossHostCredentialStripNetworkInterceptor())"),
        )
    }

    @Test
    fun crossHostStripCoversVaultAndSeriesTokens() {
        // N2-A-4:跨主机剥头清单必须覆盖保险箱 / 系列令牌头。
        val http = readMain("java/com/linnaspro/app/HttpCore.kt")
        val appStrip = http.substringAfter("fun crossHostCredentialStripInterceptor(): Interceptor")
            .substringBefore("fun crossHostCredentialStripNetworkInterceptor")
        val netStrip = http.substringAfter("fun crossHostCredentialStripNetworkInterceptor(): Interceptor")
            .substringBefore("fun serverTokenInterceptor")
        for ((label, body) in listOf("应用级" to appStrip, "网络级" to netStrip)) {
            assertTrue("$label 剥头清单必须含 X-Vault-Token", body.contains(".removeHeader(\"X-Vault-Token\")"))
            assertTrue("$label 剥头清单必须含 X-Series-User", body.contains(".removeHeader(\"X-Series-User\")"))
        }
    }

    @Test
    fun deviceIdIsRandomNotDerived() {
        val prefs = readMain("java/com/linnaspro/app/Prefs.kt")
        val body = prefs.substringAfter("fun deviceId(): String {").substringBefore("private var activeSessionToken")
        assertTrue("设备标识必须用随机 UUID", body.contains("UUID.randomUUID()"))
        assertTrue("设备标识必须持久化", body.contains("putString(KEY_DEVICE_ID"))
        assertFalse("不得再从 ANDROID_ID 派生", body.contains("ANDROID_ID"))
        assertFalse("不得再算 SHA-256 派生值", body.contains("MessageDigest"))
    }

    @Test
    fun shareTextEntryIsNotABroadTextTarget() {
        val manifest = readMain("AndroidManifest.xml")
        val receiver = manifest.substringAfter("android:name=\".ShareReceiverActivity\"")
            .substringBefore("</activity>")
        assertFalse("ShareReceiver 不应再单独声明 text/plain", receiver.contains("mimeType=\"text/plain\""))
        assertTrue("文件分享入口仍需保留", receiver.contains("mimeType=\"*/*\""))
        // 纯文字来源必须有页面内提示
        val data = readMain("java/com/linnaspro/app/ui/share/ShareReceiverData.kt")
        assertTrue(data.contains("val textFromOtherApp: Boolean = false"))
        val screen = readMain("java/com/linnaspro/app/ui/share/ShareReceiverScreen.kt")
        assertTrue(screen.contains("R.string.share_text_external_hint"))
    }

    @Test
    fun discoveredServersNeedConfirmation() {
        val screen = readMain("java/com/linnaspro/app/ui/connect/ServerConnectScreen.kt")
        assertTrue("ConnectServer 需要 verified 字段", screen.contains("val verified: Boolean = true"))
        assertTrue("需要 pendingUnverified 状态", screen.contains("var pendingUnverified by mutableStateOf<ConnectServer?>(null)"))
        assertTrue("列表要标注未验证", screen.contains("R.string.connect_unverified_badge"))

        val activity = readMain("java/com/linnaspro/app/ServerConnectActivity.kt")
        assertTrue("扫描结果必须标为未验证", activity.contains("verified = false"))
        assertTrue("连接未验证设备前必须确认", activity.contains("R.string.connect_unverified_title"))
        assertTrue("确认框要有取消/确认两条路径", activity.contains("state.pendingUnverified = null"))
    }

    @Test
    fun newStringsExistInBothLocales() {
        val zh = readMain("res/values/strings.xml")
        val en = readMain("res/values-en/strings.xml")
        val names = listOf(
            "connect_unverified_badge",
            "connect_unverified_title",
            "connect_unverified_msg",
            "connect_unverified_ok",
            "share_text_external_hint",
        )
        for (n in names) {
            assertTrue("中文缺少字符串 $n", zh.contains("name=\"$n\""))
            assertTrue("英文缺少字符串 $n", en.contains("name=\"$n\""))
        }
    }

    @Test
    fun playerRedirectStripsCredentialsViaOkHttpNetworkInterceptor() {
        // A-P1-3: 播放器数据源改走 OkHttp,并挂「网络级」剥凭据拦截器(重定向每一跳都跑)。
        val playerController = readMain("java/com/linnaspro/app/PlayerController.kt")
        assertTrue("播放器数据源必须走 OkHttpDataSource", playerController.contains("OkHttpDataSource.Factory(PlayerHttp.client)"))
        assertFalse("播放器不得再使用 DefaultHttpDataSource", playerController.contains("DefaultHttpDataSource"))

        val playerHttp = readMain("java/com/linnaspro/app/PlayerHttp.kt")
        assertTrue("PlayerHttp 必须挂网络级剥凭据拦截器", playerHttp.contains(".addNetworkInterceptor(crossHostCredentialStripNetworkInterceptor())"))
        assertTrue("PlayerHttp 必须挂补令牌拦截器", playerHttp.contains(".addInterceptor(serverTokenInterceptor())"))
        assertTrue(
            "PlayerHttp 必须先剥再补",
            playerHttp.indexOf("crossHostCredentialStripInterceptor()") < playerHttp.indexOf("serverTokenInterceptor()"),
        )

        val core = readMain("java/com/linnaspro/app/HttpCore.kt")
        assertTrue("应有网络级剥凭据拦截器", core.contains("fun crossHostCredentialStripNetworkInterceptor"))
        val netStrip = core.substringAfter("fun crossHostCredentialStripNetworkInterceptor").substringBefore("chain.proceed(request)")
        assertTrue("网络级也要剥 X-Token", netStrip.contains(".removeHeader(\"X-Token\")"))

        val transfer = readMain("java/com/linnaspro/app/transfer/TransferService.kt")
        assertTrue("下载链路同样要挂网络级剥凭据拦截器", transfer.contains("crossHostCredentialStripNetworkInterceptor()"))
    }

    @Test
    fun offlineDownloadNotificationChecksPermissionBeforePosting() {
        // A-P1-4: Android 13+ 未授 POST_NOTIFICATIONS 时不得因 notify() 抛异常把下载判失败。
        val dl = readMain("java/com/linnaspro/app/OfflineDownloadWorker.kt")
        assertTrue("无通知权限时必须跳过通知", dl.contains("if (!canNotify(applicationContext)) return"))
        assertTrue("notify() 的 SecurityException 必须被吞掉", dl.contains("catch (_: SecurityException)"))
        val np = readMain("java/com/linnaspro/app/NotifyPermission.kt")
        assertTrue("canNotify 必须检查 POST_NOTIFICATIONS", np.contains("Manifest.permission.POST_NOTIFICATIONS"))
    }
}
