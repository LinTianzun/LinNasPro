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

    override fun toast(msg: String) = Snack.show(msg)

    override fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    override fun isActive(): Boolean = !isFinishing && !isDestroyed

    override fun supportsPip(): Boolean =
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)

    override fun isInPipMode(): Boolean = isInPictureInPictureMode

    override fun enterPip(params: PictureInPictureParams): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            enterPictureInPictureMode(params)
        } else {
            false
        }

    override fun requestOrientation(orientation: Int) {
        requestedOrientation = orientation
    }

    override fun openExternal(url: String, mime: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(android.net.Uri.parse(url), mime))
        } catch (_: android.content.ActivityNotFoundException) {
            toast(getString(R.string.ui_no_external_player_available))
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
        // 播放页两套皮肤:
        // · 深色主题 → 清单默认的 Theme.LinNasPro.Player(纯黑沉浸,状态栏/导航栏同为黑,浅色图标);
        // · 浅色主题 → 当前浅色主题(云白/暖沙/青瓷/丁香/桃粉),页面底色与面板跟着变浅,视频区仍是黑的。
        // 必须在 super.onCreate 之前调用,否则窗口已经按清单主题建好了。
        setTheme(if (ThemeStore.isDark(this)) R.style.Theme_LinNasPro_Player else ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        // 画中画里再从列表点开新视频时 singleTop 会新建实例;先把仍在 PiP 的旧实例收掉,
        // 否则旧小窗会一直悬着(两个播放器一起出声)。
        current?.get()?.let { old -> if (old !== this) runCatching { old.finishAndRemoveTask() } }

        // C1b 阶段5b:整页由 Compose 渲染(PlayerRoot),控制器负责创建 PlayerView、
        // 装好 setContent 并持有全部播放状态;activity_player.xml 已删除。
        controller = PlayerController(this)
        if (controller.bind(savedInstanceState)) {
            current = java.lang.ref.WeakReference(this)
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
        if (current?.get() === this) current = null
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
        // 评审 P2:按 Home 时自动进画中画(仅播放中、且设备支持时)。
        if (::controller.isInitialized) controller.onUserLeaveHintEnterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (::controller.isInitialized) controller.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
    }

    companion object {
        /** 进程内最近一个存活实例:新建播放页时把旧的(可能正处在画中画)收掉,避免两个播放器/两个小窗。 */
        @Volatile
        private var current: java.lang.ref.WeakReference<PlayerActivity>? = null

        const val EXTRA_URL = PlayerController.EXTRA_URL
        const val EXTRA_TITLE = PlayerController.EXTRA_TITLE
        const val EXTRA_START = PlayerController.EXTRA_START
        const val EXTRA_VPATH = PlayerController.EXTRA_VPATH
        const val EXTRA_SUB = PlayerController.EXTRA_SUB
        const val EXTRA_PLAYLIST = PlayerController.EXTRA_PLAYLIST
        const val EXTRA_PLAY_INDEX = PlayerController.EXTRA_PLAY_INDEX
    }
}
