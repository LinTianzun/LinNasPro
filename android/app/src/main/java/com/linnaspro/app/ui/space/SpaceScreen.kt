package com.linnaspro.app.ui.space

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Text
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType.Companion.Unspecified
import com.linnaspro.app.R
import com.linnaspro.app.SpaceActivity
import com.linnaspro.app.backToSpaceHome
import com.linnaspro.app.clearReply
import com.linnaspro.app.closeSearch
import com.linnaspro.app.exitSelect
import com.linnaspro.app.compose.LinNasRadius
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import kotlinx.coroutines.launch

/**
 * 返回手势逐层回退：聊天页里先退多选 / 搜索 / 引用，再退回会话首页；
 * 首页在收藏 / 归档 Tab 时先回会话 Tab；只有最外层才交给系统退出活动。
 */
private fun handleSpaceBack(a: SpaceActivity) {
    if (a.route == SpaceScreenRoute.CHAT) {
        when {
            a.selecting -> a.exitSelect()
            a.searchMode -> a.closeSearch()
            a.replyTarget != null -> a.clearReply()
            else -> a.backToSpaceHome()
        }
        return
    }
    if (a.homeTab != SpaceHomeTab.SESSIONS) a.homeTab = SpaceHomeTab.SESSIONS
}

@Composable
internal fun SpaceScreen(a: SpaceActivity) {
    val lin = LocalLinNasColors.current
    val inChat = a.route == SpaceScreenRoute.CHAT
    val tabBack = !inChat && a.homeTab != SpaceHomeTab.SESSIONS
    val backProgress = remember { Animatable(0f) }
    val springScope = rememberCoroutineScope()
    // 预测性返回:聊天页逐层退回(多选→搜索→引用→首页);首页的收藏 / 归档 Tab 也走跟手预览,
    // 拖动时页面跟手右移,松手未达阈值回弹,达阈值才回到会话 Tab(不再用不跟手的 BackHandler)。
    // 最外层的会话首页不拦截,交给系统退出活动;键盘弹起时系统会先收键盘,再轮到这里的返回回调。
    PredictiveBackHandler(enabled = inChat || tabBack) { progress ->
        try {
            progress.collect { event -> backProgress.snapTo(event.progress.coerceIn(0f, 1f)) }
            backProgress.snapTo(0f)
            if (inChat) {
                handleSpaceBack(a)
            } else if (a.homeTab != SpaceHomeTab.SESSIONS) {
                a.homeTab = SpaceHomeTab.SESSIONS
            }
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            // 手势取消：用页面级作用域把跟手的位移平滑弹回原位（onBack 协程此时已被取消）。
            springScope.launch { backProgress.animateTo(0f, tween(180)) }
            throw e
        }
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(lin.ink)
            .imePadding()
            .graphicsLayer {
                val p = backProgress.value
                if (p > 0f) {
                    translationX = size.width * 0.32f * p
                    alpha = 1f - 0.15f * p
                }
            },
    ) {
        AnimatedContent(
            targetState = a.route,
            transitionSpec = {
                val forward = targetState == SpaceScreenRoute.CHAT
                if (forward) {
                    (slideInHorizontally(tween(260)) { it } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(tween(260)) { -it / 5 } + fadeOut(tween(180)))
                } else {
                    (slideInHorizontally(tween(260)) { -it / 5 } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(tween(260)) { it } + fadeOut(tween(180)))
                }
            },
            label = "spaceRoute",
        ) { route ->
            when (route) {
                SpaceScreenRoute.HOME -> SpaceHomeScreen(a)
                SpaceScreenRoute.CHAT -> SpaceChatScreen(a)
            }
        }
    }
    if (a.filesOpen) {
        SpaceFilesSheet(a, onDismiss = { a.filesOpen = false })
    }
}

/** 共用输入框:surface 底 + outline 边,聚焦描边变主色;空值时叠 hint。 */
@Composable
internal fun SpaceTextField(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
    keyboardType: KeyboardType = Unspecified,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    imeAction: ImeAction = ImeAction.Default,
) {
    val lin = LocalLinNasColors.current
    var focused by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(LinNasRadius.SM.dp)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        maxLines = maxLines,
        textStyle = LinNasType.body.copy(color = lin.text),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            keyboardType = keyboardType,
            imeAction = imeAction,
        ),
        keyboardActions = keyboardActions,
        cursorBrush = SolidColor(lin.primary),
        decorationBox = { inner ->
            Box(
                Modifier
                    .background(lin.surface, shape)
                    .border(1.dp, if (focused) lin.primary else lin.outline, shape)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                inner()
                if (value.isEmpty()) {
                    Text(
                        hint,
                        style = LinNasType.body.copy(color = lin.textDim),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        modifier = modifier.onFocusChanged { focused = it.isFocused },
    )
}
