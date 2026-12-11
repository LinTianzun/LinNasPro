package com.linnaspro.app.architecture

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 配对失败文案护栏（2.4.53）：
 * 2026-12-11 前 `MainActivity` 把所有 `ApiException` 都显示成「配对码已失效或已用过」，
 * 服务端 5xx / 403 也会这样 —— 用户会白白去刷新二维码。
 * 现在 `ApiException` 带 `code`，catch 里按 5xx / 403 / 其余分流。
 */
class PairErrorMessageGuardTest {

    private fun read(rel: String): String {
        val f = File("src/main/java/com/linnaspro/app/$rel")
        assertTrue("missing $rel", f.isFile)
        return f.readText()
    }

    @Test
    fun apiExceptionCarriesHttpCode() {
        val t = read("ApiTypes.kt")
        assertTrue(
            "ApiException must carry the HTTP status so callers can tell 5xx from 400",
            Regex("class ApiException\\(message: String, val code: Int = 0\\)").containsMatchIn(t),
        )
        val c = read("LinNasClient.kt")
        assertTrue("apiFailure must pass the status code through", c.contains("ApiException(parseErr(body, code), code)"))
    }

    @Test
    fun pairClaimBranchesOnStatus() {
        val m = read("MainActivity.kt")
        val block = m.substringAfter("} catch (e: ApiException) {").substringBefore("} catch (e: java.io.IOException)")
        assertTrue("5xx must not claim the code expired", block.contains("e.code >= 500 -> R.string.ui_server_error"))
        assertTrue("403 must have its own message", block.contains("e.code == 403 -> R.string.ui_no_permission"))
        assertTrue("400/401 still say the code expired", block.contains("else -> R.string.ui_pair_code_expired"))
    }

    @Test
    fun newMessagesExistInBothLocales() {
        for (res in listOf("values/strings.xml", "values-en/strings.xml")) {
            val f = File("src/main/res/$res")
            assertTrue("missing $res", f.isFile)
            val t = f.readText()
            for (k in listOf("ui_server_error", "ui_no_permission")) {
                assertTrue("$res missing $k", t.contains("name=\"$k\""))
            }
        }
    }
}
