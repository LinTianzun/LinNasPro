package com.linnaspro.app.ui.share

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.ShareDaily
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.LinNasType
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * 分享访问统计的每日趋势图(近 N 天「访问 / 下载」分组柱状图 + 汇总)。
 * 与 Web 端 ShareDailyChart 同口径:访问用主色,下载用成功色;数据来自
 * GET /api/shares/access 的 daily(缺 daily 时显示空态,不崩溃)。
 */
@Composable
fun ShareDailyChart(
    daily: List<ShareDaily>,
    loading: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val lin = LocalLinNasColors.current
    if (loading) {
        Box(
            modifier.fillMaxWidth().height(96.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(R.string.share_stat_day_loading), fontSize = LinNasType.CAPTION.sp, color = lin.textDim)
        }
        return
    }
    if (daily.isEmpty()) {
        Text(
            stringResource(R.string.share_stat_day_empty),
            fontSize = LinNasType.CAPTION.sp,
            color = lin.textDim,
            modifier = modifier.fillMaxWidth(),
        )
        return
    }
    var totalV = 0L
    var totalD = 0L
    var maxVal = 1L
    var peak: ShareDaily? = null
    for (d in daily) {
        totalV += d.visits
        totalD += d.downloads
        maxVal = max(maxVal, max(d.visits, d.downloads))
        if (peak == null || d.visits + d.downloads > peak.visits + peak.downloads) peak = d
    }
    val niceMax = max(1L, ceil(maxVal.toDouble()).toLong())
    val showPeak = peak != null && (peak.visits + peak.downloads) > 0
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.share_stat_visits_downloads_fmt, totalV, totalD),
                    fontSize = LinNasType.CAPTION.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = lin.text,
                )
                if (showPeak && peak != null) {
                    Text(
                        stringResource(R.string.share_stat_peak_fmt, peak.date.takeLast(5), peak.visits + peak.downloads),
                        fontSize = LinNasType.CAPTION.sp,
                        color = lin.textDim,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LegendDot(lin.primary, stringResource(R.string.share_stat_visits_short))
                LegendDot(lin.success, stringResource(R.string.share_stat_downloads_short))
            }
        }
        Canvas(Modifier.fillMaxWidth().height(120.dp)) {
            val padL = 4.dp.toPx()
            val padB = 4.dp.toPx()
            val plotH = size.height - padB
            val slot = (size.width - padL * 2) / max(1, daily.size)
            val barW = min(slot * 0.28f, 9.dp.toPx())
            // 三条网格线(0 / 50% / 100%)
            for (i in 0..2) {
                val y = plotH * (1f - i / 2f)
                drawLine(
                    color = lin.outline.copy(alpha = 0.45f),
                    start = Offset(padL, y),
                    end = Offset(size.width - padL, y),
                    strokeWidth = 1.dp.toPx(),
                )
            }
            daily.forEachIndexed { i, d ->
                val cx = padL + slot * i + slot / 2f
                val vh = (d.visits.toFloat() / niceMax.toFloat()) * plotH
                val dh = (d.downloads.toFloat() / niceMax.toFloat()) * plotH
                val r = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                if (vh > 0f) {
                    drawRoundRect(
                        color = lin.primary,
                        topLeft = Offset(cx - barW - 1.dp.toPx(), plotH - vh),
                        size = Size(barW, vh),
                        cornerRadius = r,
                    )
                }
                if (dh > 0f) {
                    drawRoundRect(
                        color = lin.success,
                        topLeft = Offset(cx + 1.dp.toPx(), plotH - dh),
                        size = Size(barW, dh),
                        cornerRadius = r,
                    )
                }
                // 零值也画一条基线短横,便于看出「这一天有统计但为 0」
                if (vh <= 0f && dh <= 0f) {
                    drawLine(
                        color = lin.outline.copy(alpha = 0.7f),
                        start = Offset(cx - barW, plotH),
                        end = Offset(cx + barW, plotH),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val first = daily.first().date.takeLast(5)
            val mid = daily[daily.size / 2].date.takeLast(5)
            val last = daily.last().date.takeLast(5)
            Text(first, fontSize = LinNasType.CAPTION.sp, color = lin.textDim)
            if (daily.size > 2) Text(mid, fontSize = LinNasType.CAPTION.sp, color = lin.textDim)
            Text(last, fontSize = LinNasType.CAPTION.sp, color = lin.textDim)
        }
    }
}

@Composable
private fun LegendDot(color: androidx.compose.ui.graphics.Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(8.dp).background(color, androidx.compose.foundation.shape.CircleShape))
        Text(label, fontSize = LinNasType.CAPTION.sp, color = LocalLinNasColors.current.textDim)
    }
}