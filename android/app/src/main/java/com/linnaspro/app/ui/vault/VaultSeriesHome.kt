package com.linnaspro.app.ui.vault

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.Haptics
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors

/**
 * 「我的系列」列表页的头部与保险箱总览入口行。
 * 与「我的合集」([com.linnaspro.app.FavColActivity]) 同一套口径:计数副标题 + 顶部 pill,
 * 入口行与文件页 [com.linnaspro.app.ui.files.FilesList] 的 ExtraRow 同一套圆角卡片行。
 * 只负责「怎么画」,数据与动作全部来自保险箱宿主逻辑。
 */

/** 列表页头部:系列计数副标题(对齐合集页 favcol_sub)+「新建系列」pill(对齐 favcol_new)+功能提示。 */
@Composable
internal fun VaultSeriesHomeHeader(
    count: Int,
    hint: String,
    onCreate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    Column(
        modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.vault_series_sub, count),
                color = colors.textDim,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // 与合集页同款:计数旁一枚「新建系列」pill。空态时由空态卡承担新建入口,避免重复。
            if (count > 0) {
                VaultSeriesPill(stringResource(R.string.vault_series_create), onCreate)
            }
        }
        if (hint.isNotBlank()) {
            Text(
                text = hint,
                color = colors.textDim,
                fontSize = LinNasType.CAPTION.sp,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

/**
 * 保险箱总览里存储库卡片下方的「我的系列」入口行:
 * 图标砖 + 标题 + 副标题 + 右侧 chevron,和文件页「我的收藏与合集 / 保险箱 / 文件分享 / 回收站」同一形态。
 */
@Composable
internal fun VaultSeriesEntryRow(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    val view = LocalView.current
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surface)
            .border(1.dp, colors.outline.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
            .clickable {
                Haptics.tap(view)
                onClick()
            }
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(30.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(colors.primary.copy(alpha = 0.13f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_list), null,
                tint = colors.primary, modifier = Modifier.size(16.dp),
            )
        }
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(
                text = stringResource(R.string.vault_series_title),
                color = colors.text,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.vault_series_entry_meta),
                color = colors.textDim,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 1.dp),
            )
        }
        Icon(
            painterResource(R.drawable.ic_chevron), null,
            tint = colors.textDim, modifier = Modifier.size(15.dp),
        )
    }
}
