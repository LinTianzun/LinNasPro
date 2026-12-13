package com.linnaspro.app.ui.onboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 首启向导纯逻辑:步骤导航、可否前进、配对二维码内容选择。 */
class OnboardLogicTest {

    @Test
    fun stepsInOrderAndIndexable() {
        assertEquals(4, onboardSteps.size)
        assertEquals(OnboardStep.Storage, onboardSteps.first())
        assertEquals(OnboardStep.Done, onboardSteps.last())
        assertEquals(0, onboardStepIndex(OnboardStep.Storage))
        assertEquals(3, onboardStepIndex(OnboardStep.Done))
    }

    @Test
    fun nextAdvancesAndClampsAtLast() {
        assertEquals(OnboardStep.Account, onboardNext(OnboardStep.Storage))
        assertEquals(OnboardStep.Connect, onboardNext(OnboardStep.Account))
        assertEquals(OnboardStep.Done, onboardNext(OnboardStep.Connect))
        assertEquals(OnboardStep.Done, onboardNext(OnboardStep.Done))
    }

    @Test
    fun backRetreatsAndClampsAtFirst() {
        assertEquals(OnboardStep.Connect, onboardBack(OnboardStep.Done))
        assertEquals(OnboardStep.Storage, onboardBack(OnboardStep.Account))
        assertEquals(OnboardStep.Storage, onboardBack(OnboardStep.Storage))
    }

    @Test
    fun storageStepRequiresLibraryOthersDoNot() {
        assertFalse(onboardCanProceed(OnboardStep.Storage, hasLibrary = false))
        assertTrue(onboardCanProceed(OnboardStep.Storage, hasLibrary = true))
        assertTrue(onboardCanProceed(OnboardStep.Account, hasLibrary = false))
        assertTrue(onboardCanProceed(OnboardStep.Connect, hasLibrary = false))
        assertTrue(onboardCanProceed(OnboardStep.Done, hasLibrary = false))
    }

    @Test
    fun pairContentPreference() {
        // uri 优先
        assertEquals("linnas://pair?code=1", onboardPairContent("linnas://pair?code=1", listOf("http://a"), "http://b"))
        // 空 uri 回退 urls[0]
        assertEquals("http://a", onboardPairContent("  ", listOf("", "http://a"), "http://b"))
        // 都空回退 baseUrl
        assertEquals("http://b", onboardPairContent(null, emptyList(), "http://b"))
        // 全空 → null
        assertNull(onboardPairContent(null, emptyList(), "  "))
    }
}

/** JSON 解析需要 Robolectric 提供真实的 org.json 实现(纯 JVM 下是 not-mocked stub)。 */
@RunWith(RobolectricTestRunner::class)
class OnboardParseTest {

    @Test
    fun parsesLibrariesArray() {
        val json = """
            [
              {"id":"1","name":"影片","path":"D:/media"},
              {"id":"2","name":"照片","path":"D:/photos"},
              {"id":"3","path":"没有名字会被跳过"}
            ]
        """.trimIndent()
        val libs = onboardLibrariesFromJson(json)
        assertEquals(2, libs.size)
        assertEquals("影片", libs[0].name)
        assertEquals("D:/media", libs[0].path)
        assertEquals("照片", libs[1].name)
    }

    @Test
    fun malformedJsonReturnsEmpty() {
        assertTrue(onboardLibrariesFromJson("not json").isEmpty())
        assertTrue(onboardLibrariesFromJson("{}").isEmpty())
    }
}
