package com.linnaspro.app

/**
 * B4:缩略图按控件实际尺寸下发宽度。
 *
 * 服务端 `/api/thumb` 的 `w` 决定编码后的像素宽。此前全仓默认 `w=320`,
 * 而文件列表行缩略图只有 44dp(3x 屏 = 132px)、网格瓦片约 84dp(252px),
 * 等于每次多传 2~3 倍字节。这里把三档宽度收敛成常量,调用方按展示形态取。
 */
object ThumbWidth {
    /** 列表行 44dp(3x = 132px),留一点余量取 160。 */
    const val LIST = 160
    /** 网格瓦片 84dp(3x = 252px)。 */
    const val GRID = 280
    /** 详情栏预览大图。 */
    const val DETAIL = 720
    /** 播放器选集列表。 */
    const val PLAYER_PICKER = 240

    fun forViewMode(gridMode: Boolean): Int = if (gridMode) GRID else LIST
}
