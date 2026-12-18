package com.linnaspro.app

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * 外挂字幕的两个播放器侧约定(Media3 1.4.1):
 * 1. 转码流带 t=<秒> 时字幕 URL 追加 shift=<秒>,切档/换起点重建 MediaItem 时按新 t 重算;
 * 2. 转码 mp4 内嵌 mov_text 与侧载字幕同属文本轨,必须把文本轨选择钉在外挂字幕组上,
 *    且关闭外挂字幕/重建轨道组后要重新钉。
 *
 * Robolectric:Format.Builder() 内部调用 android.text.TextUtils,裸 JVM 单测会报 not mocked。
 */
@RunWith(RobolectricTestRunner::class)
class PlayerSubtitleUrlTest {

    // ---------- 1. 时间轴平移 URL ----------

    @Test
    fun `transcode start reads integer t only`() {
        assertEquals(
            900L,
            transcodeStartSeconds(
                "http://192.168.1.8:52780/api/stream?vpath=%2Fmovies%2Fa.mkv&profile=540p&client=android&t=900"
            ),
        )
        assertEquals(0L, transcodeStartSeconds("http://h/api/stream?vpath=%2Fa.mp4"))
        assertEquals(0L, transcodeStartSeconds("http://h/api/stream?vpath=%2Fa.mp4&t=0"))
        assertEquals(0L, transcodeStartSeconds("http://h/api/stream?vpath=%2Fa.mp4&t=abc"))
        assertEquals(0L, transcodeStartSeconds("http://h/api/stream?vpath=%2Fa.mp4&t=-5"))
        assertEquals(0L, transcodeStartSeconds("http://h/api/stream?vpath=%2Fa.mp4&xt=5"))
        assertEquals(0L, transcodeStartSeconds("http://h/api/stream?vpath=%2Fa.mp4&start=5"))
        assertEquals(1234L, transcodeStartSeconds("/api/stream?t=1234&vpath=%2Fa.mp4"))
    }

    @Test
    fun `subtitle url gets shift matching media t`() {
        val media = "http://h:52780/api/stream?vpath=%2Fmovies%2Fa.mkv&profile=540p&client=android&t=900"
        val sub = "http://h:52780/api/subtitle/content?vpath=%2Fmovies%2Fa.mkv&embedded=1&track=0"
        assertEquals(
            "http://h:52780/api/subtitle/content?vpath=%2Fmovies%2Fa.mkv&embedded=1&track=0&shift=900",
            shiftedSubtitleUrl(sub, media),
        )
        // 同一字幕换到另一个 t 的媒体 URL → shift 跟着变
        val media2 = "http://h:52780/api/stream?vpath=%2Fmovies%2Fa.mkv&t=300&profile=720p"
        assertEquals(
            "http://h:52780/api/subtitle/content?vpath=%2Fmovies%2Fa.mkv&embedded=1&track=0&shift=300",
            shiftedSubtitleUrl(sub, media2),
        )
    }

    @Test
    fun `subtitle url is untouched without t or for local files`() {
        val sub = "http://h:52780/api/subtitle/content?vpath=%2Fmovies%2Fa.mp4&embedded=1"
        // 直链/原始文件:时间轴从 0 开始,不加 shift
        assertEquals(sub, shiftedSubtitleUrl(sub, "http://h:52780/api/stream?vpath=%2Fmovies%2Fa.mp4"))
        // t=0 等同无转码起点
        assertEquals(sub, shiftedSubtitleUrl(sub, "http://h:52780/api/stream?vpath=%2Fa.mp4&t=0"))
        // 本地字幕没有服务端平移能力,即便媒体带 t 也原样使用
        val local = "file:///storage/emulated/0/Download/a.vtt"
        assertEquals(local, shiftedSubtitleUrl(local, "http://h/api/stream?vpath=%2Fa.mkv&t=900"))
        // 已有 shift 不重复追加(例如调用方自己拼好)
        val shifted = "$sub&shift=120"
        assertEquals(shifted, shiftedSubtitleUrl(shifted, "http://h/api/stream?vpath=%2Fa.mkv&t=900"))
        assertEquals("", shiftedSubtitleUrl("", "http://h/api/stream?t=9"))
    }

    @Test
    fun `relative subtitle path also gets shift`() {
        assertEquals(
            "/api/subtitle/content?vpath=%2Fa.mkv&embedded=1&shift=900",
            shiftedSubtitleUrl("/api/subtitle/content?vpath=%2Fa.mkv&embedded=1", "http://h/api/stream?vpath=%2Fa.mkv&t=900"),
        )
    }

    @Test
    fun `subtitle url without query gets shift`() {
        assertEquals(
            "http://h/api/subtitle/content?shift=60",
            shiftedSubtitleUrl("http://h/api/subtitle/content", "http://h/api/stream?t=60"),
        )
    }

    // ---------- 2. 文本轨选择 ----------

    private fun textFormat(id: String?, mime: String, label: String? = null): Format =
        Format.Builder()
            .setId(id)
            .setSampleMimeType(mime)
            .setLanguage("zh")
            .setLabel(label)
            .build()

    private fun group(format: Format): TrackGroup = TrackGroup(format)

    private fun audioGroup(): TrackGroup =
        TrackGroup(
            Format.Builder()
                .setId("audio-0")
                .setSampleMimeType("audio/mp4a-latm")
                .setLanguage("zh")
                .build(),
        )

    private fun groupOf(trackGroup: TrackGroup): Tracks.Group =
        Tracks.Group(trackGroup, false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(false))

    private fun tracks(vararg groups: TrackGroup): Tracks = Tracks(groups.map { groupOf(it) })

    @Test
    fun `external subtitle group is recognized by format id`() {
        val embedded = group(textFormat("embedded-0", "application/x-quicktime-tx3g", "内嵌"))
        val external = group(textFormat(EXTERNAL_SUBTITLE_TRACK_ID, "text/vtt"))
        val t = tracks(audioGroup(), embedded, external)
        assertSame(external, findExternalSubtitleGroup(t))
        // 只有内嵌轨、没有外挂字幕挂载 → 找不到
        assertNull(findExternalSubtitleGroup(tracks(audioGroup(), embedded)))
    }

    @Test
    fun `selection pins external text group and keeps audio override`() {
        val audio = audioGroup()
        val embedded = group(textFormat("embedded-0", "application/x-quicktime-tx3g", "内嵌"))
        val external = group(textFormat(EXTERNAL_SUBTITLE_TRACK_ID, "text/vtt"))
        val base = TrackSelectionParameters.Builder()
            .addOverride(TrackSelectionOverride(audio, 0))
            .build()
        val pinned = subtitleTrackSelection(base, external)
        val textOverrides = pinned.overrides.values.filter { it.type == C.TRACK_TYPE_TEXT }
        assertEquals(1, textOverrides.size)
        assertSame(external, textOverrides[0].mediaTrackGroup)
        assertEquals(listOf(0), textOverrides[0].trackIndices.toList())
        // 音轨覆盖不受影响
        assertTrue(pinned.overrides.values.any { it.type == C.TRACK_TYPE_AUDIO && it.mediaTrackGroup === audio })
        // 同一组重复应用不产生第二条覆盖
        val again = subtitleTrackSelection(pinned, external)
        assertEquals(1, again.overrides.values.count { it.type == C.TRACK_TYPE_TEXT })
        // 内嵌轨没有被选成文本覆盖
        assertFalse(pinned.overrides.values.any { it.type == C.TRACK_TYPE_TEXT && it.mediaTrackGroup === embedded })
    }

    @Test
    fun `clearing external keeps embedded selectable and audio override`() {
        val audio = audioGroup()
        val external = group(textFormat(EXTERNAL_SUBTITLE_TRACK_ID, "text/vtt"))
        val base = TrackSelectionParameters.Builder()
            .addOverride(TrackSelectionOverride(audio, 0))
            .build()
        val pinned = subtitleTrackSelection(base, external)
        val cleared = subtitleTrackSelection(pinned, null)
        assertFalse(cleared.overrides.values.any { it.type == C.TRACK_TYPE_TEXT })
        assertTrue(cleared.overrides.values.any { it.type == C.TRACK_TYPE_AUDIO })
    }

    @Test
    fun `rebuilt media item needs re-pinning`() {
        // 换清晰度/重建 MediaItem 会重建 TrackGroup 对象:旧对象上的 override 不再匹配,
        // 必须由 onTracksChanged 重新钉一次。
        val format = textFormat(EXTERNAL_SUBTITLE_TRACK_ID, "text/vtt")
        val oldGroup = group(format)
        val newGroup = group(format)
        assertTrue(newGroup !== oldGroup)
        val pinnedToOld = subtitleTrackSelection(TrackSelectionParameters.DEFAULT, oldGroup)
        assertTrue(isPinnedToExternal(pinnedToOld, oldGroup))
        assertFalse(isPinnedToExternal(pinnedToOld, newGroup))
        assertFalse(isPinnedToExternal(TrackSelectionParameters.DEFAULT, newGroup))
        val pinnedToNew = subtitleTrackSelection(pinnedToOld, newGroup)
        assertTrue(isPinnedToExternal(pinnedToNew, newGroup))
        assertFalse(isPinnedToExternal(pinnedToNew, oldGroup))
    }

    // ---------- 3. 控制器接线(源码护栏) ----------

    @Test
    fun `controller wires shift and external track pinning`() {
        // A-P2-9 拆分:buildMediaItem/EXTERNAL_SUBTITLE_TRACK_ID 移入 PlayerMediaItem.kt。
        val media = File("src/main/java/com/linnaspro/app/PlayerMediaItem.kt")
        assertTrue("missing PlayerMediaItem.kt", media.exists())
        val m = media.readText()
        assertTrue("buildMediaItem must shift subtitle url per media t", m.contains("shiftedSubtitleUrl(it, url)"))
        assertTrue("subtitle config must carry stable track id", m.contains(".setId(EXTERNAL_SUBTITLE_TRACK_ID)"))
        val ctrl = File("src/main/java/com/linnaspro/app/PlayerController.kt")
        assertTrue("missing PlayerController.kt", ctrl.exists())
        val s = ctrl.readText()
        assertTrue("player listener must handle track changes", s.contains("override fun onTracksChanged(tracks: Tracks)"))
        assertTrue("onTracksChanged must re-pin external subtitle", s.contains("pinExternalSubtitle(tracks)"))
        val helper = File("src/main/java/com/linnaspro/app/PlayerSubtitleUrl.kt")
        assertTrue("missing PlayerSubtitleUrl.kt", helper.exists())
        val h = helper.readText()
        assertTrue(
            "pinExternalSubtitle must apply the text track selection",
            h.contains("fun PlayerController.pinExternalSubtitle(tracks: Tracks)") &&
                h.contains("subtitleTrackSelection(base, external)"),
        )
    }
}
