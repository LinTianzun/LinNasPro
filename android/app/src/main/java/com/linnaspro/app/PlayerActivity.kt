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
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import kotlinx.coroutines.CoroutineScope

/**
 * 视频播放页。
 *
 * Phase C1a:播放逻辑已抽到 [PlayerController](行为 1:1),
 * 本类退化为薄壳 —— 只负责主题、生命周期转发与 Activity 侧能力实现([PlayerHost])。
 * Phase C1b 阶段5b:播放页 UI 全部由 Compose 渲染(见 ui/player/PlayerRoot.kt),
 * 本类不再 inflate 任何播放器布局。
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

        // C1b 阶段5b:整页由 Compose 渲染(PlayerRoot),控制器负责创建 PlayerView、
        // 装好 setContent 并持有全部播放状态;activity_player.xml 已删除。
        controller = PlayerController(this)
        if (controller.bind(savedInstanceState)) {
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
