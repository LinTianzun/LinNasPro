package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LinNasRadius
import com.linnaspro.app.compose.LinNasSpace
import com.linnaspro.app.compose.LinNasType
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.AvatarImage
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.SubLoading
import com.linnaspro.app.ui.common.SubRow
import com.linnaspro.app.ui.common.SubSection
import com.linnaspro.app.ui.sheet.DirBrowserSheet
import com.linnaspro.app.ui.sheet.DirBrowserState
import com.linnaspro.app.ui.sheet.DirEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.ByteArrayOutputStream

/** 个人中心:头像从存储库选图 → 居中裁剪 → 上传;显示名与快捷操作同屏。 */
class ProfileActivity : ScreenScaffold() {
    private val apiClient = LinNasProClient()
    private val profile = mutableStateOf<ServerProfile?>(null)
    private val pickerOpen = mutableStateOf(false)
    private val cropSource = mutableStateOf<Bitmap?>(null)
    private val cropZoom = mutableStateOf(1f)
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
        lifecycleScope.launch {
            try {
                profile.value = withContext(Dispatchers.IO) { apiClient.profile() }
            } catch (e: Exception) {
                Snack.show(ErrorText.friendlyText(applicationContext, e, R.string.read_failed_title))
            }
        }
    }

    private fun roleText(role: String): String = when (role) {
        "admin" -> getString(R.string.profile_role_admin)
        "viewer" -> getString(R.string.profile_role_viewer)
        else -> getString(R.string.profile_role_user)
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
                withContext(Dispatchers.IO) { apiClient.updateDisplayName(name) }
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
                        .url(apiClient.url("/api/raw", mapOf("vpath" to vpath), withToken = true))
                        .build()
                    apiClient.http.newCall(req).execute().use { it.body?.bytes() ?: ByteArray(0) }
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
                withContext(Dispatchers.IO) { apiClient.uploadAvatar(out.toByteArray(), "avatar.jpg") }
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
                withContext(Dispatchers.IO) { apiClient.resetAvatar() }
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
        val lin = LocalLinNasColors.current
        val p = profile.value
        SubColumn {
            if (p == null) {
                SubLoading()
            } else {
                Row(
                    Modifier.fillMaxWidth().padding(vertical = LinNasSpace.rowVertical),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val avatar = if (p.hasAvatar && p.avatarUrl.isNotBlank()) {
                        AvatarImage(apiClient.avatarUrl(p.id, p.avatarVersion))
                    } else {
                        Box(
                            Modifier.size(72.dp).clip(RoundedCornerShape(LinNasRadius.SM.dp)).background(lin.primary),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                (p.displayName.ifBlank { p.username }.ifBlank { "U" }).take(1).uppercase(),
                                color = lin.onPrimary, style = MaterialTheme.typography.titleLarge,
                            )
                        }
                    }
                    avatar
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            p.displayName.ifBlank { p.username },
                            style = MaterialTheme.typography.titleMedium, color = lin.text,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        Text("@${p.username}", style = MaterialTheme.typography.bodySmall, color = lin.textDim)
                        Text(roleText(p.role), style = MaterialTheme.typography.bodySmall, color = lin.textDim)
                    }
                }
                SubSection(stringResource(R.string.profile_avatar_source))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { pickerOpen.value = true }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.profile_avatar_pick), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Button(
                        onClick = { pickLocal.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.profile_avatar_local), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (p.hasAvatar) {
                    OutlinedButton(onClick = { resetAvatar() }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.profile_avatar_reset))
                    }
                }
                OutlinedButton(
                    onClick = {
                        // 打开编辑时带入当前显示名,否则用户以为"改名"是清空重填。
                        draft.value = p.displayName.ifBlank { p.username }
                        editing.value = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.profile_name_edit))
                }
                if (editing.value) {
                    TextField(
                        value = draft.value,
                        onValueChange = { draft.value = it },
                        label = { Text(stringResource(R.string.profile_name_hint)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                    )
                    Button(onClick = { saveName() }, enabled = !busy.value, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.action_save))
                    }
                }

                SubSection(stringResource(R.string.profile_user_row))
                SubRow(R.drawable.ic_user, stringResource(R.string.profile_user_row), trailing = p.username.ifBlank { stringResource(R.string.me_server_title) })
                SubRow(R.drawable.ic_shield, stringResource(R.string.profile_role_row), trailing = roleText(p.role))
                SubRow(
                    R.drawable.ic_image,
                    stringResource(R.string.profile_avatar_row),
                    trailing = stringResource(if (p.hasAvatar) R.string.profile_avatar_on else R.string.profile_avatar_off),
                )

                SubSection(stringResource(R.string.profile_operations))
                SubRow(R.drawable.ic_key, stringResource(R.string.profile_password)) {
                    com.linnaspro.app.ui.settings.ChangePasswordActivity.start(this@ProfileActivity)
                }
                SubRow(R.drawable.ic_session, stringResource(R.string.profile_sessions)) {
                    startActivity(Intent(this@ProfileActivity, SessionsActivity::class.java))
                }
                if (p.role == "admin") {
                    SubRow(R.drawable.ic_users, stringResource(R.string.profile_users)) {
                        startActivity(Intent(this@ProfileActivity, UserAdminActivity::class.java))
                    }
                }
            }
        }
        if (pickerOpen.value) AvatarPicker()
        val source = cropSource.value
        if (source != null) CropDialog(source)
    }

    @Composable
    private fun AvatarPicker() {
        val lin = LocalLinNasColors.current
        val libs = remember { mutableStateOf<List<Library>>(emptyList()) }
        androidx.compose.runtime.LaunchedEffect(Unit) {
            libs.value = withContext(Dispatchers.IO) { apiClient.libs() }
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
                            val r = apiClient.ls(path)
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
        val zoom = cropZoom.value
        val cropped = remember(source, zoom) { centerCrop(source, zoom) }
        Dialog(onDismissRequest = { cropSource.value = null }) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(LinNasRadius.LG.dp)).background(LocalLinNasColors.current.surface)
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.profile_crop_title), style = MaterialTheme.typography.titleMedium, color = LocalLinNasColors.current.text)
                Spacer(Modifier.height(12.dp))
                Image(
                    bitmap = cropped.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.size(240.dp).clip(RoundedCornerShape(LinNasRadius.SM.dp)),
                    contentScale = ContentScale.Crop,
                )
                Spacer(Modifier.height(8.dp))
                Slider(value = zoom, onValueChange = { cropZoom.value = it }, valueRange = 1f..3f)
                Text("${stringResource(R.string.profile_zoom)} ${zoom.format1()}×", style = MaterialTheme.typography.bodySmall, color = LocalLinNasColors.current.textDim)
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { cropSource.value = null }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.action_cancel))
                    }
                    Button(onClick = { uploadCrop(cropped) }, enabled = !busy.value, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.profile_crop_confirm))
                    }
                }
            }
        }
    }
}

private fun isImageName(name: String): Boolean =
    listOf(".jpg", ".jpeg", ".png", ".gif", ".webp", ".bmp").any { name.endsWith(it, ignoreCase = true) }

/** 居中取最大正方形并缩到 256×256,避免把整张宽图拉伸变形。 */
private fun centerCrop(src: Bitmap, zoom: Float): Bitmap {
    val side = (minOf(src.width, src.height) / zoom.coerceIn(1f, 3f)).toInt().coerceAtLeast(1)
    val x = (src.width - side) / 2
    val y = (src.height - side) / 2
    return Bitmap.createScaledBitmap(Bitmap.createBitmap(src, x, y, side, side), 256, 256, true)
}

private fun Float.format1(): String = String.format(java.util.Locale.getDefault(), "%.1f", this)
