package com.linnaspro.app.ui.about
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubKV
import com.linnaspro.app.ui.common.SubNote
import com.linnaspro.app.ui.common.SubSection

/** 「关于 LinNasPro」二级页(v6 风格):品牌区 + 版本信息 + 技术栈 + 致谢。 */
@Composable
fun AboutScreen(
    appVersion: String,
    appCode: Long,
    serverVersion: String,
    onOpenLink: (String) -> Unit,
) {
    val c = LocalLinNasColors.current
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 品牌区
        Column(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(64.dp).clip(RoundedCornerShape(18.dp))
                    .background(c.primary.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_server), null,
                    tint = c.primary, modifier = Modifier.size(30.dp),
                )
            }
            Spacer(Modifier.height(10.dp))
            Text(stringResource(R.string.about_app_name), fontSize = LinNasType.SUBTITLE.sp, fontWeight = FontWeight.Bold, color = c.text)
            Spacer(Modifier.height(3.dp))
            Text(
                stringResource(R.string.about_tagline),
                fontSize = LinNasType.CAPTION.sp, color = c.textDim,
            )
        }
        SubSection(stringResource(R.string.about_section_version))
        SubCard {
            SubKV(stringResource(R.string.about_app_version), "$appVersion ($appCode)")
            SubKV(stringResource(R.string.about_server_version), serverVersion.ifBlank { stringResource(R.string.about_unknown) })
            SubKV(stringResource(R.string.about_api_level), "v6 · Compose")
        }
        SubSection(stringResource(R.string.about_section_tech))
        SubCard {
            SubRowLike(R.drawable.ic_image, stringResource(R.string.about_tech_stack), stringResource(R.string.about_tech_detail))
            SubRowLike(R.drawable.ic_shield, stringResource(R.string.about_privacy), stringResource(R.string.about_privacy_detail))
        }
        SubSection(stringResource(R.string.about_section_links))
        SubCard {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .padding(vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.about_github), fontSize = LinNasType.BODY_SMALL.sp, color = c.text)
                    Text("github.com/LinTianzun/LinNasPro", fontSize = LinNasType.CAPTION.sp, color = c.textDim)
                }
                Text(
                    stringResource(R.string.about_open),
                    fontSize = LinNasType.OVERLINE.sp, color = c.primary,
                    modifier = Modifier.padding(horizontal = 8.dp).clip(RoundedCornerShape(10.dp))
                        .padding(6.dp)
                        .then(Modifier),
                )
            }
        }
        SubNote(stringResource(R.string.about_thanks))
    }
}

@Composable
private fun SubRowLike(iconRes: Int, title: String, subtitle: String) {
    val c = LocalLinNasColors.current
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(30.dp).clip(RoundedCornerShape(10.dp)).background(c.primary.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(iconRes), null, tint = c.primary, modifier = Modifier.size(15.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = LinNasType.BODY_SMALL.sp, color = c.text)
            Text(subtitle, fontSize = LinNasType.CAPTION.sp, color = c.textDim)
        }
    }
}
