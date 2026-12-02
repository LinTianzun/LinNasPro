package com.linnaspro.app

import android.widget.EditText
import android.widget.LinearLayout
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** v1.7.0 用户管理(仅管理员):新建 / 改角色与密码 / 删除。 */
class UserAdminActivity : ScreenScaffold() {

    private val ROLE_CODES = listOf("user", "admin", "viewer")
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
        load()
    }

    private fun load() {
        clearContent()
        addLoading()
        lifecycleScope.launch {
            val list = try {
                withContext(Dispatchers.IO) { client.users() }
            } catch (e: Exception) {
                clearContent()
                addEmptyState(getString(R.string.read_failed_title), e.message ?: getString(R.string.user_read_failed_body))
                return@launch
            }
            clearContent()
            if (list.isEmpty()) {
                addEmptyState(getString(R.string.user_empty), getString(R.string.user_empty_hint))
                return@launch
            }

            val admins = list.filter { it.role == "admin" }
            val normal = list.filter { it.role != "admin" }

            if (admins.isNotEmpty()) {
                addSectionHeader(getString(R.string.user_section_admin))
                for (u in admins) addUserRow(u)
            }
            if (normal.isNotEmpty()) {
                addSectionHeader(getString(R.string.user_section_normal))
                for (u in normal) addUserRow(u)
            }
            addText(getString(R.string.user_hint, list.size))
        }
    }

    /** 一条用户卡片行。 */
    private fun addUserRow(u: ServerUser) {
        val status = when {
            u.disabled -> getString(R.string.state_disabled)
            else -> roleLabel(u.role)
        }
        addIconRow(
            iconRes = if (u.role == "admin") R.drawable.ic_lock else R.drawable.ic_user,
            title = u.username,
            subtitle = "ID ${u.id}  ·  ${roleLabel(u.role)}",
            value = status,
            tintAttr = if (u.disabled) R.attr.lTextDim else R.attr.lPrimary,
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
