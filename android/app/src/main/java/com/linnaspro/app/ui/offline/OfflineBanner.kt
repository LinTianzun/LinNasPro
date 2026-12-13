package com.linnaspro.app.ui.offline

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasAccents
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.AgeUnit
import com.linnaspro.app.ui.OfflineState
import com.linnaspro.app.ui.bannerTextRes
import com.linnaspro.app.ui.cacheAge
import com.linnaspro.app.ui.cacheAgeTextRes

/**
 * 全局离线横幅:断网/不稳定时显示在文件页顶部;恢复后自动消失。
 * 文案全部来自 strings_offline.xml(中英),离线且展示缓存时带「数据来自 N 分钟前」。
 */
@Composable
fun OfflineBanner(modifier: Modifier = Modifier) {
    val state by NetworkStatus.state.collectAsState()
    if (state == OfflineState.ONLINE) return

    val colors = LocalLinNasColors.current
    val tint = LinNasAccents.amber
    val message = when (state) {
        OfflineState.OFFLINE -> {
            val cachedAt = NetworkStatus.cacheAt
            if (cachedAt > 0L) {
                val age = cacheAge(cachedAt)
                val ageText = if (age.unit == AgeUnit.JUST_NOW) {
                    stringResource(R.string.offline_just_now)
                } else {
                    stringResource(cacheAgeTextRes(age), age.count)
                }
                stringResource(R.string.offline_banner_offline_cached, ageText)
            } else {
                stringResource(bannerTextRes(state))
            }
        }
        OfflineState.DEGRADED -> stringResource(bannerTextRes(state))
        OfflineState.ONLINE -> ""
    }

    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(tint.copy(alpha = 0.16f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(tint),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = message,
            color = colors.text,
            fontSize = LinNasType.CAPTION.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
