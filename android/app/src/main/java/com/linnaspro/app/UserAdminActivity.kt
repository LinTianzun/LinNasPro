package com.linnaspro.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.common.SubColumn
import com.linnaspro.app.ui.common.SubEmpty
import com.linnaspro.app.ui.common.SubLoading
import com.linnaspro.app.ui.common.SubRow
import com.linnaspro.app.ui.common.SubSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** v1.7.0 用户管理(仅管理员):新建 / 改角色与密码 / 删除。v6 重绘为 Compose 正文。 */
class UserAdminActivity : ScreenScaffold() {

    private val ROLE_CODES = listOf("user", "admin", "viewer")

    private val usersState = mutableStateOf<List<ServerUser>>(emptyList())
    private val loadingState = mutableStateOf(true)
    private val errorState = mutableStateOf<String?>(null)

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
                errorState.value = e.message ?: getString(R.string.user_read_failed_body)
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
        val status = if (u.disabled) getString(R.string.state_disabled) else roleText(u.role)
        SubRow(
            iconRes = if (u.role == "admin") R.drawable.ic_lock else R.drawable.ic_user,
            title = u.username,
            subtitle = "ID ${u.id}  ·  ${roleText(u.role)}",
            trailing = status,
            tint = if (u.disabled) c.textDim else c.primary,
            onClick = { showEdit(u) },
            onLongClick = { confirmDelete(u) },
        )
    }

    private fun showCreate() {
        val sheet = Sheet(this, getString(R.string.user_create_title))
        sheet.input(getString(R.string.user_username))
        sheet.input(getString(R.string.user_password), inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)
        // 角色用分段选择,避免手打 admin/user/viewer 出错
        var role = "user"
        sheet.segmented(ROLE_LABELS, ROLE_CODES.indexOf("user")) { role = ROLE_CODES[it] }
        sheet.primary(getString(R.string.user_create)) {
            val u = sheet.value(0)
            val p = sheet.inputView(1)?.text?.toString().orEmpty()
            if (u.isBlank() || p.isBlank()) {
                sheet.inputView(0)?.error = getString(R.string.user_required)
                toast(getString(R.string.user_required))
                return@primary
            }
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) { client.createUser(u, p, role) }
                    sheet.dismiss()
                    toast(getString(R.string.user_created, u))
                    load()
                } catch (e: Exception) { toast(getString(R.string.create_failed, e.message ?: "")) }
            }
        }
        sheet.tonal(getString(R.string.action_cancel)) { sheet.dismiss() }
        sheet.show()
    }

    private fun showEdit(u: ServerUser) {
        val sheet = Sheet(this, getString(R.string.user_edit_title, u.username))
        sheet.input(getString(R.string.user_new_password), inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD)
        var role = u.role
        sheet.segmented(ROLE_LABELS, ROLE_CODES.indexOf(u.role).coerceAtLeast(0)) { role = ROLE_CODES[it] }
        sheet.primary(getString(R.string.action_save)) {
            val p = sheet.inputView(0)?.text?.toString().orEmpty()
            val r = role
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        client.updateUser(u.id, p.takeIf { it.isNotBlank() }, r.takeIf { it.isNotBlank() })
                    }
                    sheet.dismiss()
                    toast(getString(R.string.state_saved))
                    load()
                } catch (e: Exception) { toast(getString(R.string.save_failed, e.message ?: "")) }
            }
        }
        sheet.tonal(getString(R.string.action_cancel)) { sheet.dismiss() }
        sheet.show()
    }

    private fun confirmDelete(u: ServerUser) {
        val sheet = Sheet(this, getString(R.string.user_delete_title), getString(R.string.user_delete_body, u.username))
        sheet.danger(getString(R.string.action_delete)) {
            sheet.dismiss()
            lifecycleScope.launch {
                try {
                    withContext(Dispatchers.IO) { client.deleteUser(u.id) }
                    toast(getString(R.string.state_deleted))
                    load()
                } catch (e: Exception) { toast(getString(R.string.delete_failed, e.message ?: "")) }
            }
        }
        sheet.tonal(getString(R.string.action_cancel)) { sheet.dismiss() }
        sheet.show()
    }
}
