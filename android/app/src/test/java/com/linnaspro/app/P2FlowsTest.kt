package com.linnaspro.app

import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.linnaspro.app.ui.login.LoginScreen
import com.linnaspro.app.ui.login.LoginUiState
import com.linnaspro.app.ui.settings.SettingsConnectionScreen
import com.linnaspro.app.ui.settings.SettingsConnectionState
import com.linnaspro.app.ui.testkit.setContentThemed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * P2-2 / P2-4 / P2-8 回归：
 *  - 登录页可输入并触发登录、错误文案按友好层显示（不泄漏原始异常）；
 *  - 设置页在非 TLS（HTTP 明文）连接时显示风险提示；
 *  - 帮助页渲染全部帮助条目且「查看引导」可点击；
 *  - open_vpath 进程内通道只接受 /lib 前缀、拒绝 `..`，且 API 34 以下不接受外部 Intent extra。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = RobolectricDeviceQualifiers.Pixel5)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class P2FlowsTest {

    @get:Rule
    val compose = createComposeRule()

    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test
    fun loginScreen_acceptsInputAndClickLogin() {
        val state = LoginUiState().apply {
            serverLabel = "192.168.1.10"
            bioVisible = false
        }
        var loginClicked = 0
        var switched = 0
        compose.setContentThemed {
            LoginScreen(
                state = state,
                onLogin = { loginClicked++ },
                onSkip = {},
                onSwitchServer = { switched++ },
                onBio = {},
            )
        }
        val fields = compose.onAllNodes(hasSetTextAction())
        fields[0].performTextInput("alice")
        fields[1].performTextInput("secret123")
        assertEquals("alice", state.username)
        assertEquals("secret123", state.password)
        compose.onNodeWithText(ctx.getString(R.string.action_login)).performClick()
        assertEquals(1, loginClicked)
        compose.onNodeWithText(ctx.getString(R.string.login_switch_server)).performClick()
        assertEquals(1, switched)
    }

    @Test
    fun loginScreen_errorUsesFriendlyTextOnly() {
        val friendly = ctx.getString(R.string.err_connect_failed)
        val state = LoginUiState().apply { error = friendly }
        compose.setContentThemed {
            LoginScreen(state = state, onLogin = {}, onSkip = {}, onSwitchServer = {}, onBio = {})
        }
        compose.onNodeWithText(friendly).assertIsDisplayed()
    }

    @Test
    fun settingsConnection_httpShowsCleartextWarning() {
        val state = SettingsConnectionState().apply {
            serverTitle = "192.168.1.10:8080"
            tlsEnabled = false
        }
        compose.setContentThemed {
            SettingsConnectionScreen(
                state = state,
                onScan = {}, onManual = {}, onLogin = {}, onLogout = {},
                onChangeToken = {}, onBio = {}, onSysInfo = {},
            )
        }
        compose.onNodeWithText(ctx.getString(R.string.settings_cleartext_warn_title)).assertIsDisplayed()
    }

    @Test
    fun settingsConnection_tlsHidesCleartextWarning() {
        val state = SettingsConnectionState().apply {
            serverTitle = "nas.example.com"
            tlsEnabled = true
            tlsFingerprint = "AB:CD"
        }
        compose.setContentThemed {
            SettingsConnectionScreen(
                state = state,
                onScan = {}, onManual = {}, onLogin = {}, onLogout = {},
                onChangeToken = {}, onBio = {}, onSysInfo = {},
            )
        }
        compose.onNodeWithText(ctx.getString(R.string.settings_cleartext_warn_title)).assertDoesNotExist()
        compose.onNodeWithText(ctx.getString(R.string.settings_tls_on)).assertIsDisplayed()
    }

    @Test
    fun helpBody_showsAllEntriesAndGuideButton() {
        var guideOpened = 0
        compose.setContentThemed {
            HelpBody(onBack = {}, onOpenGuide = { guideOpened++ })
        }
        for (res in listOf(
            R.string.help_title, R.string.help_connect_title, R.string.help_transfer_title,
            R.string.help_space_title, R.string.help_security_title,
        )) {
            compose.onNodeWithText(ctx.getString(res)).assertIsDisplayed()
        }
        compose.onNodeWithText(ctx.getString(R.string.help_open_guide)).performClick()
        assertEquals(1, guideOpened)
    }

    @Test
    fun internalNav_acceptsOnlyLibraryPaths() {
        InternalNav.requestOpenVpath("/lib1/docs")
        assertEquals("/lib1/docs", InternalNav.consumeOpenVpath())
        assertNull(InternalNav.consumeOpenVpath())

        InternalNav.requestOpenVpath("/etc/passwd")
        assertNull("非 /lib 路径必须被忽略", InternalNav.consumeOpenVpath())

        InternalNav.requestOpenVpath("/lib1/../secret")
        assertNull("包含 .. 的路径必须被拒绝", InternalNav.consumeOpenVpath())
    }

    @Test
    fun internalNav_filesTabRequestIsOneShot() {
        assertFalse(InternalNav.consumeOpenFilesTab())
        InternalNav.requestOpenFilesTab()
        assertTrue(InternalNav.consumeOpenFilesTab())
        assertFalse("一次请求只能消费一次", InternalNav.consumeOpenFilesTab())
    }

    @Test
    fun internalNav_legacyIntentExtraRejectedBelowApi34() {
        // @Config(sdk = [33])：API 34 以下拿不到可信的 launchedFromPackage，统一拒绝旧通道。
        assertFalse(InternalNav.allowLegacyIntentExtra(ctx, ctx.packageName))
        val intent = Intent().putExtra("open_vpath", "/lib1/x")
        assertEquals("/lib1/x", InternalNav.legacyVpathFromIntent(intent))
        assertNull(InternalNav.legacyVpathFromIntent(Intent().putExtra("open_vpath", "/lib1/../x")))
        // 但即使 Intent 里有合法路径，没有内部通道时 MainActivity 也不会采用（见 allowLegacyIntentExtra=false）。
        InternalNav.requestOpenVpath("/lib2/y")
        assertEquals("/lib2/y", InternalNav.consumeOpenVpath())
        assertTrue(InternalNav.consumeOpenVpath() == null)
    }
}