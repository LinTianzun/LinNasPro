package com.linnaspro.app.ui.crash

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors

/** 崩溃详情页（Compose 版）：可选中堆栈 + 主/次按钮。 */
@Composable
fun CrashScreen(trace: String, onClose: () -> Unit) {
    val c = LocalLinNasColors.current
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.ink)
            .padding(24.dp),
    ) {
        Text(
            stringResource(R.string.crash_title),
            color = c.danger,
            fontSize = LinNasType.HEADLINE.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.crash_hint),
            color = c.textDim,
            fontSize = LinNasType.CAPTION.sp,
        )
        Spacer(Modifier.height(16.dp))
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(c.surface)
                .border(1.dp, c.outline.copy(alpha = 0.5f), RoundedCornerShape(18.dp))
                .padding(16.dp),
        ) {
            SelectionContainer {
                Text(
                    trace,
                    color = c.text,
                    fontSize = LinNasType.BODY_SMALL.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(c.primary)
                    .clickable {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("LinNasPro crash", trace))
                        copied = true
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(if (copied) R.string.ft_copied else R.string.crash_copy),
                    color = c.onPrimary,
                    fontSize = LinNasType.BODY_SMALL.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(c.surfaceHigh)
                    .clickable { onClose() },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.action_close),
                    color = c.text,
                    fontSize = LinNasType.BODY_SMALL.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}
