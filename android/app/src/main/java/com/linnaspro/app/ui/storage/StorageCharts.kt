package com.linnaspro.app.ui.storage

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.FileFormat
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasAccents
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class TrendPointData(val t: Long, val bytes: Long)
internal data class TrendSeriesData(val name: String, val color: Color, val points: List<TrendPointData>)

/** 解析趋势接口:优先按存储库拆分多序列;没有 libs 时退回总量单序列。 */
internal fun parseTrendSeries(trend: JSONObject?, palette: List<Color>): List<TrendSeriesData> {
    if (trend == null) return emptyList()
    fun pointsOf(obj: JSONObject?): List<TrendPointData> {
        val arr = obj?.optJSONArray("points") ?: return emptyList()
        val out = ArrayList<TrendPointData>(arr.length())
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            out.add(TrendPointData(p.optLong("t"), p.optLong("bytes").coerceAtLeast(0L)))
        }
        return out.sortedBy { it.t }
    }
    val libs = trend.optJSONArray("libs")
    val series = ArrayList<TrendSeriesData>()
    if (libs != null) {
        for (i in 0 until libs.length()) {
            val l = libs.optJSONObject(i) ?: continue
            val pts = pointsOf(l)
            if (pts.isEmpty()) continue
            series.add(
                TrendSeriesData(
                    l.optString("name").ifBlank { l.optString("id") },
                    palette[i % palette.size],
                    pts,
                ),
            )
        }
    }
    if (series.isNotEmpty()) return series
    val total = pointsOf(trend.optJSONObject("total"))
    return if (total.isEmpty()) emptyList() else listOf(TrendSeriesData("", palette.first(), total))
}

private fun downsample(points: List<TrendPointData>, max: Int = 120): List<TrendPointData> {
    if (points.size <= max) return points
    val step = (points.size + max - 1) / max
    val out = ArrayList<TrendPointData>()
    var i = 0
    while (i < points.size) {
        out.add(points[i])
        i += step
    }
    val last = points.last()
    if (out.last() != last) out.add(last)
    return out
}

private fun smoothPath(pts: List<Offset>): Path {
    val path = Path()
    if (pts.isEmpty()) return path
    path.moveTo(pts[0].x, pts[0].y)
    if (pts.size == 1) return path
    val k = 0.18f
    for (i in 0 until pts.size - 1) {
        val p0 = if (i > 0) pts[i - 1] else pts[i]
        val p1 = pts[i]
        val p2 = pts[i + 1]
        val p3 = if (i + 2 < pts.size) pts[i + 2] else p2
        path.cubicTo(
            p1.x + (p2.x - p0.x) * k,
            p1.y + (p2.y - p0.y) * k,
            p2.x - (p3.x - p1.x) * k,
            p2.y - (p3.y - p1.y) * k,
            p2.x,
            p2.y,
        )
    }
    return path
}

/** 自适应宽度的多序列平滑面积图(纵轴刻度 + 网格 + 渐变面积 + 末端光点 + 时间范围)。 */
@Composable
internal fun TrendChartBody(series: List<TrendSeriesData>) {
    val colors = LocalLinNasColors.current
    val all = series.flatMap { it.points }
    if (all.isEmpty()) return
    val rawMax = all.maxOf { it.bytes }.coerceAtLeast(1L)
    val rawMin = all.minOf { it.bytes }
    val padV = if (rawMax == rawMin) {
        (rawMax.toDouble() * 0.08).toLong().coerceAtLeast(1L)
    } else {
        ((rawMax - rawMin).toDouble() * 0.14).toLong().coerceAtLeast(1L)
    }
    val hi = (rawMax + padV).toDouble()
    val lo = (rawMin - padV).coerceAtLeast(0L).toDouble()
    val mid = ((hi + lo) / 2).toLong()
    val tMin = all.minOf { it.t }
    val tMax = all.maxOf { it.t }
    val fmtDay = SimpleDateFormat("MM-dd", Locale.getDefault())

    Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.Top) {
        Column(
            Modifier.width(50.dp).height(148.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.End,
        ) {
            Text(FileFormat.size(hi.toLong()), fontSize = LinNasType.OVERLINE.sp, color = colors.textDim)
            Text(FileFormat.size(mid), fontSize = LinNasType.OVERLINE.sp, color = colors.textDim)
            Text(FileFormat.size(lo.toLong()), fontSize = LinNasType.OVERLINE.sp, color = colors.textDim)
        }
        Spacer(Modifier.width(8.dp))
        Canvas(Modifier.weight(1f).height(148.dp)) {
            val top = 6.dp.toPx()
            val bottom = size.height - 4.dp.toPx()
            val left = 4.dp.toPx()
            val right = size.width - 6.dp.toPx()
            val plotH = (bottom - top).coerceAtLeast(1f)
            val plotW = (right - left).coerceAtLeast(1f)
            // 横向网格(虚线,底线实线)
            val dash = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx()), 0f)
            for (g in 0..3) {
                val y = top + plotH * g / 3f
                drawLine(
                    color = colors.text.copy(alpha = if (g == 3) 0.14f else 0.07f),
                    start = Offset(left, y),
                    end = Offset(right, y),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = if (g == 3) null else dash,
                )
            }
            fun xOf(t: Long): Float =
                if (tMax == tMin) (left + right) / 2f else left + (t - tMin).toFloat() / (tMax - tMin).toFloat() * plotW
            fun yOf(v: Long): Float {
                val ratio = ((v - lo) / (hi - lo)).coerceIn(0.0, 1.0).toFloat()
                return bottom - ratio * plotH
            }
            val multi = series.size > 1
            series.forEach { s ->
                val pts = downsample(s.points).map { Offset(xOf(it.t), yOf(it.bytes)) }
                if (pts.isEmpty()) return@forEach
                val line = smoothPath(pts)
                if (pts.size > 1) {
                    val area = Path().apply {
                        addPath(line)
                        lineTo(pts.last().x, bottom)
                        lineTo(pts.first().x, bottom)
                        close()
                    }
                    drawPath(
                        path = area,
                        brush = Brush.verticalGradient(
                            colors = listOf(s.color.copy(alpha = if (multi) 0.16f else 0.28f), Color.Transparent),
                            startY = top,
                            endY = bottom,
                        ),
                    )
                }
                drawPath(
                    path = line,
                    color = s.color,
                    style = Stroke(
                        width = 2.4.dp.toPx(),
                        cap = StrokeCap.Round,
                        join = StrokeJoin.Round,
                    ),
                )
                val last = pts.last()
                drawCircle(s.color.copy(alpha = 0.18f), radius = 7.dp.toPx(), center = last)
                drawCircle(s.color, radius = 3.4.dp.toPx(), center = last)
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(start = 58.dp, top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(fmtDay.format(Date(tMin * 1000)), fontSize = LinNasType.OVERLINE.sp, color = colors.textDim)
        Text(fmtDay.format(Date(tMax * 1000)), fontSize = LinNasType.OVERLINE.sp, color = colors.textDim)
    }
}

/** 多存储库图例(最多前 3 个 + 其余数量角标)。 */
@Composable
internal fun TrendLegend(series: List<TrendSeriesData>) {
    val colors = LocalLinNasColors.current
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        series.take(3).forEach { s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(RoundedCornerShape(999.dp)).background(s.color))
                Spacer(Modifier.width(5.dp))
                Text(
                    s.name,
                    fontSize = LinNasType.OVERLINE.sp,
                    color = colors.textDim,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (series.size > 3) {
            Text("+${series.size - 3}", fontSize = LinNasType.OVERLINE.sp, color = colors.textDim)
        }
    }
}

private data class KindRowData(val key: String, val name: String, val bytes: Long, val pct: Int, val tint: Color, val icon: Int)

/** 按类型构成:顶部多色堆叠比例条 + 每类独立配色的进度行。 */
@Composable
internal fun KindBreakdownBody(kinds: JSONObject?) {
    val colors = LocalLinNasColors.current
    val items = kinds?.optJSONArray("items") ?: return
    if (items.length() == 0) return
    val totalBytes = kinds.optLong("totalBytes")
    val rows = ArrayList<KindRowData>()
    for (i in 0 until items.length()) {
        val item = items.optJSONObject(i) ?: continue
        val key = item.optString("key")
        val bytes = item.optLong("bytes").coerceAtLeast(0L)
        val tint = when (key) {
            "video" -> colors.primary
            "image" -> LinNasAccents.green
            "audio" -> LinNasAccents.lilac
            "doc" -> LinNasAccents.teal
            "archive" -> LinNasAccents.amber
            else -> LinNasAccents.blue
        }
        val icon = when (key) {
            "video" -> R.drawable.ic_video
            "image" -> R.drawable.ic_image
            "audio" -> R.drawable.ic_music
            else -> R.drawable.ic_file
        }
        val pct = if (totalBytes > 0) (bytes * 100.0 / totalBytes).toInt().coerceIn(0, 100) else 0
        rows.add(KindRowData(key, item.optString("name").ifBlank { key }, bytes, pct, tint, icon))
    }
    if (rows.isEmpty()) return
    // 堆叠比例条:不同组成使用不同颜色,直观看出各自占比
    Row(
        Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(999.dp)),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        rows.forEach { r ->
            if (r.bytes > 0) {
                Box(
                    Modifier
                        .weight(r.bytes.toFloat().coerceAtLeast(1f))
                        .fillMaxHeight()
                        .background(r.tint),
                )
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    rows.forEachIndexed { index, r ->
        if (index > 0) Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(r.tint.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(r.icon), contentDescription = null, tint = r.tint, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        r.name,
                        fontSize = LinNasType.BODY_SMALL.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.text,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.storage_kind_value, FileFormat.size(r.bytes), r.pct),
                        fontSize = LinNasType.CAPTION.sp,
                        color = colors.textDim,
                    )
                }
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp))
                        .background(colors.text.copy(alpha = 0.08f)),
                ) {
                    Box(
                        Modifier.fillMaxWidth(r.pct / 100f).fillMaxHeight()
                            .clip(RoundedCornerShape(999.dp)).background(r.tint),
                    )
                }
            }
        }
    }
}