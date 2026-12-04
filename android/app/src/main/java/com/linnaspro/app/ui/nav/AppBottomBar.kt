package com.linnaspro.app.ui.nav

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.domain.Tab

/**
 * 底部导航 —— 设计稿 v6 的「悬浮胶囊」:5 项、选中项为 12% 主色胶囊 + 主色图标/文字。
 *
 * 与旧 BottomNavigationView 的差别:
 * - 悬浮:左右 12dp、上下留白,圆角 22dp、1dp 描边 + 轻微阴影(Compose 侧不画阴影,靠描边分层);
 * - 选中态:胶囊底 + 主色,未选中为 textDim;
 * - 高度下限 62dp(大字号可撑高),图标 21dp / 文字 10sp,与设计稿 figma 值一致。
 */
/** 测试用标签:断言底栏高度有上限(防止再次被撑满屏幕)。 */
const val bottomBarTag = "app_bottom_bar"

@Composable
fun AppBottomBar(current: Tab, onSelect: (Tab) -> Unit) {
    val lin = LocalLinNasColors.current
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
                .heightIn(min = 62.dp, max = 84.dp)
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
                // 选中胶囊与图标色做 180ms 过渡,切换更顺
                val bg by animateColorAsState(
                    if (on) lin.primary.copy(alpha = .12f) else Color.Transparent,
                    label = "navBg",
                )
                val tint by animateColorAsState(if (on) lin.primary else lin.textDim, label = "navTint")
                Column(
                    Modifier.weight(1f)
                        .clip(RoundedCornerShape(18.dp))
                        .background(bg)
                        .clickable { onSelect(tab) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(
                        painterResource(item.second), null,
                        tint = tint,
                        modifier = Modifier.size(21.dp),
                    )
                    Text(
                        stringResource(item.third),
                        color = tint,
                        fontSize = 11.sp,
                        lineHeight = 11.sp,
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
