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
fun HomeScreen(
    state: HomeUiState,
    onRefresh: () -> Unit,
    onQuick: (HomeQuick) -> Unit,
    onSearch: () -> Unit,
    onWatch: (HomeWatchRow) -> Unit,
) {
    val lin = LocalLinNasColors.current
    val scrollState = rememberScrollState()
    // P5:滚动后页面顶端出现一条淡淡的渐变(内容从页头下滑出来的层次感)
    val scrolled = scrollState.value > 8
    Column(
        Modifier.fillMaxSize().verticalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        androidx.compose.animation.AnimatedVisibility(visible = scrolled, enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .background(
                        androidx.compose.ui.graphics.Brush.verticalGradient(
                            listOf(lin.surfaceHigh.copy(alpha = 0.85f), Color.Transparent),
                        ),
                    ),
            )
        }
        HeroCard(state, onRefresh, onSearch)
        Spacer(Modifier.height(14.dp))
        QuickGrid(onQuick)

        HomeSection(
            stringResource(R.string.home_section_transfers),
            stringResource(R.string.home_view_all),
        ) { onQuick(HomeQuick.Transfers) }
        HomeCard { TasksBody(state) }

        HomeSection(
            stringResource(R.string.home_section_backups),
            stringResource(R.string.home_manage),
        ) { onQuick(HomeQuick.Backup) }
        HomeCard { BackupRows(state) }

        HomeSection(
            stringResource(R.string.home_section_watch),
            stringResource(R.string.home_view_all),
        ) { onQuick(HomeQuick.Media) }
        HomeCard { WatchRows(state, onWatch) }

        HomeSection(
            stringResource(R.string.home_section_recent),
            stringResource(R.string.home_view_all),
        ) { onQuick(HomeQuick.Files) }
        HomeCard { RecentRows(state) }
        Spacer(Modifier.height(28.dp))
    }
}
