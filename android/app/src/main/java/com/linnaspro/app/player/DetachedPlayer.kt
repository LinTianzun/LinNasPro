package com.linnaspro.app.player

import androidx.media3.common.Player

/**
 * 进程级播放器持有者(1.8.66)。
 *
 * 场景:「后台播放」开启时点击播放页左上角退出——页面要正常 finish 回到上一页,
 * 但音频还要继续。做法是把 [androidx.media3.exoplayer.ExoPlayer] 从这里托管,
 * 由 [PlaybackService] 的前台通知驱动暂停 / 继续 / 关闭。
 *
 * 生命周期约定:
 * - `PlayerController.bind` 先 [release] 上一次托管的实例,再创建新的播放器,
 *   避免出现两路声音;
 * - 通知里的「关闭」、以及转码/换集等显式操作也会 [release]。
 */
internal object DetachedPlayer {

    private var player: Player? = null

    /** 通知栏标题(播放页退出时的标题快照)。 */
    var title: String = ""

    val isHolding: Boolean get() = player != null

    fun peek(): Player? = player

    fun hold(p: Player) {
        release()
        player = p
    }

    fun release() {
        runCatching { player?.release() }
        player = null
        title = ""
    }
}
