package com.linnaspro.app.ui.security
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.ui.a11y.asButton
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors

/** 安全中心的聚合统计。 */
@Stable
class SecurityCenterState {
    var loading by mutableStateOf(true)
    var sessions by mutableIntStateOf(0)
    var devices by mutableIntStateOf(0)
    var onlineDevices by mutableIntStateOf(0)
    var unreadAlerts by mutableIntStateOf(0)
    var error by mutableStateOf<String?>(null)
}

/** 安全中心行。 */
private data class SecRow(
    val icon: Int,
    val title: String,
    val subtitle: String,
    val badge: Int,
    val onClick: () -> Unit,
)

/**
 * V6 第 12 屏「安全中心」:把分散在「会话 / 设备 / 告警 / 审计 / 用户」的入口聚合成一页,
 * 顶部给三个关键数字(活跃会话 / 在线设备 / 未读告警),下面按行进入各二级页。
 */
@Composable
fun SecurityCenterScreen(
    state: SecurityCenterState,
    subtitle: String,
    rows: List<Pair<Int, Int>>, // iconRes to titleRes (顺序由调用方决定)
    onBack: () -> Unit,
    onOpen: (Int) -> Unit,
) {
    val lin = LocalLinNasColors.current
    Column(Modifier.fillMaxSize().background(lin.ink)) {
        HeaderRow(onBack, subtitle)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(bottom = 28.dp),
        ) {
            Spacer(Modifier.height(6.dp))
            // 概览卡(三列统计)
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(lin.surface)
                    .border(1.dp, lin.outline, RoundedCornerShape(18.dp))
                    .padding(vertical = 14.dp),
            ) {
                StatCell(state.sessions.toString(), hintResOf(0), Modifier.weight(1f))
                Box(Modifier.width(1.dp).height(28.dp).background(lin.outline.copy(alpha = .5f)))
                StatCell(state.onlineDevices.toString() + "/" + state.devices, hintResOf(1), Modifier.weight(1f))
                Box(Modifier.width(1.dp).height(28.dp).background(lin.outline.copy(alpha = .5f)))
                StatCell(state.unreadAlerts.toString(), hintResOf(2), Modifier.weight(1f))
            }
            Spacer(Modifier.height(16.dp))
            Column(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(lin.surface)
                    .border(1.dp, lin.outline, RoundedCornerShape(18.dp)),
            ) {
                rows.forEachIndexed { idx, row ->
                    val (icon, titleRes) = row
                    SecurityRow(
                        icon = icon,
                        title = titleResOf(titleRes),
                        badge = badgeOf(titleRes, state),
                        onClick = { onOpen(idx) },
                    )
                    if (idx != rows.lastIndex) {
                        Box(Modifier.fillMaxWidth().padding(start = 56.dp).height(1.dp).background(lin.outline.copy(alpha = .45f)))
                    }
                }
            }
            state.error?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, fontSize = LinNasType.OVERLINE.sp, color = lin.danger, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun HeaderRow(onBack: () -> Unit, subtitle: String) {
    val lin = LocalLinNasColors.current
    Row(
        Modifier.fillMaxWidth().padding(start = 6.dp, end = 16.dp, top = 10.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onBack).asButton(),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_back),
                contentDescription = stringResource(R.string.action_back),
                tint = lin.textDim,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResTitle(),
                fontSize = LinNasType.TITLE.sp,
                fontWeight = FontWeight.Bold,
                color = lin.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(subtitle, fontSize = LinNasType.CAPTION.sp, color = lin.textDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun StatCell(value: String, hintRes: Int, modifier: Modifier) {
    val lin = LocalLinNasColors.current
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, fontSize = LinNasType.SUBTITLE.sp, fontWeight = FontWeight.Bold, color = lin.text)
        Spacer(Modifier.height(2.dp))
        Text(stringResOf(hintRes), fontSize = LinNasType.CAPTION.sp, color = lin.textDim)
    }
}

@Composable
private fun SecurityRow(icon: Int, title: String, badge: Int, onClick: () -> Unit) {
    val lin = LocalLinNasColors.current
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(lin.primary.copy(alpha = .12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), null, tint = lin.primary, modifier = Modifier.size(17.dp))
        }
        Spacer(Modifier.width(12.dp))
        Text(title, fontSize = LinNasType.BODY_SMALL.sp, color = lin.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (badge > 0) {
            Box(
                Modifier.clip(RoundedCornerShape(999.dp)).background(lin.danger)
                    .padding(horizontal = 8.dp, vertical = 1.dp),
            ) {
                Text(badge.toString(), fontSize = LinNasType.OVERLINE.sp, fontWeight = FontWeight.Bold, color = lin.onPrimary)
            }
            Spacer(Modifier.width(6.dp))
        }
        Icon(painterResource(R.drawable.ic_chevron), null, tint = lin.textDim.copy(alpha = .5f), modifier = Modifier.size(16.dp))
    }
}

/** 概览三项提示文案索引 → 资源 id。 */
private fun hintResOf(idx: Int): Int = when (idx) {
    0 -> R.string.security_stat_sessions
    1 -> R.string.security_stat_devices
    else -> R.string.security_stat_alerts
}

@Composable
private fun stringResOf(res: Int): String = androidx.compose.ui.res.stringResource(res)

@Composable
private fun stringResTitle(): String = androidx.compose.ui.res.stringResource(R.string.security_title)

@Composable
private fun titleResOf(res: Int): String = androidx.compose.ui.res.stringResource(res)

/** 行徽标:会话行显示数量、告警行显示未读数,其余为 0。 */
private fun badgeOf(titleRes: Int, state: SecurityCenterState): Int = when (titleRes) {
    R.string.security_row_sessions -> state.sessions
    R.string.security_row_alerts -> state.unreadAlerts
    else -> 0
}

/** 默认行顺序(图标,标题资源)。 */
fun securityRows(admin: Boolean): List<Pair<Int, Int>> = buildList {
    add(R.drawable.ic_history to R.string.security_row_sessions)
    add(R.drawable.ic_cloud to R.string.security_row_devices)
    add(R.drawable.ic_info to R.string.security_row_alerts)
    add(R.drawable.ic_file to R.string.security_row_audit)
    if (admin) add(R.drawable.ic_grid to R.string.security_row_users)
}
