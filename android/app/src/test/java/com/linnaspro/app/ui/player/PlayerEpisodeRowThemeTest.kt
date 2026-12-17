package com.linnaspro.app.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 选集行文字色护栏(浅色主题横屏选集面板):
 * PlayerEpisodeRow 过去带 `onDark` 开关,横屏未传时默认 true → 序号用半透明白、
 * 「播放中」用 #F2F2F7,在浅色面板上几乎与背景同色。现在统一跟随主题色,
 * 深色播放器主题下 colors.primary 即白色。
 */
class PlayerEpisodeRowThemeTest {
    private fun src(rel: String): String {
        val f = File("src/main/java/com/linnaspro/app/$rel")
        assertTrue("missing source: $rel", f.exists())
        return f.readText()
    }

    @Test
    fun `episode row text colors follow theme in landscape and portrait`() {
        val s = src("ui/player/PlayerLandSheets.kt")
        assertFalse("PlayerEpisodeRow must not force dark-on-light colors", s.contains("onDark"))
        assertFalse("no semi-transparent white index", s.contains("Color(0x80FFFFFF)"))
        assertFalse("no near-white now-playing text", s.contains("Color(0xFFF2F2F7)"))
        assertTrue(s.contains("val nameColor = if (selected) colors.primary else TextBody"))
        assertTrue(s.contains("val indexColor = if (selected) colors.primary else TextDim"))
        assertFalse(
            "PlayerLandEpisodes must not pass an onDark flag",
            Regex("""PlayerEpisodeRow\([^)]*onDark""").containsMatchIn(s),
        )
    }
}
