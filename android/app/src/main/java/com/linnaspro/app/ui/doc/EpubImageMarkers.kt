package com.linnaspro.app.ui.doc

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.LinNasProClient
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * EPUB 内嵌图片占位标记解析（与服务端 doc_epub_images.go 的 [[img:<assetID>]] 规则一致）。
 * 仅接受安全字符集，避免把任意文本当资源 ID 请求服务端。
 */
object EpubImageMarkers {
    private val marker = Regex("^\\[\\[img:([A-Za-z0-9_-]{1,80})]]$")

    fun assetId(para: String): String? = marker.find(para.trim())?.groupValues?.getOrNull(1)

    fun isImageParagraph(para: String): Boolean = assetId(para) != null
}

/** 解码后的 EPUB 图片内存缓存（最多 24 张），翻页/滚动回看不必反复下载。 */
private object EpubImageCache {
    private val cache = LruCache<String, ImageBitmap>(24)
    fun key(vpath: String, id: String): String = "$vpath|$id"
    fun get(key: String): ImageBitmap? = cache.get(key)
    fun put(key: String, value: ImageBitmap) { cache.put(key, value) }
}

/** 阅读器内的 EPUB 内嵌图片块：按需带 X-Token 请求 /api/media/doc/asset，随阅读主题自适应。 */
@Composable
internal fun EpubImageBlock(
    assetId: String,
    vpath: String,
    rc: NovelReaderColors,
    modifier: Modifier = Modifier,
) {
    val key = remember(assetId, vpath) { EpubImageCache.key(vpath, assetId) }
    var bitmap by remember(key) { mutableStateOf(EpubImageCache.get(key)) }
    var failed by remember(key) { mutableStateOf(false) }
    LaunchedEffect(key) {
        if (bitmap != null) return@LaunchedEffect
        failed = false
        val client = LinNasProClient()
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val bytes = client.getBytes("/api/media/doc/asset", mapOf("vpath" to vpath, "id" to assetId))
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
            }.getOrNull()
        }
        if (loaded != null) {
            EpubImageCache.put(key, loaded)
            bitmap = loaded
        } else {
            failed = true
        }
    }
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 72.dp, max = 440.dp)
            .clip(shape)
            .background(rc.surface)
            .border(1.dp, rc.border, shape),
        contentAlignment = Alignment.Center,
    ) {
        val bmp = bitmap
        when {
            bmp != null -> Image(
                bitmap = bmp,
                contentDescription = stringResource(R.string.novel_epub_image),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().heightIn(max = 432.dp),
            )
            failed -> Text(
                text = stringResource(R.string.novel_epub_image_failed),
                color = rc.sub,
                fontSize = LinNasType.CAPTION.sp,
            )
            else -> CircularProgressIndicator(
                color = rc.accent,
                strokeWidth = 2.dp,
                modifier = Modifier.heightIn(min = 24.dp, max = 28.dp),
            )
        }
    }
}