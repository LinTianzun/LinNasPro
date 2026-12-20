package com.linnaspro.app

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.compose.LocalLinNasColors

/** 「帮助与反馈」(P2-2)：静态使用说明，替代原先置灰的「即将到来」入口。 */
class HelpActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        setContent {
            LinNasTheme {
                HelpBody(onBack = { finish() }, onOpenGuide = {
                    startActivity(Intent(applicationContext, OnboardActivity::class.java))
                })
            }
        }
    }

    companion object {
        fun start(ctx: Context) {
            ctx.startActivity(Intent(ctx, HelpActivity::class.java))
        }
    }
}

private data class HelpEntry(val titleRes: Int, val bodyRes: Int)

private val helpEntries = listOf(
    HelpEntry(R.string.help_connect_title, R.string.help_connect_body),
    HelpEntry(R.string.help_transfer_title, R.string.help_transfer_body),
    HelpEntry(R.string.help_space_title, R.string.help_space_body),
    HelpEntry(R.string.help_security_title, R.string.help_security_body),
)

@Composable
internal fun HelpBody(onBack: () -> Unit, onOpenGuide: () -> Unit) {
    val lin = LocalLinNasColors.current
    Column(
        Modifier
            .fillMaxSize()
            .background(lin.ink)
            .systemBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                painterResource(R.drawable.ic_back),
                contentDescription = stringResource(R.string.action_back),
                tint = lin.text,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onBack() }
                    .padding(12.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(R.string.help_title),
                color = lin.text,
                fontSize = LinNasType.TITLE.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
        }
        Text(
            stringResource(R.string.help_intro),
            color = lin.textDim,
            fontSize = LinNasType.BODY_SMALL.sp,
            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            helpEntries.forEach { entry ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(lin.surface)
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Text(
                        stringResource(entry.titleRes),
                        color = lin.text,
                        fontSize = LinNasType.BODY_SMALL.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        stringResource(entry.bodyRes),
                        color = lin.textDim,
                        fontSize = LinNasType.CAPTION.sp,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .padding(top = 14.dp)
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(lin.primary.copy(alpha = 0.14f))
                .clickable { onOpenGuide() }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                stringResource(R.string.help_open_guide),
                color = lin.primary,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}