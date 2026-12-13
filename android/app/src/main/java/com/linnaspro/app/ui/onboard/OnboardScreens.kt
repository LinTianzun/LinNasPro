package com.linnaspro.app.ui.onboard

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubAction
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.SubEmpty
import com.linnaspro.app.ui.common.SubLoading
import com.linnaspro.app.ui.common.SubRow
import com.linnaspro.app.ui.common.SubSection

/**
 * 首启向导正文。纯展示 + 回调;步骤/网络/写 Prefs 都在 OnboardActivity。
 * 四步:存储库 → 账号 → 连接手机 → 完成,可随时「跳过」。
 */
@Composable
fun OnboardScreen(
    step: OnboardStep,
    libraries: List<OnboardLibrary>,
    loading: Boolean,
    error: String?,
    username: String,
    qr: Bitmap?,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onSkip: () -> Unit,
    onGotoLibraries: () -> Unit,
    onGotoProfile: () -> Unit,
    onGotoConnect: () -> Unit,
    onGotoBackup: () -> Unit,
    onFinish: () -> Unit,
) {
    SubColumn {
        StepHeader(step = step, onSkip = onSkip)
        when (step) {
            OnboardStep.Storage -> StepStorage(libraries, loading, error, onGotoLibraries, onNext)
            OnboardStep.Account -> StepAccount(username, onGotoProfile, onNext, onBack)
            OnboardStep.Connect -> StepConnect(qr, onGotoConnect, onNext, onBack)
            OnboardStep.Done -> StepDone(onGotoConnect, onGotoBackup, onFinish, onBack)
        }
    }
}

/** 顶部:步骤标题 + 进度点 + 右上「跳过」。 */
@Composable
private fun StepHeader(step: OnboardStep, onSkip: () -> Unit) {
    val c = LocalLinNasColors.current
    val idx = onboardStepIndex(step)
    Text(
        text = stepTitle(step),
        fontSize = LinNasType.TITLE.sp,
        fontWeight = FontWeight.SemiBold,
        color = c.text,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth(),
    )
    // 进度点 + 文字
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = stringResource(R.string.onboard_step_counter, idx + 1, onboardSteps.size),
            fontSize = LinNasType.CAPTION.sp,
            color = c.textDim,
            maxLines = 1,
        )
        Spacer(Modifier.padding(horizontal = 5.dp))
        onboardSteps.forEachIndexed { i, _ ->
            Box(
                Modifier
                    .padding(end = 4.dp)
                    .size(if (i == idx) 8.dp else 6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(if (i <= idx) c.primary else c.outline),
            )
        }
    }
    // 跳过按钮放这里(用 SubAction 保持点击语义)
    SubAction(stringResource(R.string.onboard_skip), primary = false, onClick = onSkip)
}

@Composable
private fun stepTitle(step: OnboardStep): String = stringResource(
    when (step) {
        OnboardStep.Storage -> R.string.onboard_step1_title
        OnboardStep.Account -> R.string.onboard_step2_title
        OnboardStep.Connect -> R.string.onboard_step3_title
        OnboardStep.Done -> R.string.onboard_step4_title
    },
)

// ---------- 步骤 1:存储库 ----------
@Composable
private fun StepStorage(
    libraries: List<OnboardLibrary>,
    loading: Boolean,
    error: String?,
    onGotoLibraries: () -> Unit,
    onNext: () -> Unit,
) {
    Text(
        text = stringResource(R.string.onboard_step1_desc),
        fontSize = LinNasType.BODY_SMALL.sp,
        color = LocalLinNasColors.current.textDim,
    )
    when {
        loading -> SubLoading()
        error != null -> SubEmpty(
            stringResource(R.string.read_failed_title),
            stringResource(R.string.onboard_step1_load_failed),
        )
        libraries.isEmpty() -> {
            SubEmpty(
                stringResource(R.string.onboard_step1_empty_title),
                stringResource(R.string.onboard_step1_empty_hint),
            )
            SubAction(stringResource(R.string.onboard_step1_goto), primary = true, onClick = onGotoLibraries)
        }
        else -> {
            SubSection(stringResource(R.string.onboard_step1_list))
            libraries.forEach { lib ->
                SubCard {
                    SubRow(
                        iconRes = R.drawable.ic_library,
                        card = false,
                        title = lib.name,
                        subtitle = lib.path,
                    )
                }
            }
            SubAction(stringResource(R.string.onboard_next), primary = true, onClick = onNext)
        }
    }
}

// ---------- 步骤 2:账号 ----------
@Composable
private fun StepAccount(
    username: String,
    onGotoProfile: () -> Unit,
    onNext: () -> Unit,
    onBack: () -> Unit,
) {
    Text(
        text = stringResource(R.string.onboard_step2_desc),
        fontSize = LinNasType.BODY_SMALL.sp,
        color = LocalLinNasColors.current.textDim,
    )
    SubCard {
        SubRow(
            iconRes = R.drawable.ic_key,
            card = false,
            title = username.ifBlank { stringResource(R.string.onboard_step2_no_user) },
            subtitle = stringResource(R.string.onboard_step2_current),
        )
    }
    SubAction(stringResource(R.string.onboard_step2_change_pw), primary = false, onClick = onGotoProfile)
    NavRow(onBack = onBack, onNext = onNext, nextLabel = stringResource(R.string.onboard_next))
}

// ---------- 步骤 3:连接手机 ----------
@Composable
private fun StepConnect(
    qr: Bitmap?,
    onGotoConnect: () -> Unit,
    onNext: () -> Unit,
    onBack: () -> Unit,
) {
    Text(
        text = stringResource(R.string.onboard_step3_desc),
        fontSize = LinNasType.BODY_SMALL.sp,
        color = LocalLinNasColors.current.textDim,
    )
    if (qr != null) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Image(
                bitmap = qr.asImageBitmap(),
                contentDescription = stringResource(R.string.onboard_step3_qr_desc),
                modifier = Modifier
                    .size(220.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(LocalLinNasColors.current.surfaceHigh)
                    .padding(10.dp),
            )
        }
        Text(
            text = stringResource(R.string.onboard_step3_tip),
            fontSize = LinNasType.CAPTION.sp,
            color = LocalLinNasColors.current.textDim,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    } else {
        SubEmpty(
            stringResource(R.string.onboard_step3_unavailable_title),
            stringResource(R.string.onboard_step3_unavailable_hint),
        )
    }
    SubAction(stringResource(R.string.onboard_step3_open), primary = false, onClick = onGotoConnect)
    NavRow(onBack = onBack, onNext = onNext, nextLabel = stringResource(R.string.onboard_next))
}

// ---------- 步骤 4:完成 ----------
@Composable
private fun StepDone(
    onGotoConnect: () -> Unit,
    onGotoBackup: () -> Unit,
    onFinish: () -> Unit,
    onBack: () -> Unit,
) {
    Text(
        text = stringResource(R.string.onboard_step4_desc),
        fontSize = LinNasType.BODY_SMALL.sp,
        color = LocalLinNasColors.current.textDim,
    )
    SubSection(stringResource(R.string.onboard_step4_optional))
    SubCard {
        SubRow(
            iconRes = R.drawable.ic_globe,
            card = false,
            title = stringResource(R.string.onboard_step4_access),
            subtitle = stringResource(R.string.onboard_step4_access_sub),
            onClick = onGotoConnect,
        )
    }
    SubCard {
        SubRow(
            iconRes = R.drawable.ic_cloud,
            card = false,
            title = stringResource(R.string.onboard_step4_backup),
            subtitle = stringResource(R.string.onboard_step4_backup_sub),
            onClick = onGotoBackup,
        )
    }
    NavRow(onBack = onBack, onNext = onFinish, nextLabel = stringResource(R.string.onboard_finish))
}

/** 底部「上一步 / 下一步」行。 */
@Composable
private fun NavRow(onBack: () -> Unit, onNext: () -> Unit, nextLabel: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.weight(1f)) {
            SubAction(stringResource(R.string.onboard_back), primary = false, onClick = onBack)
        }
        Box(Modifier.weight(1f)) {
            SubAction(nextLabel, primary = true, onClick = onNext)
        }
    }
}
