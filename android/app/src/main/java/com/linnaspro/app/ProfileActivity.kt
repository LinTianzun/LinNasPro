package com.linnaspro.app

import androidx.compose.runtime.mutableFloatStateOf

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasRadius
import com.linnaspro.app.compose.LinNasSpace
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.compose.linCardShadow
import com.linnaspro.app.compose.linPressScale
import com.linnaspro.app.compose.linCardBackground
import com.linnaspro.app.compose.rememberPressSource
import com.linnaspro.app.ui.common.AvatarImage
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.SubAction
import com.linnaspro.app.ui.common.SubCard
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.SubEmpty
import com.linnaspro.app.ui.common.SubKV
import com.linnaspro.app.ui.common.SubLoading
import com.linnaspro.app.ui.common.SubRow
import com.linnaspro.app.ui.common.SubSection
import com.linnaspro.app.ui.errtext.ErrorText
import com.linnaspro.app.ui.settings.ChangePasswordActivity
import com.linnaspro.app.ui.settings.PreferencesActivity
import com.linnaspro.app.ui.sheet.DirBrowserSheet
import com.linnaspro.app.ui.sheet.DirBrowserState
import com.linnaspro.app.ui.sheet.DirEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.ByteArrayOutputStream

/**
 * 个人中心:横幅资料头 + 内联编辑 + 头像来源卡 + 账号信息 + 快捷入口 + 自助操作网格。
 * 头像支持存储库选图（裁成 256×256）与本地相册选图，均走同一裁剪弹窗。
 */
class ProfileActivity : ScreenScaffold() {
    private val profile = mutableStateOf<ServerProfile?>(null)
    private val loadError = mutableStateOf<String?>(null)
    private val pickerOpen = mutableStateOf(false)
    private val cropSource = mutableStateOf<Bitmap?>(null)
    private val cropZoom = mutableFloatStateOf(1f)
    private val cropTarget = mutableStateOf("")
    private val editing = mutableStateOf(false)
    private val draft = mutableStateOf("")
    private val busy = mutableStateOf(false)

    /** 系统照片选择器:Android 13+ 免存储权限,老系统自动退化为文档选择器。 */
    private val pickLocal = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw java.io.IOException(getString(R.string.profile_local_read_failed))
                }
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: throw java.io.IOException(getString(R.string.profile_local_read_failed))
                cropTarget.value = ""
                cropZoom.value = 1f
                cropSource.value = bitmap
            } catch (e: Exception) {
                Snack.show(ErrorText.friendlyText(applicationContext, e, R.string.profile_local_read_failed))
            }
        }
    }

    override fun title() = getString(R.string.profile_title)

    override fun onCreateScreen() {
        addHeaderAction(getString(R.string.action_refresh)) { load() }
        composeScreen { Body() }
        load()
    }

    private fun load() {
        loadError.value = null
        lifecycleScope.launch {
            try {
                profile.value = withContext(Dispatchers.IO) { client.profile() }
                loadError.value = null
            } catch (e: Exception) {
                ErrorText.logError(e)
                val msg = ErrorText.friendlyText(applicationContext, e, R.string.read_failed_title)
                if (profile.value == null) {
                    loadError.value = msg
                } else {
                    Snack.show(msg)
                }
            }
        }
    }

    private fun copyUsername(name: String) {
        if (name.isBlank()) return
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        cm?.setPrimaryClip(ClipData.newPlainText("username", name))
        Snack.show(getString(R.string.profile_copied))
    }

    private fun roleText(role: String): String = when (role) {
        "admin" -> getString(R.string.profile_role_admin)
        "viewer" -> getString(R.string.profile_role_viewer)
        else -> getString(R.string.profile_role_user)
    }

    private fun startEdit(p: ServerProfile) {
        draft.value = p.displayName.ifBlank { p.username }
        editing.value = true
    }

    private fun saveName() {
        val name = draft.value.trim()
        if (name.isEmpty()) {
            Snack.show(getString(R.string.profile_name_empty))
            return
        }
        if (busy.value) return
        busy.value = true
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { client.updateDisplayName(name) }
                editing.value = false
                load()
                Snack.show(getString(R.string.profile_saved))
            } catch (e: Exception) {
                Snack.show(ErrorText.friendlyText(applicationContext, e, R.string.read_failed_title))
            } finally {
                busy.value = false
            }
        }
    }

    private fun loadCropSource(vpath: String) {
        cropTarget.value = vpath
        cropZoom.value = 1f
        lifecycleScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    val req = Request.Builder()
                        .url(client.url("/api/raw", mapOf("vpath" to vpath), withToken = true))
                        .build()
                    client.http.newCall(req).execute().use { it.body?.bytes() ?: ByteArray(0) }
                }
                cropSource.value = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (cropSource.value == null) Snack.show(getString(R.string.read_failed_title))
            } catch (e: Exception) {
                Snack.show(ErrorText.friendlyText(applicationContext, e, R.string.read_failed_title))
            }
        }
    }

    private fun uploadCrop(bitmap: Bitmap) {
        if (busy.value) return
        busy.value = true
        lifecycleScope.launch {
            try {
                val out = ByteArrayOutputStream()
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
                withContext(Dispatchers.IO) { client.uploadAvatar(out.toByteArray(), "avatar.jpg") }
                cropSource.value = null
                load()
                Snack.show(getString(R.string.profile_upload_done))
            } catch (e: Exception) {
                Snack.show(ErrorText.friendlyText(applicationContext, e, R.string.read_failed_title))
            } finally {
                busy.value = false
            }
        }
    }

    private fun resetAvatar() {
        if (busy.value) return
        busy.value = true
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { client.resetAvatar() }
                load()
                Snack.show(getString(R.string.profile_reset_done))
            } catch (e: Exception) {
                Snack.show(ErrorText.friendlyText(applicationContext, e, R.string.read_failed_title))
            } finally {
                busy.value = false
            }
        }
    }

    @Composable
    private fun Body() {
        val p = profile.value
        val error = loadError.value
        SubColumn {
            when {
                p == null && error != null -> {
                    SubEmpty(
                        title = stringResource(R.string.read_failed_title),
                        hint = error,
                        kind = EmptyKind.Generic,
                    )
                    SubAction(stringResource(R.string.action_retry), primary = true) { load() }
                }
                p == null -> SubLoading()
                else -> {
                    ProfileBanner(
                        p = p,
                        onEdit = { startEdit(p) },
                        onCopy = { copyUsername(p.username) },
                    )
                    AnimatedVisibility(visible = editing.value) {
                        EditNameCard(
                            draft = draft.value,
                            busy = busy.value,
                            onDraftChange = { draft.value = it },
                            onCancel = { editing.value = false },
                            onSave = { saveName() },
                        )
                    }
                    SubSection(stringResource(R.string.profile_avatar_source))
                    AvatarCard(
                        p = p,
                        busy = busy.value,
                        onPickLibrary = { pickerOpen.value = true },
                        onPickLocal = {
                            pickLocal.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                            )
                        },
                        onReset = { resetAvatar() },
                    )
                    SubSection(stringResource(R.string.profile_account_section))
                    AccountCard(
                        p = p,
                        roleText = roleText(p.role),
                        onChangePassword = {
                            ChangePasswordActivity.start(this@ProfileActivity, forced = p.mustChangePassword)
                        },
                    )
                    SubSection(stringResource(R.string.profile_quick_section))
                    QuickEntries(
                        isAdmin = p.role == "admin",
                        onDevices = { startActivity(Intent(this@ProfileActivity, DevicesActivity::class.java)) },
                        onAudit = { startActivity(Intent(this@ProfileActivity, AuditActivity::class.java)) },
                        onSettings = {
                            PreferencesActivity.start(this@ProfileActivity, PreferencesActivity.SECTION_HOME)
                        },
                    )
                    SubSection(stringResource(R.string.profile_operations))
                    SelfServiceGrid(
                        isAdmin = p.role == "admin",
                        onPassword = { ChangePasswordActivity.start(this@ProfileActivity, forced = false) },
                        onSessions = { startActivity(Intent(this@ProfileActivity, SessionsActivity::class.java)) },
                        onDevices = { startActivity(Intent(this@ProfileActivity, DevicesActivity::class.java)) },
                        onSecurity = { SecurityCenterActivity.start(this@ProfileActivity) },
                        onAudit = { startActivity(Intent(this@ProfileActivity, AuditActivity::class.java)) },
                        onUsers = { startActivity(Intent(this@ProfileActivity, UserAdminActivity::class.java)) },
                    )
                }
            }
        }
        if (pickerOpen.value) AvatarPicker()
        val source = cropSource.value
        if (source != null) CropDialog(source)
    }

    @Composable
    private fun ProfileBanner(p: ServerProfile, onEdit: () -> Unit, onCopy: () -> Unit) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        val shape = RoundedCornerShape(20.dp)
        Column(
            Modifier.fillMaxWidth()
                .linCardShadow(shape)
                .clip(shape)
                .background(
                    Brush.linearGradient(
                        listOf(
                            lerp(lin.surface, lin.primary, 0.26f),
                            lerp(lin.surface, lin.primary, 0.06f),
                            lin.surface,
                        ),
                    ),
                )
                .border(1.dp, lin.primary.copy(alpha = 0.16f), shape)
                .padding(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(64.dp).clip(CircleShape)
                        .background(lin.primary.copy(alpha = 0.14f))
                        .border(2.dp, lin.primary.copy(alpha = 0.42f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    if (p.hasAvatar && p.avatarUrl.isNotBlank()) {
                        Box(Modifier.size(58.dp).clip(CircleShape)) {
                            AvatarImage(
                                url = client.avatarUrl(p.id, p.avatarVersion),
                                size = 58.dp,
                                contentDescription = stringResource(R.string.profile_avatar_row),
                            )
                        }
                    } else {
                        Text(
                            (p.displayName.ifBlank { p.username }.ifBlank { "U" }).take(1).uppercase(),
                            color = lin.primary,
                            fontSize = LinNasType.HEADLINE.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        p.displayName.ifBlank { p.username },
                        color = lin.text,
                        fontSize = LinNasType.TITLE.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        TagChip(roleText(p.role), lin.primary, dot = true)
                        TagChip(
                            stringResource(
                                if (p.hasAvatar) R.string.profile_avatar_on_short
                                else R.string.profile_avatar_off_short,
                            ),
                            if (p.hasAvatar) lin.success else lin.textDim,
                        )
                        if (p.mustChangePassword) {
                            TagChip(stringResource(R.string.profile_need_pwd), lin.danger)
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.profile_user_row),
                        color = lin.textDim,
                        fontSize = LinNasType.OVERLINE.sp,
                    )
                    Text(
                        "@" + p.username.ifBlank { "—" },
                        color = lin.text,
                        fontSize = LinNasType.BODY_SMALL.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                val copySource = rememberPressSource()
                Box(
                    Modifier.clip(RoundedCornerShape(10.dp))
                        .linPressScale(copySource, pressedScale = 0.95f, pressedAlpha = 0.85f)
                        .clickable(
                            interactionSource = copySource,
                            indication = null,
                        ) {
                            Haptics.tap(view)
                            onCopy()
                        }
                        .background(lin.primary.copy(alpha = 0.12f))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(R.string.profile_copy),
                        color = lin.primary,
                        fontSize = LinNasType.CAPTION.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
            val editSource = rememberPressSource()
            Box(
                Modifier.fillMaxWidth().padding(top = 12.dp)
                    .heightIn(min = 46.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .linPressScale(editSource, pressedScale = 0.985f, pressedAlpha = 0.9f)
                    .clickable(
                        interactionSource = editSource,
                        indication = null,
                    ) {
                        Haptics.tap(view)
                        onEdit()
                    }
                    .background(lin.primary.copy(alpha = 0.14f))
                    .border(1.dp, lin.primary.copy(alpha = 0.28f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        painterResource(R.drawable.ic_edit),
                        contentDescription = null,
                        tint = lin.primary,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        stringResource(R.string.profile_name_edit),
                        color = lin.primary,
                        fontSize = LinNasType.BODY_SMALL.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }
    }

    @Composable
    private fun EditNameCard(
        draft: String,
        busy: Boolean,
        onDraftChange: (String) -> Unit,
        onCancel: () -> Unit,
        onSave: () -> Unit,
    ) {
        val lin = LocalLinNasColors.current
        SubCard {
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Text(
                    stringResource(R.string.profile_name_hint),
                    color = lin.textDim,
                    fontSize = LinNasType.CAPTION.sp,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
                Box(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(lin.surfaceHigh)
                        .border(1.dp, lin.primary.copy(alpha = 0.32f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                ) {
                    if (draft.isEmpty()) {
                        Text(
                            stringResource(R.string.profile_name_hint),
                            color = lin.textDim.copy(alpha = 0.7f),
                            fontSize = LinNasType.BODY_SMALL.sp,
                        )
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = onDraftChange,
                        singleLine = true,
                        textStyle = TextStyle(color = lin.text, fontSize = LinNasType.BODY.sp),
                        cursorBrush = SolidColor(lin.primary),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PillButton(
                        text = stringResource(R.string.action_cancel),
                        primary = false,
                        enabled = true,
                        modifier = Modifier.weight(1f),
                        onClick = onCancel,
                    )
                    PillButton(
                        text = stringResource(R.string.action_save),
                        primary = true,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        onClick = onSave,
                    )
                }
            }
        }
    }

    @Composable
    private fun AvatarCard(
        p: ServerProfile,
        busy: Boolean,
        onPickLibrary: () -> Unit,
        onPickLocal: () -> Unit,
        onReset: () -> Unit,
    ) {
        SubCard {
            Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(
                        text = stringResource(R.string.profile_avatar_pick),
                        primary = false,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        onClick = onPickLibrary,
                    )
                    PillButton(
                        text = stringResource(R.string.profile_avatar_local),
                        primary = false,
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                        onClick = onPickLocal,
                    )
                }
                if (p.hasAvatar) {
                    Spacer(Modifier.height(8.dp))
                    PillButton(
                        text = stringResource(R.string.profile_avatar_reset),
                        primary = false,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth(),
                        danger = true,
                        onClick = onReset,
                    )
                }
            }
        }
    }

    @Composable
    private fun AccountCard(
        p: ServerProfile,
        roleText: String,
        onChangePassword: () -> Unit,
    ) {
        val lin = LocalLinNasColors.current
        SubCard {
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                SubKV(stringResource(R.string.profile_user_row), p.username.ifBlank { "—" })
                DividerLine()
                SubKV(stringResource(R.string.profile_role_row), roleText)
                DividerLine()
                SubKV(
                    stringResource(R.string.profile_avatar_row),
                    stringResource(
                        if (p.hasAvatar) R.string.profile_avatar_on else R.string.profile_avatar_off,
                    ),
                )
                if (p.mustChangePassword) {
                    DividerLine()
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clickable(onClick = onChangePassword)
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.profile_need_pwd),
                            color = lin.danger,
                            fontSize = LinNasType.BODY_SMALL.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            stringResource(R.string.profile_go_change),
                            color = lin.danger,
                            fontSize = LinNasType.CAPTION.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Icon(
                            painterResource(R.drawable.ic_chevron),
                            contentDescription = null,
                            tint = lin.danger,
                            modifier = Modifier.padding(start = 4.dp).size(14.dp),
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun QuickEntries(
        isAdmin: Boolean,
        onDevices: () -> Unit,
        onAudit: () -> Unit,
        onSettings: () -> Unit,
    ) {
        SubCard {
            Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                SubRow(
                    iconRes = R.drawable.ic_devices,
                    title = stringResource(R.string.devices_title),
                    subtitle = stringResource(R.string.profile_quick_devices_sub),
                    card = false,
                    onClick = onDevices,
                )
                DividerLine()
                if (isAdmin) {
                    SubRow(
                        iconRes = R.drawable.ic_list,
                        title = stringResource(R.string.audit_title),
                        subtitle = stringResource(R.string.profile_quick_audit_sub),
                        card = false,
                        onClick = onAudit,
                    )
                    DividerLine()
                }
                SubRow(
                    iconRes = R.drawable.ic_theme,
                    title = stringResource(R.string.profile_quick_settings),
                    subtitle = stringResource(R.string.profile_quick_settings_sub),
                    card = false,
                    onClick = onSettings,
                )
            }
        }
    }

    @Composable
    private fun SelfServiceGrid(
        isAdmin: Boolean,
        onPassword: () -> Unit,
        onSessions: () -> Unit,
        onDevices: () -> Unit,
        onSecurity: () -> Unit,
        onAudit: () -> Unit,
        onUsers: () -> Unit,
    ) {
        val items = buildList {
            add(ProfileActionTile(R.drawable.ic_key, getString(R.string.profile_password), getString(R.string.profile_op_password_sub), onPassword))
            add(ProfileActionTile(R.drawable.ic_session, getString(R.string.profile_sessions), getString(R.string.profile_op_sessions_sub), onSessions))
            add(ProfileActionTile(R.drawable.ic_devices, getString(R.string.devices_title), getString(R.string.profile_op_devices_sub), onDevices))
            add(ProfileActionTile(R.drawable.ic_shield, getString(R.string.profile_op_security), getString(R.string.profile_op_security_sub), onSecurity))
            if (isAdmin) {
                add(ProfileActionTile(R.drawable.ic_list, getString(R.string.audit_title), getString(R.string.profile_op_audit_sub), onAudit))
                add(ProfileActionTile(R.drawable.ic_users, getString(R.string.profile_users), getString(R.string.profile_op_users_sub), onUsers))
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items.chunked(2).forEach { pair ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    pair.forEach { tile ->
                        ActionTile(
                            iconRes = tile.iconRes,
                            title = tile.title,
                            subtitle = tile.subtitle,
                            modifier = Modifier.weight(1f),
                            onClick = tile.onClick,
                        )
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
    }

    @Composable
    private fun ActionTile(
        iconRes: Int,
        title: String,
        subtitle: String,
        modifier: Modifier = Modifier,
        onClick: () -> Unit,
    ) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        val shape = RoundedCornerShape(16.dp)
        val source = rememberPressSource()
        Column(
            modifier
                .linCardShadow(shape)
                .clip(shape)
                .linPressScale(source, pressedScale = 0.97f, pressedAlpha = 0.9f)
                .clickable(
                    interactionSource = source,
                    indication = null,
                ) {
                    Haptics.tap(view)
                    onClick()
                }
                .background(linCardBackground())
                .border(1.dp, lin.outline.copy(alpha = 0.55f), shape)
                .padding(12.dp),
        ) {
            Row(
                Modifier.size(34.dp).clip(RoundedCornerShape(10.dp))
                    .background(
                        Brush.verticalGradient(
                            listOf(lin.primary.copy(alpha = 0.20f), lin.primary.copy(alpha = 0.10f)),
                        ),
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    painterResource(iconRes),
                    contentDescription = null,
                    tint = lin.primary,
                    modifier = Modifier.size(17.dp),
                )
            }
            Text(
                title,
                color = lin.text,
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 10.dp),
            )
            Text(
                subtitle,
                color = lin.textDim,
                fontSize = LinNasType.CAPTION.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }

    @Composable
    private fun PillButton(
        text: String,
        primary: Boolean,
        enabled: Boolean,
        modifier: Modifier = Modifier,
        danger: Boolean = false,
        onClick: () -> Unit,
    ) {
        val lin = LocalLinNasColors.current
        val view = LocalView.current
        val source = rememberPressSource()
        val tint = when {
            danger -> lin.danger
            primary -> lin.primary
            else -> lin.text
        }
        val bg = when {
            danger -> lin.danger.copy(alpha = 0.10f)
            primary -> lin.primary.copy(alpha = 0.18f)
            else -> lin.surfaceHigh
        }
        Box(
            modifier
                .heightIn(min = 46.dp)
                .clip(RoundedCornerShape(12.dp))
                .linPressScale(source, pressedScale = 0.97f, pressedAlpha = 0.88f)
                .clickable(
                    enabled = enabled,
                    interactionSource = source,
                    indication = null,
                ) {
                    Haptics.tap(view)
                    onClick()
                }
                .background(bg)
                .padding(horizontal = 10.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text,
                color = if (enabled) tint else tint.copy(alpha = 0.45f),
                fontSize = LinNasType.BODY_SMALL.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }

    @Composable
    private fun TagChip(text: String, tint: Color, dot: Boolean = false) {
        Row(
            Modifier.clip(RoundedCornerShape(999.dp)).background(tint.copy(alpha = 0.14f))
                .padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (dot) {
                Box(Modifier.size(5.dp).clip(CircleShape).background(tint))
                Spacer(Modifier.width(4.dp))
            }
            Text(text, color = tint, fontSize = LinNasType.OVERLINE.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }

    @Composable
    private fun DividerLine() {
        Box(
            Modifier.fillMaxWidth().height(1.dp)
                .background(LocalLinNasColors.current.outline.copy(alpha = 0.55f)),
        )
    }

    @Composable
    private fun AvatarPicker() {
        val libs = remember { mutableStateOf<List<Library>>(emptyList()) }
        androidx.compose.runtime.LaunchedEffect(Unit) {
            libs.value = withContext(Dispatchers.IO) { client.libs() }
        }
        val state = remember {
            DirBrowserState(
                title = getString(R.string.profile_avatar_pick),
                primaryLabel = getString(R.string.profile_pick_primary),
                cancelLabel = getString(R.string.action_cancel),
                crumbText = { it.ifBlank { getString(R.string.me_server_title) } },
                loader = { path ->
                    withContext(Dispatchers.IO) {
                        if (path.isBlank()) {
                            libs.value.map { DirEntry(it.name, "/" + it.id, true) }
                        } else {
                            val r = client.ls(path)
                            buildList {
                                r.entries.filter { it.isDir }.forEach {
                                    add(DirEntry(it.name, path.trimEnd('/') + "/" + it.name, true))
                                }
                                r.entries.filter { !it.isDir && isImageName(it.name) }.forEach {
                                    add(DirEntry(it.name, path.trimEnd('/') + "/" + it.name, false, pickOnClick = true))
                                }
                            }
                        }
                    }
                },
                onPrimary = { _, picked ->
                    val v = picked.firstOrNull() ?: return@DirBrowserState getString(R.string.profile_pick_none)
                    pickerOpen.value = false
                    loadCropSource(v)
                    null
                },
                upEntry = { path ->
                    if (path.isBlank() || path.count { it == '/' } <= 1) null
                    else {
                        val i = path.lastIndexOf('/')
                        val parent = path.substring(0, i)
                        DirEntry(getString(R.string.vault_up_level), parent, true)
                    }
                },
            )
        }
        DirBrowserSheet(state) { pickerOpen.value = false }
    }

    @Composable
    private fun CropDialog(source: Bitmap) {
        val lin = LocalLinNasColors.current
        val zoom = cropZoom.value
        val cropped = remember(source, zoom) { centerCrop(source, zoom) }
        Dialog(onDismissRequest = { cropSource.value = null }) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(LinNasRadius.LG.dp))
                    .background(lin.surface).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    stringResource(R.string.profile_crop_title),
                    fontSize = LinNasType.SUBTITLE.sp,
                    fontWeight = FontWeight.Bold,
                    color = lin.text,
                    maxLines = 1,
                )
                Spacer(Modifier.height(12.dp))
                Image(
                    bitmap = cropped.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.size(240.dp).clip(RoundedCornerShape(LinNasRadius.SM.dp)),
                    contentScale = ContentScale.Crop,
                )
                Spacer(Modifier.height(8.dp))
                androidx.compose.material3.Slider(
                    value = zoom,
                    onValueChange = { cropZoom.value = it },
                    valueRange = 1f..3f,
                )
                Text(
                    stringResource(R.string.profile_zoom) + " " + zoom.format1() + "×",
                    fontSize = LinNasType.CAPTION.sp,
                    color = lin.textDim,
                )
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(
                        text = stringResource(R.string.action_cancel),
                        primary = false,
                        enabled = true,
                        modifier = Modifier.weight(1f),
                        onClick = { cropSource.value = null },
                    )
                    PillButton(
                        text = stringResource(R.string.profile_crop_confirm),
                        primary = true,
                        enabled = !busy.value,
                        modifier = Modifier.weight(1f),
                        onClick = { uploadCrop(cropped) },
                    )
                }
            }
        }
    }
}

private data class ProfileActionTile(
    val iconRes: Int,
    val title: String,
    val subtitle: String,
    val onClick: () -> Unit,
)

private fun isImageName(name: String): Boolean =
    listOf(".jpg", ".jpeg", ".png", ".gif", ".webp", ".bmp").any { name.endsWith(it, ignoreCase = true) }

/** 居中取最大正方形并缩到 256×256，避免把整张宽图拉伸变形。 */
private fun centerCrop(src: Bitmap, zoom: Float): Bitmap {
    val side = (minOf(src.width, src.height) / zoom.coerceIn(1f, 3f)).toInt().coerceAtLeast(1)
    val x = (src.width - side) / 2
    val y = (src.height - side) / 2
    return Bitmap.createScaledBitmap(Bitmap.createBitmap(src, x, y, side, side), 256, 256, true)
}

private fun Float.format1(): String = String.format(java.util.Locale.getDefault(), "%.1f", this)