package com.linnaspro.app.ui.settings

import com.linnaspro.app.ui.errtext.ErrorText
import com.linnaspro.app.compose.LinNasType

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.R
import com.linnaspro.app.ThemeStore
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.data.NasRepository
import com.linnaspro.app.ui.common.SubAction
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubNote
import com.linnaspro.app.ui.compose.ScreenTopBar
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.linnaspro.app.Snack

/**
 * 修改密码页(Compose)—— 旧 `SettingsTabController.changePasswordFlow()` 与
 * `ensureDefaultPasswordChanged()` 的等价实现。
 *
 * 两种用法:
 * - [start] 普通修改(「我的 → 修改密码」/ 设置 → 安全);
 * - [start] `forced = true` 用于「必须修改默认密码」的强制闸门:
 *   取消/退出登录会走 [SettingsLogic.logout],成功则 `RESULT_OK` 交回调用方继续连接流程。
 */
@AndroidEntryPoint
class ChangePasswordActivity : ComponentActivity() {

    @Inject
    lateinit var repo: NasRepository

    private var oldPassword by mutableStateOf("")
    private var newPassword by mutableStateOf("")
    private var confirmPassword by mutableStateOf("")
    private var errorRes by mutableStateOf<Int?>(null)
    private var busy by mutableStateOf(false)

    private val forced: Boolean
        get() = intent.getBooleanExtra(EXTRA_FORCED, false)

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        setContent {
            LinNasTheme {
                ChangePasswordScreen(
                    forced = intent.getBooleanExtra(EXTRA_FORCED, false),
                    oldPassword = oldPassword,
                    newPassword = newPassword,
                    confirmPassword = confirmPassword,
                    errorRes = errorRes,
                    busy = busy,
                    onOld = { oldPassword = it; errorRes = null },
                    onNew = { newPassword = it; errorRes = null },
                    onConfirm = { confirmPassword = it; errorRes = null },
                    onSubmit = { submit() },
                    onLogout = { logoutAndExit() },
                    onDismiss = { finish() },
                )
            }
        }
    }

    /** 校验 → 调 `changeMyPassword` → 成功回传 `RESULT_OK`。规则在 [SettingsLogic](纯函数)。 */
    private fun submit() {
        if (busy) return
        when (SettingsLogic.passwordProblem(oldPassword, newPassword, confirmPassword)) {
            SettingsLogic.PasswordProblem.OLD_OR_SHORT -> {
                errorRes = R.string.me_pw_short
                return
            }

            SettingsLogic.PasswordProblem.MISMATCH -> {
                errorRes = R.string.me_pw_mismatch
                return
            }

            SettingsLogic.PasswordProblem.NONE -> Unit
        }
        busy = true
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { repo.changeMyPassword(oldPassword, newPassword) }
                toast(getString(R.string.me_pw_done))
                setResult(RESULT_OK)
                finish()
            } catch (e: Exception) {
                errorRes = null
                toast(getString(R.string.me_pw_fail, ErrorText.reason(applicationContext, e)))
            } finally {
                busy = false
            }
        }
    }

    private fun logoutAndExit() {
        lifecycleScope.launch {
            SettingsLogic.logout(this@ChangePasswordActivity, repo)
            toast(getString(R.string.settings_logged_out))
            finish()
        }
    }

    private fun toast(message: String) {
        Snack.show(message)
    }

    companion object {
        private const val EXTRA_FORCED = "forced"

        /** 打开修改密码页;[forced] = true 时为「必须修改默认密码」闸门。 */
        fun start(ctx: Context, forced: Boolean = false) {
            ctx.startActivity(Intent(ctx, ChangePasswordActivity::class.java).putExtra(EXTRA_FORCED, forced))
        }
    }
}

@Composable
private fun ChangePasswordScreen(
    forced: Boolean,
    oldPassword: String,
    newPassword: String,
    confirmPassword: String,
    errorRes: Int?,
    busy: Boolean,
    onOld: (String) -> Unit,
    onNew: (String) -> Unit,
    onConfirm: (String) -> Unit,
    onSubmit: () -> Unit,
    onLogout: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = LocalLinNasColors.current
    Column(Modifier.fillMaxSize().background(colors.ink)) {
        ScreenTopBar(
            title = stringResource(if (forced) R.string.settings_password_forced_title else R.string.me_pw_title),
            onBack = if (forced) onLogout else onDismiss,
        )
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
        ) {
            if (forced) {
                SubCard {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        SubNote(stringResource(R.string.settings_password_forced_sub))
                    }
                }
            }
            SubCard {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    OutlinedTextField(
                        value = oldPassword,
                        onValueChange = onOld,
                        singleLine = true,
                        label = { Text(stringResource(R.string.me_pw_old), fontSize = LinNasType.CAPTION.sp) },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = newPassword,
                        onValueChange = onNew,
                        singleLine = true,
                        label = { Text(stringResource(R.string.me_pw_new), fontSize = LinNasType.CAPTION.sp) },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    )
                    OutlinedTextField(
                        value = confirmPassword,
                        onValueChange = onConfirm,
                        singleLine = true,
                        label = { Text(stringResource(R.string.me_pw_confirm), fontSize = LinNasType.CAPTION.sp) },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    )
                    errorRes?.let {
                        Text(
                            stringResource(it),
                            fontSize = LinNasType.CAPTION.sp,
                            color = colors.danger,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    SubAction(
                        text = stringResource(
                            if (forced) R.string.settings_password_continue else R.string.me_pw_save,
                        ),
                        primary = true,
                        enabled = !busy,
                        onClick = onSubmit,
                    )
                    SubAction(
                        text = stringResource(if (forced) R.string.action_logout else R.string.me_pw_cancel),
                        enabled = !busy,
                        onClick = if (forced) onLogout else onDismiss,
                    )
                }
            }
        }
    }
}
