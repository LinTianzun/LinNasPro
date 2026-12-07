package com.linnaspro.app.ui.image
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors

/** EXIF / 位置信息卡的数据(v6 图片查看器)。 */
@Stable
class ImageActionsState {
    var shotText by mutableStateOf("—")
    var dimText by mutableStateOf("—")
    var sizeText by mutableStateOf("—")
    var positionText by mutableStateOf("—")
    var cameraText by mutableStateOf("—")
    var libraryText by mutableStateOf("—")
    var favorite by mutableStateOf(false)
}

/**
 * v6 图片查看器底部信息卡:拍摄时间/尺寸、大小/位置、相机/所在库 六宫格,
 * 下方「设为收藏 / 分享链接」两个按钮,末行说明 EXIF 来源。
 */
@Composable
fun ImageActionsCard(
    state: ImageActionsState,
    onFav: () -> Unit,
    onShare: () -> Unit,
) {
    val c = LocalLinNasColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(c.surface.copy(alpha = 0.94f))
            .border(1.dp, c.outline.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        KvRow(
            labelRes = R.string.exif_shot, value = state.shotText,
            labelRes2 = R.string.exif_size, value2 = state.dimText,
        )
        KvRow(
            labelRes = R.string.exif_bytes, value = state.sizeText,
            labelRes2 = R.string.image_label_position, value2 = state.positionText,
        )
        KvRow(
            labelRes = R.string.exif_camera, value = state.cameraText,
            labelRes2 = R.string.image_label_library, value2 = state.libraryText,
        )
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(c.primary)
                    .clickable { onFav() },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(
                        if (state.favorite) R.string.image_fav_done else R.string.image_fav_add,
                    ),
                    color = c.onPrimary,
                    fontSize = LinNasType.BODY_SMALL.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Box(
                Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(c.surfaceHigh)
                    .border(1.dp, c.outline.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
                    .clickable { onShare() },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.image_share_link),
                    color = c.text,
                    fontSize = LinNasType.BODY_SMALL.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        Text(
            text = stringResource(R.string.image_actions_note),
            color = c.textDim,
            fontSize = LinNasType.CAPTION.sp,
            lineHeight = 14.sp,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

@Composable
private fun KvRow(labelRes: Int, value: String, labelRes2: Int, value2: String) {
    val c = LocalLinNasColors.current
    Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        KvCell(stringResource(labelRes), value, Modifier.weight(1f))
        KvCell(stringResource(labelRes2), value2, Modifier.weight(1f))
    }
}

@Composable
private fun KvCell(label: String, value: String, modifier: Modifier = Modifier) {
    val c = LocalLinNasColors.current
    Column(modifier) {
        Text(label, color = c.textDim, fontSize = LinNasType.CAPTION.sp)
        Text(
            text = value,
            color = c.text,
            fontSize = LinNasType.BODY_SMALL.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}
