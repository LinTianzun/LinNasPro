package com.linnaspro.app.ui.login

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors

/** 登录页的 Compose 状态。 */
@Stable
class LoginUiState {
    var username by mutableStateOf("")
    var password by mutableStateOf("")
    var serverLabel by mutableStateOf("")
    var autoLogin by mutableStateOf(false)
    var bioVisible by mutableStateOf(false)
    var bioText by mutableStateOf("")
    var bioHintVisible by mutableStateOf(false)
    var bioEnabled by mutableStateOf(true)
    var loginEnabled by mutableStateOf(true)
    var error by mutableStateOf("")
    var focusUsername by mutableStateOf(false)
    var autoBioPrompt by mutableStateOf(false)
}

/**
 * 多用户登录页（Compose 版）。
 *
 * 账户密码登录、指纹/面容入口、切换服务器都保持原行为；
 * 弹层（切换服务器 / 扫描结果）仍由宿主 Activity 的 [com.linnaspro.app.ui.sheet.SheetHost] 承载。
 */
@Composable
fun LoginScreen(
    state: LoginUiState,
    onLogin: () -> Unit,
    onSkip: () -> Unit,
    onSwitchServer: () -> Unit,
    onBio: () -> Unit,
) {
    val c = LocalLinNasColors.current
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(state.focusUsername) {
        if (state.focusUsername) {
            state.focusUsername = false
            runCatching { focusRequester.requestFocus() }
        }
    }
    LaunchedEffect(state.autoBioPrompt) {
        if (state.autoBioPrompt) {
            state.autoBioPrompt = false
            onBio()
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .imePadding()
            .background(c.ink)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(72.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(c.primary.copy(alpha = 0.15f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_login_logo),
                contentDescription = stringResource(R.string.login_logo_desc),
                tint = c.primary,
                modifier = Modifier.size(40.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        Text("LinNasPro", fontSize = LinNasType.HEADLINE.sp, fontWeight = FontWeight.Bold, color = c.text)
        Spacer(Modifier.height(4.dp))
        Text(stringResource(R.string.login_subtitle), fontSize = LinNasType.CAPTION.sp, color = c.textDim)

        Spacer(Modifier.height(20.dp))
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(c.surface)
                .border(1.dp, c.outline.copy(alpha = 0.45f), RoundedCornerShape(20.dp))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(R.drawable.ic_server),
                    contentDescription = null,
                    tint = c.textDim,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.label_server), fontSize = LinNasType.OVERLINE.sp, color = c.textDim)
                    Text(state.serverLabel, fontSize = LinNasType.BODY_SMALL.sp, color = c.text)
                }
                Text(
                    stringResource(R.string.login_switch_server),
                    fontSize = LinNasType.BODY_SMALL.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.primary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onSwitchServer() }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }

            if (state.bioVisible) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(c.primary.copy(alpha = 0.12f))
                        .clickable(enabled = state.bioEnabled) { onBio() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        state.bioText,
                        fontSize = LinNasType.BODY_SMALL.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = c.primary,
                    )
                }
                if (state.bioHintVisible) {
                    Text(stringResource(R.string.login_fingerprint_hint), fontSize = LinNasType.CAPTION.sp, color = c.textDim)
                }
                Text(stringResource(R.string.login_or_password), fontSize = LinNasType.CAPTION.sp, color = c.textDim)
            }

            LoginField(
                value = state.username,
                onValueChange = { state.username = it },
                placeholder = stringResource(R.string.login_username),
                modifier = Modifier.focusRequester(focusRequester),
            )
            LoginField(
                value = state.password,
                onValueChange = { state.password = it },
                placeholder = stringResource(R.string.label_password),
                password = true,
            )

            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = state.autoLogin, onCheckedChange = { state.autoLogin = it })
                Text(stringResource(R.string.login_auto_login), fontSize = LinNasType.BODY_SMALL.sp, color = c.text)
            }

            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (state.loginEnabled) c.primary else c.primary.copy(alpha = 0.5f))
                    .clickable(enabled = state.loginEnabled) { onLogin() },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.action_login),
                    fontSize = LinNasType.BODY_SMALL.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = c.onPrimary,
                )
            }

            if (state.error.isNotBlank()) {
                Text(state.error, fontSize = LinNasType.CAPTION.sp, color = c.danger)
            }

            Box(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { onSkip() },
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(R.string.login_skip), fontSize = LinNasType.BODY_SMALL.sp, color = c.textDim)
            }
        }
    }
}

@Composable
private fun LoginField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    password: Boolean = false,
) {
    val c = LocalLinNasColors.current
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(c.surfaceHigh.copy(alpha = 0.7f))
            .border(1.dp, c.outline.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(fontSize = LinNasType.BODY_SMALL.sp, color = c.text),
            cursorBrush = SolidColor(c.primary),
            visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
            keyboardOptions = if (password) {
                KeyboardOptions(keyboardType = KeyboardType.Password)
            } else {
                KeyboardOptions.Default
            },
            modifier = Modifier.weight(1f).padding(vertical = 12.dp),
            decorationBox = { inner ->
                if (value.isEmpty()) {
                    Text(placeholder, fontSize = LinNasType.BODY_SMALL.sp, color = c.textDim.copy(alpha = 0.6f))
                }
                inner()
            },
        )
    }
}
