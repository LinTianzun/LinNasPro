package com.linnaspro.app.ui.vault
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import com.linnaspro.app.ui.loadThumb
import com.linnaspro.app.Haptics
import androidx.compose.ui.res.stringResource
import android.widget.ImageView
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import coil.load
import coil.request.CachePolicy
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.linCardBackground
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.FileFormat
import com.linnaspro.app.VaultRoot
import com.linnaspro.app.VaultActivity
import com.linnaspro.app.playAllInSeries
import com.linnaspro.app.beginSeriesAddContent
internal fun vaultPathLabel(path: String, libNames: Map<String, String>): String {
    val p = path.trim('/')
    val seg = if (p.contains('/')) p.substringAfterLast('/') else p
    if (seg.startsWith("lib:")) {
        val id = seg.removePrefix("lib:")
        return libNames[id] ?: id
    }
    return seg
}

@Composable
internal fun VaultBreadcrumb(
    path: String,
    libNames: Map<String, String>,
    onNavigate: (String) -> Unit,
    overview: Boolean = false,
    onOverview: () -> Unit = {},
    rootName: String = "",
) {
    val colors = LocalLinNasColors.current
    val segs = if (overview) emptyList() else path.trim('/').split('/').filter { it.isNotBlank() }
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        // 第一级恒为「保险箱」:总览时是当前层,库内时点击回到存储库总览。
        CrumbChip(stringResource(R.string.vault_title), overview) { onOverview() }
        if (!overview && segs.isEmpty()) {
            // 主根(默认保险箱)没有 `lib:<id>` 锚点,补一级显示名,维持「保险箱 › X」两级结构。
            CrumbChevron(colors.textDim)
            CrumbChip(rootName.ifBlank { stringResource(R.string.vault_default_root) }, true) {}
        } else {
            segs.forEachIndexed { i, name ->
                CrumbChevron(colors.textDim)
                val target = segs.take(i + 1).joinToString("/")
                // `lib:<id>` 段显示成库名,但点击仍导航到原始 `lib:<id>`(库根,不拆前缀)。
                CrumbChip(vaultPathLabel(name, libNames), i == segs.lastIndex) { onNavigate(target) }
            }
        }
    }
}

@Composable
internal fun CrumbChevron(tint: androidx.compose.ui.graphics.Color) {
    Icon(
        painterResource(R.drawable.ic_chevron), null,
        tint = tint.copy(alpha = 0.7f),
        modifier = Modifier.size(12.dp),
    )
}

/** 系列内的面包屑:系列名 › 子目录…;点某一段回到那层(空串 = 系列根)。 */
@Composable
internal fun SeriesCrumbRow(seriesName: String, drill: String, onPick: (String) -> Unit) {
    val colors = LocalLinNasColors.current
    val segs = drill.trim('/').split('/').filter { it.isNotBlank() }
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        CrumbChip(seriesName, false) { onPick("") }
        segs.forEachIndexed { i, name ->
            Icon(
                painterResource(R.drawable.ic_chevron), null,
                tint = colors.textDim.copy(alpha = 0.7f),
                modifier = Modifier.size(12.dp),
            )
            CrumbChip(name, i == segs.lastIndex) { onPick(segs.take(i + 1).joinToString("/")) }
        }
    }
}

@Composable
internal fun CrumbChip(label: String, current: Boolean, onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    val view = LocalView.current
    // 真正的面包屑胶囊:当前层用主色淡底 + 主色字,上层用中性淡底,点上层可跳。
    Text(
        text = label,
        color = if (current) colors.primary else colors.textDim,
        fontSize = LinNasType.CAPTION.sp,
        fontWeight = if (current) FontWeight.SemiBold else FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .widthIn(max = 200.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(
                if (current) colors.primary.copy(alpha = 0.14f)
                else colors.text.copy(alpha = 0.07f),
            )
            .clickable {
                if (!current) {
                    Haptics.tap(view)
                    onClick()
                }
            }
            .padding(horizontal = 9.dp, vertical = 4.dp),
    )
}

