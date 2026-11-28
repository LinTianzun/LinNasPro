package com.linnaspro.app.compose

import androidx.compose.ui.graphics.Color

/**
 * LinNasComposeTheme —— 六主题 → 语义色的**显式映射表**(Phase B 计划项)。
 *
 * 色值逐字取自 `res/values/colors.xml` 的 `t_<theme>_*` 与跨主题语义色
 * (mint / danger / mint_light / danger_light),与 DESIGN.md 语义层同源。
 * 纯 Kotlin 数据、不依赖 Android Context:可在 JVM 单测里断言 6 套主题的
 * 每个语义色、深浅判定与 primary/on-primary,保证 Compose 侧与 XML 侧不漂移。
 *
 * 运行时主题解析仍由 [LinNasTheme] 通过 `ThemeColors.color(ctx, R.attr.*)` 完成
 * (跟随用户当前选择的主题,无需重建色板);本对象用于:
 *  1) 单测校验六主题色值一致性;
 *  2) 预览 / 无 Context 场景(如 Compose Preview、纯 JVM 测试)按 key 取色板。
 */
object LinNasComposeTheme {

    /** 主题 key,与 ThemeStore.all 的 key 一致。 */
    const val BLUE = "blue"
    const val GREEN = "green"
    const val AMBER = "amber"
    const val LIGHT = "light"
    const val MONO = "mono"
    const val WARM = "warm"

    /** 六套主题的显式 token;key 与 ThemeStore 同源。 */
    val themes: Map<String, LinNasColors> = linkedMapOf(
        BLUE to LinNasColors.of(
            ink = 0xFF0B0D11.toInt(), surface = 0xFF14181F.toInt(),
            surfaceHigh = 0xFF1C222C.toInt(), outline = 0xFF2A323E.toInt(),
            text = 0xFFE9EDF5.toInt(), textDim = 0xFF98A2B3.toInt(),
            primary = 0xFF6EA8FE.toInt(), onPrimary = 0xFF071021.toInt(),
            danger = 0xFFFF7A7A.toInt(), success = 0xFF79E2B6.toInt(),
        ),
        GREEN to LinNasColors.of(
            ink = 0xFF06100C.toInt(), surface = 0xFF0E1A15.toInt(),
            surfaceHigh = 0xFF15241D.toInt(), outline = 0xFF23352B.toInt(),
            text = 0xFFE6F2EB.toInt(), textDim = 0xFF8FA79A.toInt(),
            primary = 0xFF59D3A6.toInt(), onPrimary = 0xFF04140D.toInt(),
            danger = 0xFFFF7A7A.toInt(), success = 0xFF79E2B6.toInt(),
        ),
        AMBER to LinNasColors.of(
            ink = 0xFF100D08.toInt(), surface = 0xFF1A150E.toInt(),
            surfaceHigh = 0xFF241D13.toInt(), outline = 0xFF3A2F22.toInt(),
            text = 0xFFF4EDE1.toInt(), textDim = 0xFFB3A491.toInt(),
            primary = 0xFFE7B368.toInt(), onPrimary = 0xFF1A1206.toInt(),
            danger = 0xFFFF7A7A.toInt(), success = 0xFF79E2B6.toInt(),
        ),
        MONO to LinNasColors.of(
            ink = 0xFFE8F1ED.toInt(), surface = 0xFFFFFFFF.toInt(),
            surfaceHigh = 0xFFD9E8E1.toInt(), outline = 0xFFC6D9D1.toInt(),
            text = 0xFF0E1A16.toInt(), textDim = 0xFF4C615A.toInt(),
            primary = 0xFF2E7D6B.toInt(), onPrimary = 0xFFFFFFFF.toInt(),
            danger = 0xFFC62828.toInt(), success = 0xFF1B7D5A.toInt(),
        ),
        LIGHT to LinNasColors.of(
            ink = 0xFFF4F6FA.toInt(), surface = 0xFFFFFFFF.toInt(),
            surfaceHigh = 0xFFECEFF5.toInt(), outline = 0xFFDCE1EA.toInt(),
            text = 0xFF12161C.toInt(), textDim = 0xFF5A6472.toInt(),
            primary = 0xFF285BC8.toInt(), onPrimary = 0xFFFFFFFF.toInt(),
            danger = 0xFFC62828.toInt(), success = 0xFF1B7D5A.toInt(),
        ),
        WARM to LinNasColors.of(
            ink = 0xFFFAF6F1.toInt(), surface = 0xFFFFFFFF.toInt(),
            surfaceHigh = 0xFFF1EADF.toInt(), outline = 0xFFE3D8C8.toInt(),
            text = 0xFF1B1712.toInt(), textDim = 0xFF6B6157.toInt(),
            primary = 0xFFA0521B.toInt(), onPrimary = 0xFFFFFFFF.toInt(),
            danger = 0xFFC62828.toInt(), success = 0xFF1B7D5A.toInt(),
        ),
    )

    /** 按 key 取色板;未知 key 回退到墨蓝(与 ThemeStore 默认一致)。 */
    fun of(key: String): LinNasColors = themes[key] ?: themes.getValue(BLUE)

    /** 六主题 key 顺序,与 ThemeStore.all 一致(墨蓝/墨绿/琥珀/云白/青瓷/暖沙)。 */
    val keys: List<String> = listOf(BLUE, GREEN, AMBER, LIGHT, MONO, WARM)

    /** 深色主题 key 集合(墨蓝/墨绿/琥珀)。 */
    val darkKeys: Set<String> = setOf(BLUE, GREEN, AMBER)

    /** Color 的十六进制字符串,便于单测断言与日志。 */
    fun Color.hex(): String = String.format(
        "#%02X%02X%02X%02X",
        (alpha * 255).toInt(), (red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt(),
    )
}
