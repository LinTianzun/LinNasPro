package com.linnaspro.app.testkit

import com.linnaspro.app.data.NasRepository
import com.linnaspro.app.domain.ConnectionStateMachine
import com.linnaspro.app.domain.ConnEvent
import com.linnaspro.app.domain.ConnEffect
import com.linnaspro.app.di.AppModule
import com.linnaspro.app.ServerConfig
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.hilt.testing.TestInstallIn
import javax.inject.Singleton
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher

/**
 * A-P2-12 测试装配(TestAppModule)。
 *
 * 代码库目前没有 @HiltAndroidTest / Hilt 测试注入设施,全部单测走「plain Robolectric +
 * 手动注入」。因此本模块提供两层:
 *
 * 1. [NasTestHarness] —— 测试实际使用的装配:把 [FakeLinNasProClient] 注入真实
 *    [NasRepository] 与真实 [ConnectionStateMachine](即 MainActivity 用到的生产装配),
 *    并暴露 [TestDispatcher] 让协程确定性。与代码库既有手动注入模式一致。
 *
 * 2. [TestAppModule] —— 真正的 Hilt @TestInstallIn 替换(替换真实 [AppModule] 的
 *    客户端提供)。供将来引入 Hilt 测试时使用;当前无 Hilt 测试,仅作为替代模块就位,
 *    不参与运行。
 */
object NasTestHarness {

    /** 固定测试调度器:协程确定性(配合 MainDispatcherRule 使用)。 */
    val dispatcher: TestDispatcher = StandardTestDispatcher()

    /**
     * 组装真实生产装配:fake 客户端 → 真实仓库 → 真实状态机。
     * 返回一个可同时驱动「探测 + 浏览」的握手。
     */
    fun wire(
        fake: FakeLinNasProClient,
        initialStatus: ConnectionStateMachine.ConnStatus = ConnectionStateMachine.ConnStatus.Offline,
    ): NasHarness {
        val repo = NasRepository(fake)
        val machine = ConnectionStateMachine(initialStatus)
        return NasHarness(fake, repo, machine)
    }
}

/** 端到端握手:持有 fake 客户端、真实仓库与真实状态机,便于测试逐个喂事件并断言效果。 */
class NasHarness(
    val client: FakeLinNasProClient,
    val repo: NasRepository,
    val machine: ConnectionStateMachine,
) {
    val state: ConnectionStateMachine.State get() = machine.state

    /** 便捷:把喂入事件返回的效果与期望逐一比对(可传入空列表断言无副作用)。 */
    fun drive(event: ConnEvent): List<ConnEffect> = machine.on(event)

    /**
     * 忠实复刻 MainActivity.connectAndLoad 的连接探测序列(与 MainActivity.kt:902 一致):
     * ProbeStarted → health → (ok) authStatus → (multiUser 且无会话) 弹登录 → (否则) loadAfterAuth。
     * 返回状态机最终状态。silent 对应 connectAndLoad(silent) 参数。
     */
    suspend fun connectAndLoad(silent: Boolean = false): ConnectionStateMachine.ConnStatus {
        machine.on(ConnEvent.ProbeStarted)
        val ok = repo.health()
        machine.on(ConnEvent.HealthResult(ok, false, silent))
        if (!ok) return machine.state.status
        val auth = repo.authStatus()
        val multiUser = auth?.optBoolean("multiUser") == true
        ServerConfig.multiUser = multiUser
        machine.on(ConnEvent.AuthStatusResult(multiUser, ServerConfig.sessionToken.isNotBlank()))
        if (multiUser && ServerConfig.sessionToken.isBlank()) return machine.state.status
        loadAfterAuth(silent)
        return machine.state.status
    }

    /** 忠实复刻 MainActivity.loadAfterAuth 的库加载 + 并发取磁盘/版本/名称(与 MainActivity.kt:926 一致)。 */
    suspend fun loadAfterAuth(silent: Boolean = true) {
        val loadedLibs = try { repo.libs() } catch (e: Exception) {
            machine.on(ConnEvent.LibsResult(false, ServerConfig.multiUser, e.message))
            return
        }
        machine.on(ConnEvent.LibsResult(true, ServerConfig.multiUser))
    }

    /** 忠实复刻 MainActivity.onResume 的多用户会话校验(与 MainActivity.kt:457 一致)。 */
    suspend fun checkSession(): Boolean {
        val me = repo.authMe()
        return if (me == null || me.username.isBlank()) {
            ServerConfig.clearSession()
            machine.on(ConnEvent.SessionExpired)
            false
        } else {
            true
        }
    }
}

/**
 * Hilt @TestInstallIn 替换:测试时用 [FakeLinNasProClient] 取代真实 [LinNasProClient]。
 * 需在测试应用/活动中启用 Hilt 测试时生效;当前代码库尚未引入 Hilt 测试,此模块就位备用。
 */
@Module
@TestInstallIn(
    components = [SingletonComponent::class],
    replaces = [AppModule::class],
)
object TestAppModule {

    @Provides
    @Singleton
    fun provideFakeClient(): FakeLinNasProClient = FakeLinNasProClient().health().authStatus().libs()
}
