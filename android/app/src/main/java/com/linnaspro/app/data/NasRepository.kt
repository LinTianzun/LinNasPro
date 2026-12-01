package com.linnaspro.app.data

import com.linnaspro.app.Entry
import com.linnaspro.app.Library
import com.linnaspro.app.LinNasProClient
import com.linnaspro.app.LsResp
import com.linnaspro.app.MeResp
import dagger.hilt.android.scopes.ActivityRetainedScoped
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 仓库层 —— Phase A 渐进式现代化:把 [LinNasProClient] 的同步 OkHttp 调用包装成 suspend,
 * 统一切到 Dispatchers.IO。ViewModel/新代码只依赖本层;旧页面的
 * `lifecycleScope.launch { withContext(Dispatchers.IO) { client.x() } }` 惯用法
 * 按页面逐步迁移,期间两套并存([raw] 是过渡出口)。
 *
 * 仓库层不做 UI 相关决策(弹窗/跳转),只返回数据或抛出异常。
 *
 * Phase C3:Hilt 注入 —— 客户端经 [AppModule] 提供,本仓库由 Hilt 构造并跨 Activity 复用;
 * 无行为变化(原各调用点 `NasRepository(client)` / `NasRepository()` 等价)。
 */
@ActivityRetainedScoped
class NasRepository @Inject constructor(
    private val client: LinNasProClient,
) {

    /** 过渡出口:尚未迁移的旧调用点可直接用原始客户端。 */
    val raw: LinNasProClient get() = client

    // ---------- 连接与会话 ----------

    /** GET /api/health;失败返回 false(客户端已内部捕获)。 */
    suspend fun health(): Boolean = withContext(Dispatchers.IO) { client.health() }

    /** GET /api/auth/status;网络/解析失败返回 null(调用方自行降级)。 */
    suspend fun authStatus(): JSONObject? = io { runCatching { client.authStatus() }.getOrNull() }

    /** GET /api/auth/me;失败返回 null。 */
    suspend fun authMe(): MeResp? = io { runCatching { client.authMe() }.getOrNull() }

    // ---------- 存储库与浏览 ----------

    /** GET /api/libs;失败返回空表(客户端已内部捕获)。 */
    suspend fun libs(): List<Library> = withContext(Dispatchers.IO) { client.libs() }

    /** GET /api/ls;失败抛异常(调用方 catch 后自行提示)。 */
    suspend fun ls(vpath: String): LsResp = withContext(Dispatchers.IO) { client.ls(vpath) }

    // ---------- 通用 ----------

    /** 在 IO 线程执行任意挂起块的便捷入口(迁移期兜底)。 */
    suspend fun <T> call(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }
}
