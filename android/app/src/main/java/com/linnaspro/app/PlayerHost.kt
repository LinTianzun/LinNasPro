package com.linnaspro.app

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import kotlinx.coroutines.CoroutineScope

/**
 * Phase C1a:播放器宿主要约。
 *
 * 由 [PlayerActivity] 实现,把 Activity 侧能力以最小接口暴露给 [PlayerController]:
 * Context / Activity、协程作用域、Toast、dp、生命周期查询、画中画、方向、外部播放器。
 *
 * 控制器只依赖本接口与现有 `activity_player.xml` 视图,不直接持有 Activity;
 * PlayerActivity 因此可退化为薄壳,把播放逻辑委托给 [PlayerController](行为 1:1)。
 */
interface PlayerHost {

    val context: Context

    /** 宿主 Activity(控制器访问 window / 方向 / 生命周期 / finish 等)。 */
    val activity: Activity

    /** 宿主生命周期协程作用域(等价 lifecycleScope.launch)。 */
    val scope: CoroutineScope

    fun toast(msg: String)

    fun dp(v: Int): Int

    /** 是否仍在 Activity 生命周期内可安全做 UI / 状态操作。 */
    fun isActive(): Boolean

    /** 画中画能力与进入。 */
    fun supportsPip(): Boolean
    fun isInPipMode(): Boolean
    fun enterPip(params: PictureInPictureParams): Boolean

    /** 竖屏 / 横屏 / 解锁方向。 */
    fun requestOrientation(orientation: Int)

    /** 用外部播放器打开(Intent.ACTION_VIEW)。 */
    fun openExternal(url: String, mime: String)

    /** 结束页面(画中画「拖到取消」兜底用)。 */
    fun finishAndRemoveTask()

    fun finish()
}
