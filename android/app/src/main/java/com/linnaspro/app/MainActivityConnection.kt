// MainActivity 连接流程:连接状态灯 / 状态机副作用 / 探活 / 登录与登录后加载 / 首启向导。
// 从 MainActivity.kt 拆出(2026-12-21,纯重构),行为与原私有方法一致,宿主成员改为 internal 供同模块访问。
package com.linnaspro.app

import android.content.Intent
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.domain.ConnEffect
import com.linnaspro.app.domain.ConnEvent
import com.linnaspro.app.domain.ConnectionStateMachine
import com.linnaspro.app.ui.tabs.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun MainActivity.setConnState(state: String) {
    val (color, label) = when (state) {
        "online" -> R.color.mint to getString(R.string.ui_connected)
        "connecting" -> R.color.amber to getString(R.string.ui_connecting)
        else -> R.color.danger to getString(R.string.main_status_disconnected)
    }
    binding.connDot.backgroundTintList = ContextCompat.getColorStateList(this, color)
    binding.connText.text = label
    meConnected.value = state == "online"
}

/** 执行连接状态机产出的副作用(点灯/弹窗/跳登录/清会话/toast)。 */
internal fun MainActivity.applyConnEffects(effects: List<ConnEffect>) {
    for (fx in effects) when (fx) {
        is ConnEffect.SetLed -> setConnState(
            when (fx.status) {
                ConnectionStateMachine.ConnStatus.Online -> "online"
                ConnectionStateMachine.ConnStatus.Connecting -> "connecting"
                ConnectionStateMachine.ConnStatus.Offline -> "offline"
            }
        )
        is ConnEffect.ShowDiscovery -> ServerConnectActivity.start(this)
        is ConnEffect.ShowLogin -> launchLogin()
        is ConnEffect.ClearSession -> ServerConfig.clearSession()
        is ConnEffect.Toast -> toast(fx.msg)
    }
}

internal fun MainActivity.connectAndLoad(silent: Boolean = false) {
    if (ServerConfig.baseUrl.isBlank()) {
        ServerConnectActivity.start(this)
        return
    }
    applyConnEffects(connMachine.on(ConnEvent.ProbeStarted))
    lifecycleScope.launch {
        val ok = repo.health()
        applyConnEffects(connMachine.on(ConnEvent.HealthResult(ok, mLibs.isEmpty(), silent)))
        if (!ok) return@launch
        // M7 多用户:探测 /api/auth/status,未登录则跳登录页
        val auth = repo.authStatus()
        val multiUser = auth?.optBoolean("multiUser") == true
        ServerConfig.multiUser = multiUser
        applyConnEffects(connMachine.on(ConnEvent.AuthStatusResult(multiUser, ServerConfig.sessionToken.isNotBlank())))
        if (multiUser && ServerConfig.sessionToken.isBlank()) return@launch
        loadAfterAuth(silent)
    }
}

internal fun MainActivity.launchLogin() {
    loginLauncher.launch(Intent(this, LoginActivity::class.java))
}

internal fun MainActivity.loadAfterAuth(silent: Boolean = true) {
    if (ServerConfig.mustChangePassword) {
        launchPasswordGate()
        return
    }
    lifecycleScope.launch {
        val loadedLibs = try { repo.libs() }
        catch (e: PasswordChangeRequiredException) {
            withContext(Dispatchers.Main) { launchPasswordGate() }
            return@launch
        } catch (e: Exception) {
            applyConnEffects(connMachine.on(ConnEvent.LibsResult(false, ServerConfig.multiUser, e.message)))
            return@launch
        }
        // B4:disks / version / serverName 与 libs 无依赖,并发取 —— 原来 5 个请求严格串行。
        val disksDeferred = async { repo.disks() }
        val versionDeferred = async { repo.version() }
        val nameDeferred = async { repo.serverName() }
        mServerVersion = versionDeferred.await()
        // 服务端自定义显示名(如「客厅NAS」):缓存后用于替代 IP 展示。
        val remoteName = nameDeferred.await()
        val loadedDisks = disksDeferred.await()
        if (remoteName.isNotBlank()) Prefs.setServerName(ServerConfig.baseUrl, remoteName)
        withContext(Dispatchers.Main) {
            mLibs = loadedLibs
            // B4:直接用已经拉到的 disks,不再多发一次 /api/disks(冷启动共 3 次 → 1 次)。
            meDisks.value = com.linnaspro.app.ui.me.meDiskRows(loadedLibs, loadedDisks)
            disksList = loadedDisks
            applyConnEffects(connMachine.on(ConnEvent.LibsResult(true, ServerConfig.multiUser)))
            if (fileTab.atRoot) fileTab.showRoot() else fileTab.loadDir()
            fileTab.updateDiskInfo()
            maybeStartOnboarding()
        }
    }
}

/** 登录成功后,若从未看过首启向导则自动进入一次(每个进程最多一次)。 */
internal fun MainActivity.maybeStartOnboarding() {
    if (onboardLaunched) return
    onboardLaunched = true
    if (!Prefs.onboarded()) startActivity(Intent(this, OnboardActivity::class.java))
}