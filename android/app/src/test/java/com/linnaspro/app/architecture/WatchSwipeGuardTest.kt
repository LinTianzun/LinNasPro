package com.linnaspro.app.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 媒体页「继续观看」滑除与播放器空态护栏(源码文本断言):
 * - 滑除必须走服务端 playbackRemove(POST /api/playback position=0),不得绕过;
 * - PlayerOptionSheet / 横屏 LandContent.Options 必须保留空态分支(选项为空/仅占位时);
 * - 选集面板空搜索结果必须用 EmptyStateView,不得退回裸 Text。
 */
class WatchSwipeGuardTest {
    private fun src(rel: String): String {
        val f = File("src/main/java/com/linnaspro/app/$rel")
        assertTrue("missing source: $rel", f.exists())
        return f.readText()
    }

    @Test
    fun `watch card exposes swipe remove hook`() {
        val s = src("ui/media/MediaWatchCard.kt")
        assertTrue("WatchCell must exist", s.contains("private fun WatchCell"))
        assertTrue("must use detectHorizontalDragGestures", s.contains("detectHorizontalDragGestures"))
        assertTrue("must invoke onRemove callback", s.contains("onRemove?.invoke"))
        assertTrue("must not hardcode ARGB colors", !Regex("Color\\(0xFF").containsMatchIn(s))
    }

    @Test
    fun `controller removal goes through server delete branch`() {
        val c = src("ui/tabs/MediaTabController.kt")
        assertTrue("removeWatch must exist", c.contains("fun removeWatch"))
        assertTrue("must call repo.playbackRemove", c.contains("host.repo.playbackRemove"))
        val repo = src("data/NasRepository.kt")
        assertTrue("repository must expose playbackRemove", repo.contains("fun playbackRemove"))
        val client = src("ClientMedia.kt")
        assertTrue("client must POST /api/playback with position 0", client.contains("playbackRemove"))
    }

    @Test
    fun `option sheets keep empty-state branch`() {
        val rows = src("ui/player/PlayerSheetRows.kt")
        assertTrue("PlayerOptionSheet needs emptyHint param", rows.contains("emptyHint: String? = null"))
        assertTrue("options-size empty branch must render EmptyStateView", rows.contains("EmptyStateView"))
        val land = src("ui/player/PlayerLandSheets.kt")
        assertTrue("land Options needs emptyHint field", land.contains("val emptyHint: String? = null"))
        val idx = land.indexOf("if (shown.isEmpty())")
        val window = if (idx >= 0) land.substring(idx, minOf(idx + 400, land.length)) else ""
        assertTrue("episode panel empty state uses EmptyStateView", window.contains("EmptyStateView"))
    }

    @Test
    fun `strings registered in both locales`() {
        for (locale in listOf("values", "values-en")) {
            val s = File("src/main/res/$locale/strings.xml").readText()
            assertTrue(locale + " missing watch_removed", s.contains("name=\"watch_removed\""))
            assertTrue(locale + " missing player_no_subtitle_track", s.contains("name=\"player_no_subtitle_track\""))
            assertTrue(locale + " missing player_no_match_hint", s.contains("name=\"player_no_match_hint\""))
            assertTrue(locale + " missing ui_remove", s.contains("name=\"ui_remove\""))
        }
    }
}
