@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.linnaspro.app.ui.settings
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LinNasAccents

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.linCardShadow
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import androidx.annotation.StringRes
import androidx.compose.ui.res.stringResource

/** 设置首页里的一张分类卡片(点击进入二级页 1–4)。 */
internal data class SettingsCategory(
    val page: Int,
    val iconRes: Int,
    @StringRes val titleRes: Int,
    @StringRes val subtitleRes: Int,
)

/** 四个分类入口,顺序与文案保持与 1.8.68 的 XML 版一致。 */
internal val SETTINGS_CATEGORIES = listOf(
    SettingsCategory(1, R.drawable.ic_server, R.string.settings_cat_connection, R.string.settings_cat_connection_sub),
    SettingsCategory(2, R.drawable.ic_cloud, R.string.settings_cat_content, R.string.settings_cat_content_sub),
    SettingsCategory(3, R.drawable.ic_wrench, R.string.settings_cat_admin, R.string.settings_cat_admin_sub),
    SettingsCategory(4, R.drawable.ic_theme, R.string.settings_cat_appearance, R.string.settings_cat_appearance_sub),
)

/** 首页需要随登录状态/服务端版本刷新的两行文案。 */
@Stable
class SettingsHomeState {
    var appVersionLabel by mutableStateOf("LinNasPro App")
    var serverVersionLabel by mutableStateOf("")
}

/**
 * 设置首页「设置项」分类卡 + 「关于」卡片。
 *
 * Phase B③-1:从 `activity_main.xml` 的 `tvSettingsHome/cardSettingsHome/tvSecAbout/cardAbout`
 * 整段搬成 Compose,布局尺寸沿用原样式(56dp 行、42dp 圆形图标底、16dp 圆角卡片、1dp 描边)。
 */
@Composable
fun SettingsHomeScreen(
    state: SettingsHomeState,
    onCategory: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    Column(modifier = modifier.fillMaxWidth()) {
        SectionTitle(stringResource(R.string.settings_items), Modifier.padding(top = 20.dp, bottom = 10.dp))
        SettingsCard {
            SETTINGS_CATEGORIES.forEachIndexed { index, category ->
                if (index > 0) {
                    HorizontalDivider(
                        color = colors.outline,
                        thickness = 1.dp,
                        modifier = Modifier.padding(start = 72.dp),
                    )
                }
                CategoryRow(category, LinNasAccents.palette[index % LinNasAccents.palette.size]) { onCategory(category.page) }
            }
        }

        SectionTitle(stringResource(R.string.settings_about), Modifier.padding(top = 24.dp, bottom = 10.dp))
        SettingsCard {
            Column(Modifier.fillMaxWidth().padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconTile(R.drawable.ic_cloud)
                    Column(Modifier.padding(start = 14.dp)) {
                        Text(state.appVersionLabel, fontSize = LinNasType.BODY.sp, color = colors.text)
                        Text(
                            state.serverVersionLabel,
                            fontSize = LinNasType.CAPTION.sp,
                            color = colors.textDim,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                Text(
                    stringResource(R.string.settings_discover_hint),
                    fontSize = LinNasType.CAPTION.sp,
                    color = colors.textDim,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    val colors = LocalLinNasColors.current
    Text(text = text, fontSize = LinNasType.BODY.sp, color = colors.text, modifier = modifier)
}

@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    val colors = LocalLinNasColors.current
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .linCardShadow(shape)
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        androidx.compose.ui.graphics.lerp(colors.surfaceHigh, colors.surface, 0.46f),
                        androidx.compose.ui.graphics.lerp(colors.surface, colors.ink, 0.10f),
                    ),
                ),
            )
            .border(1.dp, colors.outline.copy(alpha = 0.55f), shape),
        content = content,
    )
}

@Composable
private fun CategoryRow(category: SettingsCategory, accent: Color, onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    val interaction = rememberPressSource()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .clip(RoundedCornerShape(11.dp))
            .linPressScale(interaction, pressedScale = 0.97f)
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                onClick = onClick,
            )
            .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(category.iconRes, accent)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(stringResource(category.titleRes), fontSize = LinNasType.BODY.sp, color = colors.text)
            Text(
                stringResource(category.subtitleRes),
                fontSize = LinNasType.CAPTION.sp,
                color = colors.textDim,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Icon(
            painter = painterResource(R.drawable.ic_chevron),
            contentDescription = stringResource(R.string.action_enter),
            tint = colors.textDim,
            modifier = Modifier.padding(start = 8.dp).size(18.dp),
        )
    }
}

@Composable
private fun IconTile(iconRes: Int, accent: Color? = null) {
    val colors = LocalLinNasColors.current
    val acc = accent ?: colors.primary
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(
                Brush.verticalGradient(
                    listOf(acc.copy(alpha = 0.20f), acc.copy(alpha = 0.10f)),
                ),
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = colors.primary,
            modifier = Modifier.fillMaxSize().padding(9.dp),
        )
    }
}
