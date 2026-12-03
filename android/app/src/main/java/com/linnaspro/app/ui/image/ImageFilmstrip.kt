package com.linnaspro.app.ui.image

import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import coil.load
import com.linnaspro.app.compose.LocalLinNasColors

/**
 * v6 图片查看器底部胶片条(Compose 实现)。
 *
 * 之前用 RecyclerView + 手搓 ViewHolder,缩略图始终加载不出来;这里直接复用
 * 「AndroidView 包 ImageView + Coil」这一在文件页已被验证的写法,加选中描边即可。
 *
 * @param data 与 pager 一一对应的图片地址(http/file/content 字符串或本地 File)
 * @param selected 当前页下标
 * @param onPick 点击某张缩略图时回调,由 Activity 切页
 */
@Composable
fun ImageFilmstrip(
    data: List<Any>,
    selected: Int,
    onPick: (Int) -> Unit,
) {
    val c = LocalLinNasColors.current
    LazyRow(
        modifier = Modifier.fillMaxWidth().height(70.dp),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        itemsIndexed(data) { index, item ->
            val isSelected = index == selected
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .background(c.surfaceHigh.copy(alpha = 0.55f))
                    .then(
                        if (isSelected) {
                            Modifier.border(2.dp, c.primary, RoundedCornerShape(9.dp))
                        } else {
                            Modifier.border(1.dp, c.outline.copy(alpha = 0.35f), RoundedCornerShape(9.dp))
                        },
                    )
                    .clickable { onPick(index) },
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxWidth().height(52.dp).align(androidx.compose.ui.Alignment.Center),
                    factory = { ctx ->
                        ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
                    },
                    update = { view ->
                        view.clipToOutline = true
                        view.load(item) { crossfade(true) }
                    },
                )
            }
        }
    }
}
