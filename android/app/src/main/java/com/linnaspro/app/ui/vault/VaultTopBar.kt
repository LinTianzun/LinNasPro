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
@Composable
internal fun VaultTopBar(
    unlocked: Boolean,
    title: String,
    inSeries: Boolean,
    onBack: () -> Unit,
    onLock: () -> Unit,
    onFavorites: () -> Unit,
    onSeries: () -> Unit,
    onCreateFolder: () -> Unit,
    onChangePassword: () -> Unit,
    canSelectSeries: Boolean = false,
    seriesSelecting: Boolean = false,
    onToggleSeriesSelect: () -> Unit = {},
    onOpenScan: (Int) -> Unit = {},
) {
    val colors = LocalLinNasColors.current
    val view = LocalView.current
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 10.dp, top = 6.dp, end = 10.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderIcon(R.drawable.ic_back, stringResource(R.string.action_back), colors.text, onBack)
        Text(
            text = title,
            color = colors.text,
            fontSize = LinNasType.SUBTITLE.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(start = 4.dp),
        )
        if (unlocked && canSelectSeries) {
            Text(
                text = stringResource(if (seriesSelecting) R.string.vault_select_done else R.string.vault_select),
                color = if (seriesSelecting) colors.primary else colors.textDim,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = 88.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .clickable {
                        Haptics.tap(view)
                        onToggleSeriesSelect()
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        // 顶栏只留「锁定」和「更多」两个动作,其余收进溢出菜单,避免一排圆钮把标题挤成一条缝。
        if (unlocked) {
            HeaderIcon(R.drawable.ic_lock, stringResource(R.string.action_lock), colors.textDim, onLock)
            if (!inSeries) {
                // 弹层锚点必须是这颗图标自己的小 Box;挂在整行 Row 上会从屏幕左边缘弹出。
                Box {
                    HeaderIcon(R.drawable.ic_more, stringResource(R.string.vault_menu), colors.textDim) { menuOpen = true }
                    DropdownMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                    ) {
                        VaultMenuItem(R.drawable.ic_star, stringResource(R.string.vault_favorites_recent), colors.text) {
                            menuOpen = false
                        onFavorites()
                    }
                        VaultMenuItem(R.drawable.ic_list, stringResource(R.string.vault_series_title), colors.text) {
                            menuOpen = false
                        onSeries()
                    }
                        VaultMenuItem(R.drawable.ic_archive, stringResource(R.string.vault_scan_dupes), colors.text) {
                            menuOpen = false
                            onOpenScan(1)
                        }
                        VaultMenuItem(R.drawable.ic_sheet_check, stringResource(R.string.vault_scan_integrity), colors.text) {
                            menuOpen = false
                            onOpenScan(2)
                        }
                        VaultMenuItem(R.drawable.ic_folder, stringResource(R.string.vault_new_folder), colors.text) {
                            menuOpen = false
                        onCreateFolder()
                    }
                        VaultMenuItem(R.drawable.ic_gear, stringResource(R.string.vault_change_password), colors.text) {
                            menuOpen = false
                            onChangePassword()
                        }
                    }
                }
            }
        } else {
            HeaderIcon(R.drawable.ic_lock, stringResource(R.string.action_lock), colors.textDim, onLock)
        }
    }
}

@Composable
internal fun VaultMenuItem(icon: Int, label: String, textColor: Color, onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    DropdownMenuItem(
        text = { Text(label, color = textColor, fontSize = LinNasType.BODY_SMALL.sp) },
        leadingIcon = { Icon(painterResource(icon), null, tint = colors.textDim, modifier = Modifier.size(19.dp)) },
        onClick = onClick,
    )
}

@Composable
internal fun HeaderIcon(icon: Int, label: String, tint: Color, onClick: () -> Unit) {
    val colors = LocalLinNasColors.current
    val interaction = rememberPressSource()
    Box(
        Modifier
            .size(40.dp)
            .linPressScale(interaction)
            .clip(CircleShape)
            .clickableNoRipple(onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
    }
}

