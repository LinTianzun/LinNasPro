package com.linnaspro.app.compose

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import com.linnaspro.app.R

/**
 * 固定强调色(非主题化)。
 *
 * 存储库图例、文件类型、设置分类这类「同一种东西永远同一个颜色」的语义,不应该跟着主题走;
 * 但也不该在几十个 Composable 里散写 `Color(0xFF...)`。值统一来自
 * `design/tokens.json` 的 `androidComponentColors`,经 `scripts/gen-tokens.mjs` 生成到
 * `res/values/colors.xml` 的 `accent_*` / `warn_on_*` / `scrim*`,这里只做 Compose 侧的门面。
 */
object LinNasAccents {
    val blue: Color @Composable get() = colorResource(R.color.accent_blue)
    val green: Color @Composable get() = colorResource(R.color.accent_green)
    val amber: Color @Composable get() = colorResource(R.color.accent_amber)
    val lilac: Color @Composable get() = colorResource(R.color.accent_lilac)
    val teal: Color @Composable get() = colorResource(R.color.accent_teal)

    /** 首页 hero 渐变压暗底上的白字(A-P2-8:从硬编码白色收进令牌)。 */
    val onHero: Color @Composable get() = colorResource(R.color.on_hero)

    /** 五色轮换,用于存储库卡片 / 图例 / 分类这类「按序号取色」的场景。 */
    val palette: List<Color>
        @Composable get() = listOf(blue, green, amber, lilac, teal)

    /** 深/浅主题各取一支的琥珀警示色(`LinNasColors` 没有 warn 字段)。 */
    val warn: Color
        @Composable get() = colorResource(
            if (LocalLinNasColors.current.isDark) R.color.warn_on_dark else R.color.warn_on_light,
        )

    /** 弹层/抽屉背后的遮罩。 */
    val scrim: Color @Composable get() = colorResource(R.color.scrim)
    val scrimStrong: Color @Composable get() = colorResource(R.color.scrim_strong)
}
