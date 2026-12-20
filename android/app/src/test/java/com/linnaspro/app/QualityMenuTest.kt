package com.linnaspro.app.player

import com.linnaspro.app.R
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** T04 画质档位:DTO 解析、档位过滤、白名单、切档保进度等纯逻辑测试。 */
@RunWith(RobolectricTestRunner::class)
class QualityMenuTest {

    private fun profile(
        id: String,
        label: String = id,
        available: Boolean = true,
        enabled: Boolean = true,
        note: String = "",
    ) = PublicProfile(id = id, label = label, available = available, enabled = enabled, note = note)

    @Test
    fun parsesAvailableResponseWithNestedClarityAndFilters() {
        val json = JSONObject(
            """
            {
              "profiles": [
                {
                  "id": "p1080",
                  "label": "1080P",
                  "clarity": {"mode":"transcode","maxWidth":1920,"maxHeight":1080,"videoBps":4000000,"audioBps":128000,"container":"frag-mp4"},
                  "filters": [{"kind":"sharpen","value":0.5},{"kind":"contrast","value":1.1}],
                  "superRes": {"mode":"sharpen","modelId":"","scale":0},
                  "burnEnabled": true,
                  "note": "推荐",
                  "available": true,
                  "reason": ""
                },
                {
                  "id": "p40",
                  "label": "4K AI",
                  "clarity": {"mode":"transcode","maxWidth":3840,"maxHeight":2160,"videoBps":12000000,"audioBps":192000,"container":"frag-mp4"},
                  "filters": [],
                  "superRes": {"mode":"ai","modelId":"realesrgan-x4","scale":4},
                  "burnEnabled": false,
                  "note": "",
                  "available": false,
                  "reason": "GPU 不可用"
                }
              ],
              "defaultProfile": "p1080"
            }
            """.trimIndent(),
        )
        val available = QualityAvailable.parse(json)
        assertNotNull(available)
        assertEquals("p1080", available!!.defaultProfile)
        assertEquals(2, available.profiles.size)
        val first = available.profiles[0]
        assertEquals("transcode", first.clarity.mode)
        assertEquals(1920, first.clarity.maxWidth)
        assertEquals(4_000_000, first.clarity.videoBps)
        assertEquals("frag-mp4", first.clarity.container)
        assertEquals(listOf("sharpen", "contrast"), first.filters.map { it.kind })
        assertEquals(1.1, first.filters[1].value, 0.0001)
        assertEquals("sharpen", first.superRes.mode)
        assertTrue(first.burnEnabled)
        assertEquals("推荐", first.note)
        assertTrue(first.available)
        val second = available.profiles[1]
        assertEquals("ai", second.superRes.mode)
        assertEquals("realesrgan-x4", second.superRes.modelId)
        assertEquals(4.0, second.superRes.scale, 0.0001)
        assertFalse(second.available)
        assertEquals("GPU 不可用", second.reason)
    }

    @Test
    fun availableParseToleratesMissingFieldsAndMalformedJson() {
        val available = QualityAvailable.parse("""{"profiles":[{"id":"a"}]}""")
        assertNotNull(available)
        assertEquals(1, available!!.profiles.size)
        assertEquals("a", available.profiles[0].id)
        assertEquals("a", available.profiles[0].label)
        assertEquals("direct", available.profiles[0].clarity.mode)
        assertTrue(available.profiles[0].available)
        assertNull(QualityAvailable.parse("not json"))
        assertNull(ActivateResponse.parse("{"))
    }

    @Test
    fun parsesActivateResponseAndErrorFields() {
        val ok = ActivateResponse.parse(
            """{"kind":"stream","url":"/api/stream?vpath=%2Flib1%2Fa.mkv&profile=p1080","note":"ok","available":true}""",
        )
        assertNotNull(ok)
        assertEquals("stream", ok!!.kind)
        assertTrue(ok.url.contains("profile=p1080"))
        assertEquals("ok", ok.note)
        assertTrue(ok.available)
        val err = ActivateResponse.parse("""{"error":"disabled","code":"profile_disabled"}""")
        assertEquals("profile_disabled", err!!.code)
        assertEquals("disabled", err.error)
        assertTrue(err.available)
    }

    @Test
    fun menuShowsOnlyAvailableAndEnabledProfilesInOrder() {
        val profiles = listOf(
            profile("a", available = false),
            profile("b", label = "B"),
            profile("c", enabled = false),
            profile("b", label = "B duplicate"),
            profile("", label = "blank"),
            profile("null", label = "null"),
            profile("d", label = "D"),
        )
        val menu = qualityMenuProfiles(profiles)
        assertEquals(listOf("b", "d"), menu.map { it.id })
        assertEquals("B", menu[0].label)
        assertTrue(qualityMenuProfiles(emptyList()).isEmpty())
    }

    @Test
    fun serverNoteIsCarriedThroughForDisplay() {
        val menu = qualityMenuProfiles(listOf(profile("p", note = "适合低带宽")))
        assertEquals("适合低带宽", menu.single().note)
    }

    @Test
    fun resolveProfilePrefersSavedThenDefaultThenFirst() {
        val profiles = listOf(profile("original"), profile("p720"), profile("p1080"))
        assertEquals("p720", resolveQualityProfile(profiles, "p720", "p1080"))
        // 记忆的档位已下架 → 回落服务端默认
        assertEquals("p1080", resolveQualityProfile(profiles, "gone", "p1080"))
        // 默认档位不可用 → 回落第一个可用档
        assertEquals("original", resolveQualityProfile(profiles, "", "gone"))
        assertEquals("", resolveQualityProfile(emptyList(), "p720", "p1080"))
    }

    @Test
    fun switchingProfileKeepsPositionWithinBounds() {
        // 正常位置原样保留(转码 ↔ 直连切换时不丢进度)
        assertEquals(83_500L, qualitySwitchPosition(83_500L, 600_000L))
        // 越界夹到时长内
        assertEquals(600_000L, qualitySwitchPosition(900_000L, 600_000L))
        // 时长未知(转码流未返时长)时只做非负保护
        assertEquals(120_000L, qualitySwitchPosition(120_000L, 0L))
        assertEquals(0L, qualitySwitchPosition(-5_000L, 600_000L))
        assertEquals(0L, qualitySwitchPosition(-1L, 0L))
    }

    @Test
    fun profileLabelFallsBackWhenUnknown() {
        val profiles = listOf(profile("p1080", label = "1080P"))
        assertEquals("1080P", qualityProfileLabel(profiles, "p1080", "自动"))
        assertEquals("自动", qualityProfileLabel(profiles, "gone", "自动"))
        assertEquals("自动", qualityProfileLabel(emptyList(), "", "自动"))
    }

    @Test
    fun errorCodesMapToLocalizedResources() {
        assertEquals(R.string.player_quality_error_not_found, qualityErrorRes("profile_not_found"))
        assertEquals(R.string.player_quality_error_disabled, qualityErrorRes("profile_disabled"))
        assertEquals(R.string.player_quality_error_not_applicable, qualityErrorRes("profile_not_applicable"))
        assertEquals(R.string.player_quality_error_superres, qualityErrorRes("superres_disabled"))
        assertEquals(R.string.player_quality_error_superres, qualityErrorRes("superres_unavailable"))
        assertEquals(R.string.player_quality_error_generic, qualityErrorRes("whatever"))
        assertEquals(R.string.player_quality_error_generic, qualityErrorRes(""))
    }

    @Test
    fun activateBodyMatchesServerContractAndHasNoToken() {
        val o = JSONObject(qualityActivateBody("/lib1/movies/a b.mkv", "p1080"))
        assertEquals("/lib1/movies/a b.mkv", o.getString("vpath"))
        assertEquals("p1080", o.getString("profileId"))
        assertEquals("android", o.getString("client"))
        assertEquals(setOf("vpath", "profileId", "client"), o.keys().asSequence().toSet())
    }

    @Test
    fun pipelineDecisionMatchesServerSemantics() {
        val original = PublicProfile(id = "original", clarity = ClaritySpec("direct"))
        assertFalse(qualityProfileNeedsPipeline(original))
        assertFalse(qualityProfileNeedsPipeline(null))
        assertFalse(qualityProfileNeedsPipeline(PublicProfile(id = "plain", clarity = ClaritySpec("direct"))))
        assertTrue(qualityProfileNeedsPipeline(PublicProfile(id = "p720", clarity = ClaritySpec("transcode", 1280, 720, 2_000_000, 128_000, "frag-mp4"))))
        assertTrue(qualityProfileNeedsPipeline(
            PublicProfile(id = "sharp", clarity = ClaritySpec("direct"), filters = listOf(QualityFilter("sharpen", 0.5))),
        ))
        assertTrue(qualityProfileNeedsPipeline(
            PublicProfile(id = "sr", clarity = ClaritySpec("direct"), superRes = SuperResSpec("sharpen")),
        ))
    }

    @Test
    fun whitelistAcceptsValidProfile() {
        val p = PublicProfile(
            id = "p1080",
            label = "1080P",
            clarity = ClaritySpec("transcode", 1920, 1080, 4_000_000, 128_000, "frag-mp4"),
            filters = listOf(
                QualityFilter("brightness", 1.05),
                QualityFilter("contrast", 1.1),
                QualityFilter("saturate", 1.2),
                QualityFilter("grayscale", 0.0),
                QualityFilter("sepia", 1.0),
                QualityFilter("blur", 2.0),
                QualityFilter("sharpen", 0.5),
            ),
            superRes = SuperResSpec("sharpen"),
            burnEnabled = true,
        )
        assertTrue(QualityWhitelist.isSupported(p))
        assertTrue(QualityWhitelist.hasKnownFilterKinds(p))
    }

    @Test
    fun whitelistRejectsUnknownOrOutOfRangeValues() {
        val original = PublicProfile(id = "original", clarity = ClaritySpec("direct"))
        assertTrue(QualityWhitelist.isSupported(original))

        // 未知滤镜 kind
        assertFalse(QualityWhitelist.isValidFilter(QualityFilter("grain", 0.5)))
        assertFalse(QualityWhitelist.isSupported(
            original.copy(filters = listOf(QualityFilter("grain", 0.5))),
        ))
        assertFalse(QualityWhitelist.hasKnownFilterKinds(
            original.copy(filters = listOf(QualityFilter("grain", 0.5))),
        ))
        // T08:9 种滤镜白名单与默认值/区间(色相 [-180,180]、暗角 [0,1])
        assertTrue(QualityWhitelist.isValidFilter(QualityFilter("vignette", 0.5)))
        assertTrue(QualityWhitelist.isValidFilter(QualityFilter("vignette", 1.0)))
        assertFalse(QualityWhitelist.isValidFilter(QualityFilter("vignette", 1.1)))
        assertTrue(QualityWhitelist.isValidFilter(QualityFilter("hue", -180.0)))
        assertTrue(QualityWhitelist.isValidFilter(QualityFilter("hue", 180.0)))
        assertFalse(QualityWhitelist.isValidFilter(QualityFilter("hue", 181.0)))
        assertFalse(QualityWhitelist.isValidFilter(QualityFilter("hue", -181.0)))
        assertTrue(QualityWhitelist.isValidFilter(QualityFilter("brightness", 0.1)))
        assertFalse(QualityWhitelist.isValidFilter(QualityFilter("brightness", 2.1)))
        assertFalse(QualityWhitelist.isValidFilter(QualityFilter("brightness", -0.1)))
        assertFalse(QualityWhitelist.isValidFilter(QualityFilter("blur", 21.0)))
        assertFalse(QualityWhitelist.isValidFilter(QualityFilter("blur", -1.0)))
        assertFalse(QualityWhitelist.isValidFilter(QualityFilter("contrast", Double.NaN)))
        assertEquals(9, QualityWhitelist.filterKinds.size)

        // clarity 枚举 / 码率 / 容器
        assertFalse(QualityWhitelist.isValidClarity(ClaritySpec("weird")))
        assertFalse(QualityWhitelist.isValidClarity(ClaritySpec("transcode", 1920, 1080, 100_000, 128_000, "frag-mp4")))
        assertFalse(QualityWhitelist.isValidClarity(ClaritySpec("transcode", 1920, 1080, 4_000_000, 8_000, "frag-mp4")))
        assertFalse(QualityWhitelist.isValidClarity(ClaritySpec("transcode", 1920, 1080, 4_000_000, 128_000, "mp4")))
        assertFalse(QualityWhitelist.isValidClarity(ClaritySpec("direct", 1920, 1080, 4_000_000, 0, "")))

        // superRes:未知模式 / 非法 modelId / 非法倍率 / 非 AI 模式带参数
        assertFalse(QualityWhitelist.isValidSuperRes(SuperResSpec("neural")))
        assertFalse(QualityWhitelist.isValidSuperRes(SuperResSpec("ai", "Bad_Model", 4.0)))
        assertFalse(QualityWhitelist.isValidSuperRes(SuperResSpec("ai", "realesrgan", 5.0)))
        assertFalse(QualityWhitelist.isValidSuperRes(SuperResSpec("ai", "realesrgan", 2.5)))
        assertFalse(QualityWhitelist.isValidSuperRes(SuperResSpec("sharpen", "", 2.0)))
        assertTrue(QualityWhitelist.isValidSuperRes(SuperResSpec("off")))
        assertTrue(QualityWhitelist.isValidSuperRes(SuperResSpec("ai", "realesrgan-x4", 4.0)))
        assertTrue(QualityWhitelist.isValidSuperRes(SuperResSpec("ai", "a", 2.0)))
    }

    @Test
    fun lanServerUrlDetectsPrivateNetworks() {
        assertTrue(isLanServerUrl("http://192.168.1.10:52780"))
        assertTrue(isLanServerUrl("192.168.1.10:52780"))
        assertTrue(isLanServerUrl("http://10.0.0.8:52780"))
        assertTrue(isLanServerUrl("http://172.16.5.2"))
        assertTrue(isLanServerUrl("http://172.31.255.1"))
        assertTrue(isLanServerUrl("http://localhost:52780"))
        assertTrue(isLanServerUrl("http://nas.local:8080"))
        assertTrue(isLanServerUrl("http://[fe80::1]:52780"))
        assertFalse(isLanServerUrl("http://172.32.0.1"))
        assertFalse(isLanServerUrl("https://nas.example.com"))
        assertFalse(isLanServerUrl("http://8.8.8.8"))
        assertFalse(isLanServerUrl(""))
        assertFalse(isLanServerUrl("http://999.1.1.1"))
    }

    @Test
    fun lanDefaultsToOriginalWithoutDroppingRememberedPref() {
        // 局域网:记忆的转码档不自动套用,统一回原画
        assertEquals("original", qualityInitialPreferred("", "enhance-2k", true))
        assertEquals("original", qualityInitialPreferred("", "", true))
        // 外网:沿用记忆的档位;空/原画交给服务端默认档
        assertEquals("enhance-2k", qualityInitialPreferred("", "enhance-2k", false))
        assertEquals("", qualityInitialPreferred("", "", false))
        assertEquals("", qualityInitialPreferred("", "original", false))
        // 深链显式指定:任何时候都优先
        assertEquals("p720", qualityInitialPreferred("p720", "enhance-2k", true))
    }
}
