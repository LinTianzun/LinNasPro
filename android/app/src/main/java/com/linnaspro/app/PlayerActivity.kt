package com.linnaspro.app

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import com.linnaspro.app.compose.LinNasTheme
import kotlinx.coroutines.CoroutineScope

/**
 * 视频播放页。
 *
 * Phase C1a:播放逻辑已抽到 [PlayerController](行为 1:1),
 * 本类退化为薄壳 —— 仅负责主题、布局装载、生命周期转发与 Activity 侧能力实现([PlayerHost])。
 * 后续 Compose 化(C1b)可在此基础上替换 setContentView 为 setContent,控制器接口不变。
 */
@UnstableApi
class PlayerActivity : AppCompatActivity(), PlayerHost {

    override val context: Context get() = this
    override val activity: Activity get() = this
    override val scope: CoroutineScope get() = lifecycleScope

    private lateinit var controller: PlayerController

    // ---------- PlayerHost 实现 ----------

    override fun toast(msg: String) = android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show()

    override fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun isActive(): Boolean = !isFinishing && !isDestroyed

    override fun supportsPip(): Boolean =
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)

    override fun isInPipMode(): Boolean = isInPictureInPictureMode

    override fun enterPip(params: PictureInPictureParams): Boolean =
        enterPictureInPictureMode(params)

    override fun requestOrientation(orientation: Int) {
        requestedOrientation = orientation
    }

    override fun openExternal(url: String, mime: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(android.net.Uri.parse(url), mime))
        } catch (_: android.content.ActivityNotFoundException) {
            toast("没有可用的外部播放器")
        }
    }

    override fun finishAndRemoveTask() {
        super.finishAndRemoveTask()
    }

    override fun finish() {
        super.finish()
    }

    // ---------- 生命周期 ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        // 主题先于 super 设置,确保控件解析主题属性色
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // C1b 阶段0:Compose 成为宿主根,通过 AndroidView 挂载既有 activity_player.xml,
        // 控制器绑定到该根视图 —— 行为与原 setContentView 装载完全一致,为后续阶段
        // 用 Compose 逐块替换覆盖控件(保持 #player_view 为 AndroidView)打地基。
        val root = layoutInflater.inflate(R.layout.activity_player, null)
        controller = PlayerController(this)
        if (controller.bind(root, savedInstanceState)) {
            setContent {
                LinNasTheme {
                    AndroidView(
                        factory = { root },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    controller.handleBack()
                }
            })
        } else {
            finish()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        controller.onConfigurationChanged(newConfig)
    }

    override fun onStart() {
        super.onStart()
        if (::controller.isInitialized) controller.onStart()
    }

    override fun onPause() {
        super.onPause()
        if (::controller.isInitialized) controller.onPause()
    }

    override fun onStop() {
        super.onStop()
        if (::controller.isInitialized) controller.onStop()
    }

    override fun onDestroy() {
        if (::controller.isInitialized) controller.onDestroy()
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (::controller.isInitialized) controller.onNewIntent(intent)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (::controller.isInitialized) controller.onUserLeaveHint()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (::controller.isInitialized) controller.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
    }

    companion object {
        const val EXTRA_URL = PlayerController.EXTRA_URL
        const val EXTRA_TITLE = PlayerController.EXTRA_TITLE
        const val EXTRA_START = PlayerController.EXTRA_START
        const val EXTRA_VPATH = PlayerController.EXTRA_VPATH
        const val EXTRA_SUB = PlayerController.EXTRA_SUB
        const val EXTRA_PLAYLIST = PlayerController.EXTRA_PLAYLIST
        const val EXTRA_PLAY_INDEX = PlayerController.EXTRA_PLAY_INDEX
    }
}
