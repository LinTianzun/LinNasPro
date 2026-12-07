package com.linnaspro.app.ui.nav

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.Haptics
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.domain.Tab
import com.linnaspro.app.compose.LinNasType

/**
 * 底部导航 —— 设计稿 v6 的「悬浮胶囊」:5 项、选中项为 12% 主色胶囊 + 主色图标/文字。
 *
 * 与旧 BottomNavigationView 的差别:
 * - 悬浮:左右 12dp、上下留白,圆角 22dp、1dp 描边 + 轻微阴影(Compose 侧不画阴影,靠描边分层);
 * - 选中态:胶囊底 + 主色,未选中为 textDim;
 * - 高度下限 62dp(大字号可撑高),图标 21dp / 文字 10sp,与设计稿 figma 值一致。
 *
 * 1.9.71 动效:
 * - 选中胶囊用 spring(阻尼比 0.7)过渡,不再线性 180ms;
 * - 选中图标 scale 1 → 1.12 回弹,给点按一个「按下去有反馈」的手感;
 * - 点击触发 [Haptics.tabSwitch](系统轻触反馈),并可注入 [onTabClick] 做额外处理。
 */
/** 测试用标签:断言底栏高度有上限(防止再次被撑满屏幕)。 */
const val bottomBarTag = "app_bottom_bar"

@Composable
fun AppBottomBar(
    current: Tab,
    onSelect: (Tab) -> Unit,
    onTabClick: ((Tab) -> Unit)? = null,
) {
    val lin = LocalLinNasColors.current
    val root = LocalView.current
    val items = listOf(
        Triple(Tab.Home, R.drawable.ic_home, R.string.tab_home),
        Triple(Tab.Files, R.drawable.ic_folder, R.string.tab_files),
        Triple(Tab.Media, R.drawable.ic_play, R.string.tab_media),
        Triple(Tab.Transfers, R.drawable.ic_transfer, R.string.tab_transfers),
        Triple(Tab.Me, R.drawable.ic_user, R.string.tab_me),
    )
    val shape = RoundedCornerShape(22.dp)
    Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(
            Modifier.fillMaxWidth()
                .testTag(bottomBarTag)
                // 最小高度而非固定高度:大字号下双行标签不再被裁掉;
                // 上限 84dp 防止子项 fillMaxHeight 把整条栏撑到屏幕高度(1.9.62 热点修复)。
                .heightIn(min = 68.dp, max = 92.dp)
                .clip(shape)
                .background(lin.surface.copy(alpha = .94f))
                .border(1.dp, lin.outline.copy(alpha = .7f), shape)
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            items.forEach { item ->
                val tab = item.first
                val on = tab == current
                // 胶囊底 spring 过渡:阻尼 0.7 略带回弹,比线性更「有生命感」。
                val bg by animateColorAsState(
                    if (on) lin.primary.copy(alpha = .12f) else Color.Transparent,
                    animationSpec = spring(dampingRatio = 0.7f, stiffness = 900f),
                    label = "navBg",
                )
                val tint by animateColorAsState(
                    if (on) lin.primary else lin.textDim,
                    animationSpec = spring(dampingRatio = 0.8f, stiffness = 900f),
                    label = "navTint",
                )
                // 选中图标轻微放大 + 回弹;未选中回到 1f。
                val iconScale by animateFloatAsState(
                    targetValue = if (on) 1.12f else 1f,
                    animationSpec = spring(dampingRatio = 0.45f, stiffness = 700f),
                    label = "navIconScale",
                )
                val interaction = remember { MutableInteractionSource() }
                Column(
                    Modifier.weight(1f)
                        // 选中胶囊/按压反馈的高度:之前只有图标+文字的自适应高度(约 35dp),
                        // 在 62dp 的栏里显得又矮又小(用户反馈「按压样式高度还是低了」)。
                        .heightIn(min = 52.dp, max = 72.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(bg)
                        .selectable(
                            selected = on,
                            interactionSource = interaction,
                            indication = null,
                            role = Role.Tab,
                            onClick = {
                                if (!on) {
                                    Haptics.tabSwitch(root)
                                    onTabClick?.invoke(tab)
                                }
                                onSelect(tab)
                            },
                        ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        painterResource(item.second), null,
                        tint = tint,
                        modifier = Modifier.size(22.dp).scale(iconScale),
                    )
                    Text(
                        stringResource(item.third),
                        color = tint,
                        fontSize = LinNasType.CAPTION.sp,
                        lineHeight = 12.sp,
                        fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                        maxLines = 2,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 3.dp),
                    )
                }
            }
        }
    }
}
