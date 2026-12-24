package com.linnaspro.app.ui.feedback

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.FeedbackHistoryItem
import com.linnaspro.app.FeedbackStatus
import com.linnaspro.app.FeedbackSubmitResult
import com.linnaspro.app.R
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubAction
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.SubNote
import com.linnaspro.app.ui.common.SubSection
import com.linnaspro.app.ui.common.SubSwitch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun FeedbackCategory.labelRes(): Int = when (this) {
    FeedbackCategory.Bug -> R.string.feedback_cat_bug
    FeedbackCategory.Feature -> R.string.feedback_cat_feature
    FeedbackCategory.Experience -> R.string.feedback_cat_experience
    FeedbackCategory.Other -> R.string.feedback_cat_other
}

private fun FeedbackCategory.descRes(): Int = when (this) {
    FeedbackCategory.Bug -> R.string.feedback_cat_bug_desc
    FeedbackCategory.Feature -> R.string.feedback_cat_feature_desc
    FeedbackCategory.Experience -> R.string.feedback_cat_experience_desc
    FeedbackCategory.Other -> R.string.feedback_cat_other_desc
}

@Composable
private fun validationText(v: FeedbackValidation): String = when (v) {
    FeedbackValidation.Category -> stringResource(R.string.feedback_err_category)
    FeedbackValidation.TitleShort, FeedbackValidation.TitleLong ->
        stringResource(R.string.feedback_err_title_range, FeedbackRules.TITLE_MIN, FeedbackRules.TITLE_MAX)
    FeedbackValidation.ContentShort, FeedbackValidation.ContentLong ->
        stringResource(R.string.feedback_err_content_range, FeedbackRules.CONTENT_MIN, FeedbackRules.CONTENT_MAX)
    FeedbackValidation.ContactLong -> stringResource(R.string.feedback_err_contact_long, FeedbackRules.CONTACT_MAX)
}

@Composable
internal fun FeedbackBody(
    onBack: () -> Unit,
    onOpenUrl: (String) -> Unit,
    loadStatus: suspend () -> FeedbackStatus,
    submit: suspend (
        category: String,
        title: String,
        content: String,
        contact: String,
        diagnostics: String,
    ) -> FeedbackSubmitResult,
    diagnostics: String,
    loadHistory: suspend () -> List<FeedbackHistoryItem> = { emptyList() },
) {
    val c = LocalLinNasColors.current
    val scope = rememberCoroutineScope()

    var loading by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf<FeedbackStatus?>(null) }
    var loadError by remember { mutableStateOf("") }
    var reloadKey by remember { mutableStateOf(0) }

    var category by remember { mutableStateOf(FeedbackCategory.Bug) }
    var title by remember { mutableStateOf("") }
    var content by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }
    var includeDiag by remember { mutableStateOf(true) }
    var submitting by remember { mutableStateOf(false) }
    var validation by remember { mutableStateOf<FeedbackValidation?>(null) }
    var submitError by remember { mutableStateOf("") }
    var result by remember { mutableStateOf<FeedbackSubmitResult?>(null) }
    var history by remember { mutableStateOf<List<FeedbackHistoryItem>>(emptyList()) }
    var historyReload by remember { mutableStateOf(0) }

    LaunchedEffect(historyReload) {
        val res = withContext(Dispatchers.IO) { runCatching { loadHistory() } }
        history = res.getOrDefault(emptyList())
    }

    LaunchedEffect(reloadKey) {
        loading = true
        loadError = ""
        val res = withContext(Dispatchers.IO) { runCatching { loadStatus() } }
        res.onSuccess { status = it }
        res.onFailure { status = null; loadError = it.message.orEmpty() }
        loading = false
    }

    // 通道就绪且未在提交中时按钮始终可点，由 doSubmit 校验并展示具体原因；
    // 不要用字数校验控制 enabled，否则用户填得不够时按钮灰掉且看不到任何提示。
    val canSubmit = status?.configured == true && !submitting

    fun doSubmit() {
        if (submitting) return
        submitError = ""
        if (status?.configured != true) return
        val check = FeedbackRules.validationOf(category.wire, title, content, contact)
        if (check != null) {
            validation = check
            return
        }
        validation = null
        submitting = true
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    submit(
                        category.wire,
                        FeedbackRules.singleLine(title),
                        content.trim(),
                        FeedbackRules.singleLine(contact),
                        if (includeDiag) diagnostics else "",
                    )
                }
            }
            res.onSuccess { result = it; historyReload++ }
            res.onFailure { submitError = it.message.orEmpty() }
            submitting = false
        }
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = c.primary,
        unfocusedBorderColor = c.outline,
        focusedTextColor = c.text,
        unfocusedTextColor = c.text,
        cursorColor = c.primary,
        focusedContainerColor = c.surface,
        unfocusedContainerColor = c.surface,
        focusedPlaceholderColor = c.textDim,
        unfocusedPlaceholderColor = c.textDim,
        focusedLabelColor = c.primary,
        unfocusedLabelColor = c.textDim,
    )

    Column(
        Modifier
            .fillMaxSize()
            .background(c.ink)
            .systemBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
                .heightIn(min = 56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(R.drawable.ic_back),
                contentDescription = stringResource(R.string.action_back),
                tint = c.text,
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onBack() }
                    .padding(12.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(R.string.feedback_title),
                color = c.text,
                fontSize = LinNasType.TITLE.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (status?.issuesUrl?.isNotBlank() == true) {
                Text(
                    stringResource(R.string.feedback_view_issues),
                    color = c.primary,
                    fontSize = LinNasType.CAPTION.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onOpenUrl(status!!.issuesUrl) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                )
            }
        }

        Box(Modifier.weight(1f)) {
            SubColumn {
                // ---------- 提交成功 ----------
                if (result != null) {
                    val r = result!!
                    SubCard {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(52.dp)
                                    .clip(RoundedCornerShape(26.dp))
                                    .background(c.primary.copy(alpha = 0.14f))
                                    .border(1.dp, c.primary.copy(alpha = 0.45f), RoundedCornerShape(26.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    painterResource(R.drawable.ic_sheet_check),
                                    contentDescription = null,
                                    tint = c.primary,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                            Text(
                                stringResource(R.string.feedback_success_title),
                                color = c.text,
                                fontSize = LinNasType.BODY.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                stringResource(R.string.feedback_success_desc, r.number),
                                color = c.textDim,
                                fontSize = LinNasType.CAPTION.sp,
                            )
                        }
                        if (r.url.isNotBlank()) {
                            SubAction(
                                stringResource(R.string.feedback_open_issue, r.number),
                                primary = true,
                            ) { onOpenUrl(r.url) }
                        }
                        SubAction(stringResource(R.string.feedback_again)) {
                            title = ""
                            content = ""
                            contact = ""
                            includeDiag = true
                            validation = null
                            submitError = ""
                            result = null
                        }
                    }
                    FeedbackHistorySection(history, onOpenUrl)
                    return@SubColumn
                }

                // ---------- 通道状态 ----------
                when {
                    loading -> SubCard {
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = c.primary,
                            )
                            Text(
                                stringResource(R.string.feedback_checking),
                                color = c.textDim,
                                fontSize = LinNasType.BODY_SMALL.sp,
                            )
                        }
                    }
                    loadError.isNotBlank() || status == null -> SubCard {
                        Text(
                            loadError.ifBlank { stringResource(R.string.feedback_err_load) },
                            color = c.danger,
                            fontSize = LinNasType.BODY_SMALL.sp,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                        SubAction(stringResource(R.string.feedback_retry)) { reloadKey++ }
                    }
                    status?.configured != true -> SubCard {
                        Text(
                            stringResource(R.string.feedback_unconfigured),
                            color = c.text,
                            fontSize = LinNasType.BODY_SMALL.sp,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                        if (status?.issuesUrl?.isNotBlank() == true) {
                            SubAction(stringResource(R.string.feedback_view_issues)) { onOpenUrl(status!!.issuesUrl) }
                        }
                    }
                    else -> SubCard {
                        Text(
                            stringResource(R.string.feedback_ready),
                            color = c.text,
                            fontSize = LinNasType.BODY_SMALL.sp,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                        val repo = status?.repo.orEmpty()
                        if (repo.isNotBlank()) {
                            Text(
                                stringResource(R.string.feedback_repo_label, repo),
                                color = c.textDim,
                                fontSize = LinNasType.CAPTION.sp,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                    }
                }

                // ---------- 表单 ----------
                if (!loading && loadError.isBlank() && status?.configured == true) {
                    SubCard {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                stringResource(R.string.feedback_cat_label),
                                color = c.textDim,
                                fontSize = LinNasType.CAPTION.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            CategoryChips(
                                selected = category,
                                enabled = !submitting,
                                onSelect = {
                                    category = it
                                    validation = null
                                },
                            )
                            Text(
                                stringResource(category.descRes()),
                                color = c.textDim,
                                fontSize = LinNasType.CAPTION.sp,
                            )
                        }

                        Column(
                            Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            FieldBlock(
                                label = stringResource(R.string.feedback_title_label),
                                hint = stringResource(
                                    R.string.feedback_title_hint,
                                    FeedbackRules.TITLE_MIN,
                                    FeedbackRules.TITLE_MAX,
                                ),
                                counter = "${FeedbackRules.charCount(FeedbackRules.singleLine(title))} / ${FeedbackRules.TITLE_MAX}",
                            ) {
                                OutlinedTextField(
                                    value = title,
                                    onValueChange = {
                                        title = FeedbackRules.truncate(FeedbackRules.singleLine(it), FeedbackRules.TITLE_MAX)
                                        validation = null
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = !submitting,
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    placeholder = {
                                        Text(
                                            stringResource(R.string.feedback_title_placeholder),
                                            fontSize = LinNasType.BODY_SMALL.sp,
                                            color = c.textDim,
                                        )
                                    },
                                    textStyle = TextStyle(color = c.text, fontSize = LinNasType.BODY_SMALL.sp),
                                    colors = fieldColors,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                                )
                            }

                            FieldBlock(
                                label = stringResource(R.string.feedback_content_label),
                                hint = stringResource(
                                    R.string.feedback_content_hint,
                                    FeedbackRules.CONTENT_MIN,
                                    FeedbackRules.CONTENT_MAX,
                                ),
                                counter = "${FeedbackRules.charCount(content.trim())} / ${FeedbackRules.CONTENT_MAX}",
                            ) {
                                OutlinedTextField(
                                    value = content,
                                    onValueChange = {
                                        content = FeedbackRules.truncate(it, FeedbackRules.CONTENT_MAX)
                                        validation = null
                                    },
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
                                    enabled = !submitting,
                                    minLines = 5,
                                    maxLines = 10,
                                    shape = RoundedCornerShape(14.dp),
                                    placeholder = {
                                        Text(
                                            stringResource(R.string.feedback_content_placeholder),
                                            fontSize = LinNasType.BODY_SMALL.sp,
                                            color = c.textDim,
                                        )
                                    },
                                    textStyle = TextStyle(color = c.text, fontSize = LinNasType.BODY_SMALL.sp),
                                    colors = fieldColors,
                                )
                            }

                            FieldBlock(
                                label = stringResource(R.string.feedback_contact_label),
                                hint = stringResource(R.string.feedback_contact_hint),
                            ) {
                                OutlinedTextField(
                                    value = contact,
                                    onValueChange = {
                                        contact = FeedbackRules.truncate(it, FeedbackRules.CONTACT_MAX)
                                        validation = null
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    enabled = !submitting,
                                    singleLine = true,
                                    shape = RoundedCornerShape(14.dp),
                                    placeholder = {
                                        Text(
                                            stringResource(R.string.feedback_contact_placeholder),
                                            fontSize = LinNasType.BODY_SMALL.sp,
                                            color = c.textDim,
                                        )
                                    },
                                    textStyle = TextStyle(color = c.text, fontSize = LinNasType.BODY_SMALL.sp),
                                    colors = fieldColors,
                                    keyboardOptions = KeyboardOptions(
                                        keyboardType = KeyboardType.Email,
                                        imeAction = ImeAction.Done,
                                    ),
                                )
                            }

                            SubSwitch(
                                title = stringResource(R.string.feedback_include_diag),
                                subtitle = stringResource(R.string.feedback_include_diag_sub),
                                checked = includeDiag,
                                onCheckedChange = { includeDiag = it },
                            )
                        }
                    }

                    SubSection(stringResource(R.string.feedback_submit_section))
                    validation?.let { v ->
                        SubCard {
                            Text(
                                validationText(v),
                                color = c.danger,
                                fontSize = LinNasType.BODY_SMALL.sp,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        }
                    }
                    if (submitError.isNotBlank()) {
                        SubCard {
                            Text(
                                submitError,
                                color = c.danger,
                                fontSize = LinNasType.BODY_SMALL.sp,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        }
                    }
                    SubCard {
                        SubNote(stringResource(R.string.feedback_submit_note))
                        SubAction(
                            text = if (submitting) stringResource(R.string.feedback_submitting) else stringResource(R.string.feedback_submit),
                            primary = true,
                            enabled = canSubmit,
                            onClick = { doSubmit() },
                        )
                    }
                    FeedbackHistorySection(history, onOpenUrl)
                }
            }
        }
    }
}

@Composable
private fun FieldBlock(
    label: String,
    hint: String,
    counter: String? = null,
    content: @Composable () -> Unit,
) {
    val c = LocalLinNasColors.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                label,
                color = c.text,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (counter != null) {
                Text(
                    counter,
                    color = c.textDim,
                    fontSize = LinNasType.CAPTION.sp,
                )
            }
        }
        content()
        Text(
            hint,
            color = c.textDim,
            fontSize = LinNasType.CAPTION.sp,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FeedbackHistorySection(
    items: List<FeedbackHistoryItem>,
    onOpenUrl: (String) -> Unit,
) {
    if (items.isEmpty()) return
    val c = LocalLinNasColors.current
    SubSection(stringResource(R.string.feedback_history_title, items.size))
    SubCard {
        Column(Modifier.fillMaxWidth()) {
            items.forEachIndexed { idx, it ->
                if (idx > 0) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp)
                            .height(1.dp)
                            .background(c.outline),
                    )
                }
                val metaBase = stringResource(
                    R.string.feedback_history_meta,
                    it.number,
                    it.categoryLabel.ifBlank { it.category },
                )
                val date = if (it.createdAt <= 0) "" else java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault())
                    .format(java.util.Date(it.createdAt))
                val meta = buildString {
                    append(metaBase)
                    if (it.platform == "android") append(" · Android")
                    if (date.isNotBlank()) append(" · ").append(date)
                }
                val rowMod = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .then(
                        if (it.url.isNotBlank()) {
                            Modifier.clickable { onOpenUrl(it.url) }
                        } else {
                            Modifier
                        },
                    )
                    .padding(vertical = 10.dp, horizontal = 4.dp)
                Column(
                    rowMod,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        it.title,
                        color = c.text,
                        fontSize = LinNasType.BODY_SMALL.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        meta,
                        color = c.textDim,
                        fontSize = LinNasType.CAPTION.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryChips(
    selected: FeedbackCategory,
    enabled: Boolean,
    onSelect: (FeedbackCategory) -> Unit,
) {
    val c = LocalLinNasColors.current
    val shape = RoundedCornerShape(50)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FeedbackCategory.entries.forEach { item ->
            val on = item == selected
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .clip(shape)
                    .background(if (on) c.primary else c.surfaceHigh)
                    .border(1.dp, if (on) c.primary else c.outline, shape)
                    .clickable(enabled = enabled) { onSelect(item) }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(item.labelRes()),
                    color = if (on) c.onPrimary else c.text,
                    fontSize = LinNasType.BODY_SMALL.sp,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}
