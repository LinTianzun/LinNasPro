package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.SubEmpty
import com.linnaspro.app.ui.common.SubLoading
import com.linnaspro.app.ui.common.SubRow
import com.linnaspro.app.ui.common.SubSection
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.FormAction
import com.linnaspro.app.ui.sheet.FormActionStyle
import com.linnaspro.app.ui.sheet.FormField
import com.linnaspro.app.ui.sheet.FormSheet
import com.linnaspro.app.ui.sheet.FormSheetState
import com.linnaspro.app.ui.sheet.SheetHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** v1.7.0 用户管理(仅管理员):新建 / 改角色与密码 / 删除。v6 重绘为 Compose 正文。 */
class UserAdminActivity : ScreenScaffold() {

    private val ROLE_CODES = listOf("user", "admin", "viewer")

    private val usersState = mutableStateOf<List<ServerUser>>(emptyList())
    private val loadingState = mutableStateOf(true)
    private val errorState = mutableStateOf<String?>(null)

    private val sheets = SheetHost(this)

    // Activity 属性初始化早于 Context 挂载,故用 lazy 在首次使用时再取词条。
    private val ROLE_LABELS by lazy {
        listOf(
            getString(R.string.user_role_user),
            getString(R.string.user_role_admin),
            getString(R.string.user_role_viewer),
        )
    }

    override fun title() = getString(R.string.user_title)

    override fun onCreateScreen() {
        addHeaderAction(getString(R.string.action_new)) { showCreate() }
        addHeaderAction(getString(R.string.action_refresh)) { load() }
        composeScreen { UsersBody() }
        load()
    }

    /** 服务端角色码 → 本地化角色名。 */
    private fun roleText(role: String): String = when (role) {
        "admin" -> getString(R.string.user_role_admin)
        "viewer" -> getString(R.string.user_role_viewer)
        else -> getString(R.string.user_role_user)
    }

    private fun load() {
        loadingState.value = true
        errorState.value = null
        lifecycleScope.launch {
            val list = try {
                withContext(Dispatchers.IO) { client.users() }
            } catch (e: Exception) {
                errorState.value = ErrorText.friendlyText(applicationContext, e, R.string.user_read_failed_body)
                loadingState.value = false
                return@launch
            }
            usersState.value = list
            loadingState.value = false
        }
    }

    @Composable
    private fun UsersBody() {
        val users = usersState.value
        val loading = loadingState.value
        val error = errorState.value
        SubColumn {
            when {
                loading && users.isEmpty() -> SubLoading()
                error != null -> SubEmpty(getString(R.string.read_failed_title), error)
                users.isEmpty() -> SubEmpty(getString(R.string.user_empty), getString(R.string.user_empty_hint))
                else -> {
                    val admins = users.filter { it.role == "admin" }
                    val normal = users.filter { it.role != "admin" }
                    if (admins.isNotEmpty()) {
                        SubSection(getString(R.string.user_section_admin))
                        admins.forEach { UserRow(it) }
                    }
                    if (normal.isNotEmpty()) {
                        SubSection(getString(R.string.user_section_normal))
                        normal.forEach { UserRow(it) }
                    }
                    SubSection(getString(R.string.user_hint, users.size))
                }
            }
        }
    }

    @Composable
    private fun UserRow(u: ServerUser) {
        val c = LocalLinNasColors.current
        val status = if (u.disabled) getString(R.string.state_disabled)
        else if (u.mustChangePassword) getString(R.string.user_pending_password)
        else roleText(u.role)
        SubRow(
            iconRes = if (u.role == "admin") R.drawable.ic_lock else R.drawable.ic_user,
            title = u.displayName.ifBlank { u.username },
            subtitle = "@${u.username}  ·  ID ${u.id}  ·  ${roleText(u.role)}",
            trailing = status,
            tint = if (u.disabled) c.textDim else c.primary,
            onClick = { showEdit(u) },
            onLongClick = { confirmDelete(u) },
        )
    }

    private fun showCreate() {
        sheets.show {
            FormSheet(
                FormSheetState(
                    title = getString(R.string.user_create_title),
                    fields = listOf(
                        FormField(hint = getString(R.string.user_username), required = true, requiredError = getString(R.string.user_required)),
                        FormField(hint = getString(R.string.user_password), password = true, required = true, requiredError = getString(R.string.user_required)),
                    ),
                    // 角色用分段选择,避免手打 admin/user/viewer 出错
                    segments = ROLE_LABELS,
                    selectedSegment = ROLE_CODES.indexOf("user"),
                    actions = listOf(
                        FormAction(getString(R.string.user_create), FormActionStyle.Primary) { values, segment ->
                            val u = values[0]
                            val p = values[1]
                            lifecycleScope.launch {
                                try {
                                    withContext(Dispatchers.IO) { client.createUser(u, p, ROLE_CODES[segment]) }
                                    toast(getString(R.string.user_created, u))
                                    load()
                                } catch (e: Exception) {
                                    toast(getString(R.string.create_failed, ErrorText.reason(applicationContext, e)))
                                }
                            }
                        },
                        FormAction(getString(R.string.action_cancel), FormActionStyle.Tonal) { _, _ -> sheets.dismiss() },
                    ),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun showEdit(u: ServerUser) {
        sheets.show {
            FormSheet(
                FormSheetState(
                    title = getString(R.string.user_edit_title, u.username),
                    // 留空表示不改密码
                    fields = listOf(
                        FormField(hint = getString(R.string.user_new_password), password = true),
                    ),
                    segments = ROLE_LABELS,
                    selectedSegment = ROLE_CODES.indexOf(u.role).coerceAtLeast(0),
                    actions = listOf(
                        FormAction(getString(R.string.action_save), FormActionStyle.Primary) { values, segment ->
                            val p = values[0]
                            val r = ROLE_CODES[segment]
                            lifecycleScope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        client.updateUser(u.id, p.takeIf { it.isNotBlank() }, r.takeIf { it.isNotBlank() })
                                    }
                                    toast(getString(R.string.state_saved))
                                    load()
                                } catch (e: Exception) {
                                    toast(getString(R.string.save_failed, ErrorText.reason(applicationContext, e)))
                                }
                            }
                        },
                        FormAction(
                            if (u.disabled) getString(R.string.user_enable) else getString(R.string.user_disable),
                            FormActionStyle.Tonal,
                        ) { _, _ ->
                            lifecycleScope.launch {
                                try {
                                    withContext(Dispatchers.IO) {
                                        client.updateUser(u.id, null, null, !u.disabled)
                                    }
                                    load()
                                } catch (e: Exception) {
                                    toast(getString(R.string.save_failed, ErrorText.reason(applicationContext, e)))
                                }
                            }
                        },
                        FormAction(getString(R.string.action_cancel), FormActionStyle.Tonal) { _, _ -> sheets.dismiss() },
                    ),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    private fun confirmDelete(u: ServerUser) {
        sheets.show {
            ConfirmSheet(
                ConfirmSheetState(
                    title = getString(R.string.user_delete_title),
                    subtitle = getString(R.string.user_delete_body, u.username),
                    confirmLabel = getString(R.string.action_delete),
                    cancelLabel = getString(R.string.action_cancel),
                    destructive = true,
                    onConfirm = {
                        lifecycleScope.launch {
                            try {
                                withContext(Dispatchers.IO) { client.deleteUser(u.id) }
                                toast(getString(R.string.state_deleted))
                                load()
                            } catch (e: Exception) {
                                toast(getString(R.string.delete_failed, ErrorText.reason(applicationContext, e)))
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }
}
