package com.linnaspro.app.player

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import com.linnaspro.app.R

/** T08 播放器滤镜:规则 / 预设 / 请求体 / 错误码 / 深链 / 弱网提示等纯逻辑测试。 */
@RunWith(RobolectricTestRunner::class)
class QualityFiltersTest {

    @Test
    fun nineFilterKindsAndRangesMatchWhitelist() {
        assertEquals(9, FilterKind.ordered.size)
        assertEquals(
            listOf("brightness", "contrast", "saturate", "grayscale", "sepia", "hue", "blur", "vignette", "sharpen"),
            FilterKind.ordered.map { it.id },
        )
        // 中性值:hue 0、brightness/contrast/saturate 1、其余 0
        assertEquals(1.0, FilterKind.BRIGHTNESS.neutral, 0.0)
        assertEquals(1.0, FilterKind.CONTRAST.neutral, 0.0)
        assertEquals(1.0, FilterKind.SATURATE.neutral, 0.0)
        assertEquals(0.0, FilterKind.HUE.neutral, 0.0)
        assertEquals(0.0, FilterKind.GRAYSCALE.neutral, 0.0)
        assertEquals(0.0, FilterKind.SEPIA.neutral, 0.0)
        assertEquals(0.0, FilterKind.BLUR.neutral, 0.0)
        assertEquals(0.0, FilterKind.VIGNETTE.neutral, 0.0)
        assertEquals(0.0, FilterKind.SHARPEN.neutral, 0.0)
        // 区间与服务端 / 客户端白名单一致
        assertEquals(-180.0, FilterKind.HUE.min, 0.0)
        assertEquals(180.0, FilterKind.HUE.max, 0.0)
        assertEquals(0.0, FilterKind.VIGNETTE.min, 0.0)
        assertEquals(1.0, FilterKind.VIGNETTE.max, 0.0)
        assertEquals(0.0, FilterKind.BRIGHTNESS.min, 0.0)
        assertEquals(2.0, FilterKind.BRIGHTNESS.max, 0.0)
        assertEquals(0.0, FilterKind.BLUR.min, 0.0)
        assertEquals(20.0, FilterKind.BLUR.max, 0.0)
        for (kind in FilterKind.ordered) {
            val range = QualityWhitelist.filterRanges[kind.id]
            assertNotNull("missing whitelist range for ${kind.id}", range)
            assertEquals(kind.min, range!!.start, 0.0)
            assertEquals(kind.max, range.endInclusive, 0.0)
            assertTrue(kind.neutral in kind.min..kind.max)
        }
        assertEquals(FilterKind.HUE, FilterKind.byId("hue"))
        assertNull(FilterKind.byId("grain"))
    }

    @Test
    fun presetsMatchWebParameters() {
        assertEquals(12, FILTER_PRESETS.size)
        assertEquals(
            listOf("original", "vivid", "warm", "film", "mono", "soft", "sharp", "cool", "sunset", "dream", "noir", "vintage"),
            FILTER_PRESETS.map { it.id },
        )
        // original = 全中性
        assertTrue(paramsToFilterSpecs(presetFilterParams(filterPresetById("original")!!)).isEmpty())
        // 新增 5 个预设参数与任务 / Web 一致
        assertEquals(
            mapOf(
                FilterKind.HUE to -10.0,
                FilterKind.BRIGHTNESS to 1.03,
                FilterKind.CONTRAST to 1.06,
                FilterKind.SATURATE to 1.1,
            ),
            filterPresetById("cool")!!.params,
        )
        assertEquals(
            mapOf(
                FilterKind.BRIGHTNESS to 1.04,
                FilterKind.CONTRAST to 1.1,
                FilterKind.SATURATE to 1.22,
                FilterKind.HUE to -8.0,
                FilterKind.SEPIA to 0.12,
                FilterKind.VIGNETTE to 0.25,
            ),
            filterPresetById("sunset")!!.params,
        )
        assertEquals(
            mapOf(
                FilterKind.BRIGHTNESS to 1.06,
                FilterKind.SATURATE to 1.15,
                FilterKind.BLUR to 0.5,
                FilterKind.HUE to 6.0,
                FilterKind.VIGNETTE to 0.15,
            ),
            filterPresetById("dream")!!.params,
        )
        assertEquals(
            mapOf(
                FilterKind.BRIGHTNESS to 0.95,
                FilterKind.CONTRAST to 1.2,
                FilterKind.SATURATE to 0.9,
                FilterKind.SHARPEN to 0.3,
                FilterKind.VIGNETTE to 0.5,
            ),
            filterPresetById("noir")!!.params,
        )
        assertEquals(
            mapOf(
                FilterKind.SEPIA to 0.35,
                FilterKind.SATURATE to 0.85,
                FilterKind.CONTRAST to 1.05,
                FilterKind.HUE to -5.0,
                FilterKind.VIGNETTE to 0.3,
            ),
            filterPresetById("vintage")!!.params,
        )
        // 每个预设的参数都落在白名单区间内
        for (preset in FILTER_PRESETS) {
            for ((kind, value) in preset.params) {
                assertTrue("${preset.id}.${kind.id}=$value out of range", value in kind.min..kind.max)
            }
        }
    }

    @Test
    fun clampingAndSnappingAndFormatting() {
        assertEquals(180.0, clampFilterValue(FilterKind.HUE, 999.0), 0.0)
        assertEquals(-180.0, clampFilterValue(FilterKind.HUE, -999.0), 0.0)
        assertEquals(0.0, clampFilterValue(FilterKind.HUE, Double.NaN), 0.0)
        assertEquals(FilterKind.BRIGHTNESS.neutral, clampFilterValue(FilterKind.BRIGHTNESS, Double.POSITIVE_INFINITY), 0.0)
        assertEquals(1.0, clampFilterValue(FilterKind.VIGNETTE, 3.0), 0.0)
        assertEquals(0.0, clampFilterValue(FilterKind.VIGNETTE, -1.0), 0.0)

        // 缺失 kind 补中性值,未知/非法值归一化
        val defaults = defaultFilterParams()
        assertEquals(9, defaults.size)
        val partial = clampFilterParams(mapOf(FilterKind.CONTRAST to 1.5))
        assertEquals(1.5, partial[FilterKind.CONTRAST]!!, 0.0)
        assertEquals(1.0, partial[FilterKind.BRIGHTNESS]!!, 0.0)
        assertEquals(0.0, partial[FilterKind.HUE]!!, 0.0)

        val updated = filterParamsWith(defaults, FilterKind.SATURATE, 3.0)
        assertEquals(2.0, updated[FilterKind.SATURATE]!!, 0.0)
        assertEquals(defaults[FilterKind.CONTRAST], updated[FilterKind.CONTRAST])

        // 滑杆吸附:0.3 -> 0.3(无浮点噪声),0.312 -> 0.30,色相按 5 度
        assertEquals(0.3, snapFilterSliderValue(FilterKind.VIGNETTE, 0.2999999), 0.0)
        assertEquals(0.30, snapFilterSliderValue(FilterKind.VIGNETTE, 0.312), 0.0)
        assertEquals(0.35, snapFilterSliderValue(FilterKind.VIGNETTE, 0.34), 0.0)
        assertEquals(10.0, snapFilterSliderValue(FilterKind.HUE, 12.4), 0.0)
        assertEquals(180.0, snapFilterSliderValue(FilterKind.HUE, 200.0), 0.0)
        assertEquals(3.0, snapFilterSliderValue(FilterKind.BLUR, 2.6), 0.0) // blur step 1

        assertEquals("0°", formatFilterValue(FilterKind.HUE, 0.0))
        assertEquals("-10°", formatFilterValue(FilterKind.HUE, -10.0))
        assertEquals("0.5px", formatFilterValue(FilterKind.BLUR, 0.5))
        assertEquals("1.10", formatFilterValue(FilterKind.CONTRAST, 1.1))
        assertEquals("0.25", formatFilterValue(FilterKind.VIGNETTE, 0.25))
    }

    @Test
    fun presetSelectionAndMatching() {
        val sunset = filterPresetById("sunset")!!
        val params = presetFilterParams(sunset)
        assertTrue(matchesFilterPreset(params, sunset))
        assertEquals("sunset", matchedFilterPreset(params)?.id)
        // 改动任一值后不再匹配预设
        val tweaked = filterParamsWith(params, FilterKind.VIGNETTE, 0.5)
        assertFalse(matchesFilterPreset(tweaked, sunset))
        assertNull(matchedFilterPreset(tweaked))
        // 全中性 = original
        assertEquals("original", matchedFilterPreset(defaultFilterParams())?.id)
        assertNull(filterPresetById("no-such-preset"))
    }

    @Test
    fun specsOnlyIncludeNonNeutralKindsInWhitelistOrder() {
        val params = defaultFilterParams() + mapOf(
            FilterKind.SHARPEN to 0.3,
            FilterKind.HUE to -8.0,
            FilterKind.VIGNETTE to 0.25,
        )
        val specs = paramsToFilterSpecs(params)
        assertEquals(listOf("hue", "vignette", "sharpen"), specs.map { it.kind.id })
        assertEquals(-8.0, specs[0].value, 0.0)
        assertEquals(0.25, specs[1].value, 0.0)
        assertEquals(0.3, specs[2].value, 0.0)
        assertTrue(paramsToFilterSpecs(defaultFilterParams()).isEmpty())
        // 越界值输出前 clamp
        val clamped = paramsToFilterSpecs(mapOf(FilterKind.HUE to 999.0))
        assertEquals(180.0, clamped.single().value, 0.0)
    }

    @Test
    fun applyBodyMatchesServerContractAndCarriesNoToken() {
        val body = filterApplyBody(
            "/lib1/movies/a b.mkv",
            listOf(FilterSpec(FilterKind.HUE, -8.0), FilterSpec(FilterKind.VIGNETTE, 0.25)),
            "日落",
        )
        val o = JSONObject(body)
        assertEquals("/lib1/movies/a b.mkv", o.getString("vpath"))
        assertEquals("android", o.getString("client"))
        assertEquals("日落", o.getString("label"))
        assertEquals(setOf("vpath", "filters", "client", "label"), o.keys().asSequence().toSet())
        val arr = o.getJSONArray("filters")
        assertEquals(2, arr.length())
        assertEquals("hue", arr.getJSONObject(0).getString("kind"))
        assertEquals(-8.0, arr.getJSONObject(0).getDouble("value"), 0.0)
        assertEquals("vignette", arr.getJSONObject(1).getString("kind"))
        assertEquals(0.25, arr.getJSONObject(1).getDouble("value"), 0.0)
        // 越界值在请求体里被 clamp
        val clamped = JSONObject(filterApplyBody("/lib1/a.mp4", listOf(FilterSpec(FilterKind.HUE, 500.0))))
        assertEquals(180.0, clamped.getJSONArray("filters").getJSONObject(0).getDouble("value"), 0.0)
        // 令牌绝不能进 URL / 请求体
        assertFalse(body.contains("token", ignoreCase = true))
    }

    @Test
    fun parsesApplyResponseAndErrorFields() {
        val ok = FilterApplyResponse.parse(
            """{"ok":true,"profileId":"filter-12ab34cd56ef","url":"/api/stream?vpath=%2Flib1%2Fa.mkv&profile=filter-12ab34cd56ef","note":"已保存为我的滤镜","burnEnabled":true,"available":true,"label":"日落"}""",
        )
        assertNotNull(ok)
        assertTrue(ok!!.ok)
        assertEquals("filter-12ab34cd56ef", ok.profileId)
        assertEquals("已保存为我的滤镜", ok.note)
        assertTrue(ok.burnEnabled)
        assertTrue(ok.available)
        assertEquals("日落", ok.label)

        val err = FilterApplyResponse.parse("""{"error":"invalid filter","code":"profile_invalid_field"}""")
        assertNotNull(err)
        assertFalse(err!!.ok)
        assertEquals("profile_invalid_field", err.code)
        assertEquals("invalid filter", err.error)
        assertTrue(err.available) // 缺省可用
        assertNull(FilterApplyResponse.parse("not json"))
        assertNull(FilterApplyResponse.parse("{"))
    }

    @Test
    fun errorCodesMapToLocalizedResources() {
        assertEquals(R.string.player_filter_error_invalid, filterErrorRes("profile_invalid_field"))
        assertEquals(R.string.player_quality_error_not_found, filterErrorRes("profile_not_found"))
        assertEquals(R.string.player_quality_error_disabled, filterErrorRes("profile_disabled"))
        assertEquals(R.string.player_quality_error_not_applicable, filterErrorRes("profile_not_applicable"))
        assertEquals(R.string.player_quality_error_superres, filterErrorRes("superres_disabled"))
        assertEquals(R.string.player_quality_error_superres, filterErrorRes("superres_unavailable"))
        assertEquals(R.string.player_filter_error_generic, filterErrorRes("whatever"))
        assertEquals(R.string.player_filter_error_generic, filterErrorRes(""))
    }

    @Test
    fun deepLinkParsesProfileQueryParamSafely() {
        assertEquals("p1080", deepLinkProfileId("/api/stream?vpath=%2Flib1%2Fa.mkv&profile=p1080"))
        assertEquals("filter-12ab34cd56ef", deepLinkProfileId("http://192.168.1.5:52780/play?vpath=%2Fa.mp4&profile=filter-12ab34cd56ef&t=3"))
        // fragment 里的查询串也支持
        assertEquals("noir", deepLinkProfileId("linnas://play#vpath=%2Fa.mp4&profile=noir"))
        // URL 编码的档位 id 解码
        assertEquals("my profile", deepLinkProfileId("/api/stream?profile=my%20profile"))
        assertEquals("", deepLinkProfileId(null))
        assertEquals("", deepLinkProfileId(""))
        assertEquals("", deepLinkProfileId("/api/stream?vpath=%2Flib1%2Fa.mkv"))
        assertEquals("", deepLinkProfileId("/api/stream?profiled=p1080"))
        assertEquals("", deepLinkProfileId("/api/stream?profile="))
        // 只取 profile 参数,不把 token / 其它参数带出来
        assertEquals("p720", deepLinkProfileId("/api/stream?token=secret&profile=p720"))
        assertEquals("", deepLinkProfileId("/api/stream?token=secret"))
    }

    @Test
    fun cellularTransportAndHighBitrateDetection() {
        // TRANSPORT_CELLULAR=0,WIFI=1,ETHERNET=3
        val cellular = 1 shl 0
        val wifi = 1 shl 1
        val ethernet = 1 shl 3
        assertTrue(isCellularTransport(cellular))
        assertFalse(isCellularTransport(wifi))
        assertFalse(isCellularTransport(wifi or cellular))
        assertFalse(isCellularTransport(ethernet))
        assertFalse(isCellularTransport(0))

        // 高码率档位:720p/1080p/enhance-* 或 transcode ≥1.5Mbps
        assertTrue(shouldSuggestLowData(PublicProfile(id = "1080p")))
        assertTrue(shouldSuggestLowData(PublicProfile(id = "720p")))
        assertTrue(shouldSuggestLowData(PublicProfile(id = "enhance-4x")))
        assertTrue(shouldSuggestLowData(
            PublicProfile(id = "p1080", clarity = ClaritySpec("transcode", 1920, 1080, 4_000_000, 128_000, "frag-mp4")),
        ))
        assertTrue(shouldSuggestLowData(
            PublicProfile(id = "borderline", clarity = ClaritySpec("transcode", 1280, 720, 1_500_000, 128_000, "frag-mp4")),
        ))
        assertFalse(shouldSuggestLowData(
            PublicProfile(id = "low", clarity = ClaritySpec("transcode", 640, 360, 800_000, 128_000, "frag-mp4")),
        ))
        assertFalse(shouldSuggestLowData(PublicProfile(id = "original", clarity = ClaritySpec("direct"))))
        assertFalse(shouldSuggestLowData(null))
    }

    @Test
    fun filterWhitelistHasHueAndVignetteDefaults() {
        // hue 中性 0 与 vignette 中性 0 是「不改变画面」的默认
        assertTrue(QualityWhitelist.isValidFilter(QualityFilter("hue", 0.0)))
        assertTrue(QualityWhitelist.isValidFilter(QualityFilter("vignette", 0.0)))
        assertFalse(QualityWhitelist.isValidFilter(QualityFilter("hue", 180.1)))
        assertFalse(QualityWhitelist.isValidFilter(QualityFilter("vignette", -0.01)))
    }

    @Test
    fun serverFilterPresetsDriveFilterPanel() {
        val transcode = ClaritySpec("transcode", 0, 0, 8_000_000, 160_000, "frag-mp4")
        val vivid = PublicProfile(
            id = "preset-vivid", kind = "filter", label = "鲜艳", clarity = transcode,
            filters = listOf(QualityFilter("saturate", 1.3), QualityFilter("contrast", 1.08)),
            preset = true,
        )
        val custom = PublicProfile(
            id = "look-custom", kind = "filter", label = "自定义预设", clarity = transcode,
            filters = listOf(QualityFilter("sepia", 0.5)), preset = true,
        )
        val user = PublicProfile(
            id = "filter-abc", kind = "filter", label = "我的滤镜", clarity = transcode,
            filters = listOf(QualityFilter("sepia", 0.5)),
        )
        val off = vivid.copy(id = "preset-off", preset = true, available = false)
        val presets = filterPresetsFor(listOf(vivid, custom, user, off))
        assertEquals(listOf("original", "vivid", "look-custom"), presets.map { it.id })
        // 内置预设复用本地多语言名;自定义预设用服务端 label
        assertEquals(R.string.player_filter_preset_vivid, presets[1].nameRes)
        assertEquals(1.3, presets[1].params[FilterKind.SATURATE]!!, 0.0)
        assertEquals(0, presets[2].nameRes)
        assertEquals("自定义预设", presets[2].label)
        assertEquals("look-custom", matchedFilterPreset(presetFilterParams(presets[2]), presets)?.id)
        // 用户烧录滤镜、不可用预设不进滤镜面板预设列表
        assertNull(presets.firstOrNull { it.id == "filter-abc" })
        assertNull(presets.firstOrNull { it.id == "off" })
    }

    @Test
    fun filterPresetsFallBackToLocalWhenServerHasNoPresets() {
        assertEquals(FILTER_PRESETS.map { it.id }, filterPresetsFor(emptyList()).map { it.id })
        val userOnly = PublicProfile(
            id = "filter-abc", kind = "filter", label = "我的滤镜",
            clarity = ClaritySpec("transcode", 0, 0, 8_000_000, 160_000, "frag-mp4"),
            filters = listOf(QualityFilter("sepia", 0.5)),
        )
        assertEquals(FILTER_PRESETS.map { it.id }, filterPresetsFor(listOf(userOnly)).map { it.id })
        assertNotNull(filterPresetById("vivid"))
    }

    @Test
    fun spaceAttachmentDirectProfileAllowedAndQueryPreserved() {
        val url = "http://nas.local/api/space/attachment?id=att1&exp=123&sig=a%2Bb"
        assertTrue(isSpaceAttachmentUrl(url))
        assertFalse(isSpaceAttachmentUrl("http://nas.local/api/space/attachment/thumb?id=1"))
        assertTrue(canApplyQualityToVpath(url))
        val out = withDirectStreamProfile(url, "filter-abc")
        assertTrue(out.contains("profile=filter-abc"))
        assertTrue(out.contains("client=android"))
        assertTrue(out.contains("id=att1"))
        assertTrue(out.contains("sig=a%2Bb"))
        assertEquals(url, withDirectStreamProfile(url, "original"))
        val again = withDirectStreamProfile(out, "filter-xyz")
        assertTrue(again.contains("profile=filter-xyz"))
        assertFalse(again.contains("filter-abc"))
    }

    @Test
    fun publicProfileParsePresetFlag() {
        val p = PublicProfile.parse(JSONObject("""{"id":"preset-vivid","kind":"filter","preset":true,"label":"鲜艳"}"""))!!
        assertTrue(p.preset)
        assertTrue(p.toJson().optBoolean("preset"))
        // 旧服务端没有 preset 字段 → false
        val old = PublicProfile.parse(JSONObject("""{"id":"preset-vivid","kind":"filter","label":"鲜艳"}"""))!!
        assertFalse(old.preset)
    }
}
