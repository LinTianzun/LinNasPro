package com.linnaspro.app

import android.content.Intent
import android.graphics.Bitmap
import androidx.lifecycle.lifecycleScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.linnaspro.app.ui.onboard.OnboardLibrary
import com.linnaspro.app.ui.onboard.OnboardScreen
import com.linnaspro.app.ui.onboard.OnboardStep
import com.linnaspro.app.ui.onboard.onboardBack
import com.linnaspro.app.ui.onboard.onboardCanProceed
import com.linnaspro.app.ui.onboard.onboardLibrariesFromJson
import com.linnaspro.app.ui.onboard.onboardNext
import com.linnaspro.app.ui.onboard.onboardPairContent
import com.linnaspro.app.ui.backup.BackupActivity
import com.linnaspro.app.ui.errtext.ErrorText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 首启新手引导。4 步:存储库 → 账号 → 连接手机 → 完成。
 * 登录成功后由 MainActivity 在「未 onboarded」时拉起一次;可随时跳过。
 * 完成后写 Prefs.onboarded=true(跳过也写,避免每次登录都弹)。
 */
class OnboardActivity : ScreenScaffold() {

    private var step by mutableStateOf(OnboardStep.Storage)
    private var libraries by mutableStateOf<List<OnboardLibrary>>(emptyList())
    private var loading by mutableStateOf(true)
    private var error by mutableStateOf<String?>(null)
    private var qr by mutableStateOf<Bitmap?>(null)

    override fun title(): String = getString(R.string.onboard_title)

    override fun onCreateScreen() {
        composeScreen {
            OnboardScreen(
                step = step,
                libraries = libraries,
                loading = loading,
                error = error,
                username = ServerConfig.sessionUser,
                qr = qr,
                onNext = { advance() },
                onBack = { step = onboardBack(step) },
                onSkip = { finishOnboard() },
                onGotoLibraries = { startActivity(Intent(this, LibraryAdminActivity::class.java)) },
                onGotoProfile = { startActivity(Intent(this, ProfileActivity::class.java)) },
                onGotoConnect = { ServerConnectActivity.start(this) },
                onGotoBackup = { startActivity(Intent(this, BackupActivity::class.java)) },
                onFinish = { finishOnboard() },
            )
        }
        loadLibraries()
        loadPairQr()
    }

    private fun advance() {
        if (onboardCanProceed(step, libraries.isNotEmpty())) step = onboardNext(step)
    }

    private fun loadLibraries() {
        loading = true
        error = null
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { onboardLibrariesFromJson(client.get("/api/libs")) }
            }
            result.onSuccess { libraries = it }
                .onFailure { e ->
                    ErrorText.logError(e)
                    error = ErrorText.friendlyText(this@OnboardActivity, e, R.string.lib_read_failed_body)
                }
            loading = false
        }
    }

    private fun loadPairQr() {
        lifecycleScope.launch {
            val content = withContext(Dispatchers.IO) {
                runCatching {
                    val root = JSONObject(client.get("/api/pair"))
                    val urls = ArrayList<String>()
                    root.optJSONArray("urls")?.let { a ->
                        for (i in 0 until a.length()) a.optString(i).takeIf { it.isNotBlank() }?.let(urls::add)
                    }
                    onboardPairContent(
                        uri = root.optString("uri"),
                        urls = urls,
                        baseUrl = ServerConfig.baseUrl,
                    )
                }.getOrNull()
            }
            qr = content?.let { QrCode.make(it, 560) }
        }
    }

    private fun finishOnboard() {
        Prefs.setOnboarded(true)
        finish()
    }
}
