package com.linnaspro.app.ui.common

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.linnaspro.app.LinNasProClient
import com.linnaspro.app.compose.LocalLinNasColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * 头像图片:直链带 token,走 OkHttp 取字节再解码(与 /api/thumb 同一口径)。
 * url 为空 / 取图失败时给一块中性底色,不显示破图图标。
 */
@Composable
fun AvatarImage(url: String, size: Dp = 72.dp, contentDescription: String? = null) {
    val bmp = remember { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(url) {
        bmp.value = if (url.isBlank()) null else withContext(Dispatchers.IO) {
            try {
                val req = Request.Builder().url(url).build()
                LinNasProClient().http.newCall(req).execute().use { res ->
                    if (!res.isSuccessful) null
                    else res.body?.bytes()?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                }
            } catch (_: Exception) {
                null
            }
        }
    }
    val shape = RoundedCornerShape(6.dp)
    val bitmap = bmp.value
    if (bitmap != null) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = contentDescription,
            modifier = Modifier.size(size).clip(shape),
            contentScale = ContentScale.Crop,
        )
    } else {
        Box(
            Modifier.size(size).clip(shape).background(LocalLinNasColors.current.surfaceHigh),
            contentAlignment = Alignment.Center,
        ) {}
    }
}
