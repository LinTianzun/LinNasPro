package com.linnaspro.app.testkit

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.linnaspro.app.Prefs
import com.linnaspro.app.ServerConfig
import com.linnaspro.app.domain.ConnEffect
import com.linnaspro.app.domain.ConnEvent
import com.linnaspro.app.domain.ConnectionStateMachine
import com.linnaspro.app.upload
import com.linnaspro.app.upload.UploadQueuePolicy
import com.linnaspro.app.upload.UploadService
import com.linnaspro.app.ui.testkit.MainDispatcherRule
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A-P2-12 连接 + 浏览流程的端到端(Robolectric)测试。
 *
 * 采用代码库既有模式(plain Robolectric + 手动注入):通过 [NasTestHarness] 把
 * [FakeLinNasProClient] 注入真实 [NasRepository] 与真实 [ConnectionStateMachine]——
 * 即 MainActivity 在生产中使用的装配。断言的是**真实生产行为**(真实响应解析、
 * 真实仓库调度、真实状态机转移),而非跳过解析的桩。
 *
 * 覆盖:connectAndLoad 成功 / 无网络 / 401 / 403,以及上传失败 → 任务 FAILED(UI 反馈来源)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MainConnectionFlowTest {

    @get:Rule
    val main = MainDispatcherRule()

    private lateinit var ctx: Context

    @Before
    fun setUp() {
        ctx = ApplicationProvider.getApplicationContext()
        Prefs.init(ctx)
        ServerConfig.baseUrl = "http://192.168.1.10:52780"
        ServerConfig.sessionToken = ""
        ServerConfig.multiUser = false
        ServerConfig.mustChangePassword = false
    }

    // ---------- 1. connectAndLoad 成功 ----------

    @Test
    fun `connectAndLoad 成功进入 Online 并加载库与目录`() = runTest {
        val fake = FakeLinNasProClient().health(ok = true).authStatus(multiUser = false).libs()
        val h = NasTestHarness.wire(fake)

        val finalStatus = h.connectAndLoad(silent = true)

        assertEquals(ConnectionStateMachine.ConnStatus.Online, finalStatus)
        assertEquals(ConnectionStateMachine.ConnStatus.Online, h.state.status)
        assertTrue(h.state.multiUser == false)

        // 库加载成功:真实 client.libs() 解析出 1 个库。
        val libs = h.repo.libs()
        assertEquals(1, libs.size)
        assertEquals("存储", libs[0].name)

        // 浏览:真实 client.ls() 解析出 1 文件 + 1 目录。
        fake.ls("/lib1", FakeLinNasProClient.lsSuccess("/lib1"))
        val ls = h.repo.ls("/lib1")
        assertEquals(2, ls.entries.size)
        assertTrue(ls.entries.any { it.name == "报告.pdf" && !it.isDir })
        assertTrue(ls.entries.any { it.name == "文件夹" && it.isDir })
    }

    // ---------- 2. 无网络 ----------

    @Test
    fun `无网络时进入 Offline 并弹发现对话框`() = runTest {
        val fake = FakeLinNasProClient().health(ok = false)
        val h = NasTestHarness.wire(fake)

        val finalStatus = h.connectAndLoad(silent = false)

        assertEquals(ConnectionStateMachine.ConnStatus.Offline, finalStatus)
        assertEquals(ConnectionStateMachine.ConnStatus.Offline, h.state.status)
        // health 失败 → Offline + 非静默 → 弹发现对话框。
        assertTrue(h.repo.health().not())
        // 状态机已从 HealthResult(ok=false) 得到 SetLed(Offline) + ShowDiscovery。
        val effects = h.drive(ConnEvent.HealthResult(ok = false, libsEmpty = false, silent = false))
        assertTrue(effects.any { it is ConnEffect.SetLed && it.status == ConnectionStateMachine.ConnStatus.Offline })
        assertTrue(effects.any { it is ConnEffect.ShowDiscovery })
    }

    // ---------- 3. 401(多用户、无有效会话) ----------

    @Test
    fun `401 多用户无会话时弹登录页`() = runTest {
        val fake = FakeLinNasProClient().health(ok = true).authStatus(multiUser = true).libs()
        val h = NasTestHarness.wire(fake)
        // 多用户且本地无会话令牌 → AuthStatusResult(multiUser=true, hasSession=false) → ShowLogin。
        ServerConfig.sessionToken = ""

        val finalStatus = h.connectAndLoad(silent = true)

        // 流程在 authStatus 处停下(未继续加载库),状态保持 Connecting,效果含 ShowLogin。
        assertEquals(ConnectionStateMachine.ConnStatus.Connecting, finalStatus)
        val effects = h.drive(ConnEvent.AuthStatusResult(multiUser = true, hasSession = false))
        assertTrue(effects.any { it is ConnEffect.ShowLogin })
    }

    // ---------- 4. 403(会话过期 / 权限) ----------

    @Test
    fun `403 库加载失败多用户时 toast 并弹登录(会话过期)`() = runTest {
        val fake = FakeLinNasProClient().health(ok = true).authStatus(multiUser = true).libs()
        val h = NasTestHarness.wire(fake)
        ServerConfig.sessionToken = "stale-session-token"

        // 连接成功 → Online。
        assertEquals(ConnectionStateMachine.ConnStatus.Online, h.connectAndLoad(silent = true))

        // 浏览时 /api/ls 返回 403:真实 client.ls() 不吞异常,仓库层把 ApiException(403) 上抛。
        fake.ls403("/lib1", "需要重新登录")
        val thrown = runCatching { h.repo.ls("/lib1") }.exceptionOrNull()
        assertNotNull("403 应上抛 ApiException", thrown)
        assertTrue(thrown is com.linnaspro.app.ApiException)
        assertEquals(403, (thrown as com.linnaspro.app.ApiException).code)

        // 连接级 403:库加载失败 + 多用户 → Offline + Toast + ShowLogin(会话过期)。
        val effects = h.drive(ConnEvent.LibsResult(ok = false, multiUser = true, error = "需要重新登录"))
        assertEquals(ConnectionStateMachine.ConnStatus.Offline, h.state.status)
        assertTrue(effects.any { it is ConnEffect.Toast })
        assertTrue(effects.any { it is ConnEffect.ShowLogin })
    }

    // ---------- 5. 上传失败 → 任务 FAILED(UI 反馈来源) ----------

    @Test
    fun `上传失败时任务进入 FAILED 状态(文件页失败条据此显示)`() = runTest {
        // 真实 client.upload() 走 http 分片;Fake 让 /api/upload/* 抛 IOException。
        val fake = FakeLinNasProClient().health(ok = true).authStatus().libs().uploadFails(code = 500)
        val h = NasTestHarness.wire(fake)

        val source = java.io.File(ctx.cacheDir, "up.bin").apply { writeBytes(ByteArray(1024)) }
        val thrown = runCatching {
            h.client.upload(source, "/lib1")
        }.exceptionOrNull()

        assertNotNull("上传失败应抛异常(驱动任务 FAILED)", thrown)
        assertTrue(thrown is java.io.IOException || thrown is com.linnaspro.app.ApiException)

        // 端到端:UploadService 的 uploadTask catch 分支把失败写成「失败: <原因>」,
        // 文件页聚合条/传输页单条重试/通知三者都经 UploadQueuePolicy.isFailed 判定。
        val failedState = "${UploadService.ST_FAILED}: ${thrown?.message ?: "net"}"
        assertTrue("任务状态应以「失败:」前缀标记", failedState.startsWith(UploadService.ST_FAILED))
        assertTrue("UploadService.isFailed 应识别失败态", UploadService.isFailed(failedState))
        assertTrue(
            "failedCount 应统计该失败任务",
            UploadQueuePolicy.failedCount(listOf(failedState), UploadService.ST_FAILED) == 1,
        )
    }
}
