package com.linnaspro.app.ui.home
import com.linnaspro.app.compose.LinNasType
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.linnaspro.app.compose.linCardBackground
import com.linnaspro.app.ui.common.animatedFloat
import com.linnaspro.app.compose.linCardShadow
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.compose.linCardTopHighlight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.LinNasScrim
@Composable
internal fun HomeSection(title: String, action: String? = null, onAction: (() -> Unit)? = null) {
    val lin = LocalLinNasColors.current
    Row(
        Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, color = lin.text, fontSize = LinNasType.BODY_SMALL.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (action != null) {
            Text(
                action, color = lin.primary, fontSize = LinNasType.OVERLINE.sp,
                modifier = Modifier.clickable(enabled = onAction != null) { onAction?.invoke() }.padding(4.dp),
            )
        }
    }
}

@Composable
internal fun HomeCard(content: @Composable () -> Unit) {
    val lin = LocalLinNasColors.current
    val shape = RoundedCornerShape(18.dp)
    Column(
        Modifier.fillMaxWidth()
            .linCardShadow(shape)
            .clip(shape)
            .background(linCardBackground())
            .border(1.dp, lin.outline.copy(alpha = .50f), shape),
        content = {
            Box(linCardTopHighlight())
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) { content() }
        },
    )
}

/** 32dp 圆角图标砖:浅色底 + 同色图标(设计稿的行首元素)。 */
@Composable
internal fun IconTile(icon: Int, tint: Color, size: Int = 32, iconSize: Int = 17) {
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape((size * 0.32f).dp))
            .background(tint.copy(alpha = .15f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, tint = tint, modifier = Modifier.size(iconSize.dp))
    }
}

/** 4dp 进度条(track + 彩色填充),设计稿里的统一规格。 */
@Composable
internal fun ThinBar(fraction: Float, color: Color, height: Int = 4) {
    val lin = LocalLinNasColors.current
    Box(
        Modifier.fillMaxWidth().height(height.dp).clip(RoundedCornerShape(height.dp / 2))
            .background(lin.text.copy(alpha = .09f)),
    ) {
        Box(
            Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(height.dp)
                .clip(RoundedCornerShape(height.dp / 2))
                .background(color),
        )
    }
}

@Composable
internal fun StatCell(value: String, label: String, modifier: Modifier = Modifier) {
    val lin = LocalLinNasColors.current
    // v5 原型:统计三列居中,数字 15.5sp、标签 10sp(74% 透明)
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            value, color = Color.White, fontSize = LinNasType.SUBTITLE.sp, fontWeight = FontWeight.ExtraBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            letterSpacing = (-.2).sp,
        )
        Text(
            label, color = Color.White.copy(alpha = .72f), fontSize = LinNasType.OVERLINE.sp,
            modifier = Modifier.padding(top = 3.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}
