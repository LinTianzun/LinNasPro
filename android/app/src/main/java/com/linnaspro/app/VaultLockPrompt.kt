// media3 的 @UnstableApi 是 Java 的 @RequiresOptIn:编译期由下面的 @file:OptIn 约束,
// 而 lint 的 UnsafeOptInUsageError 只认 Java 注解,故在同一文件显式抑制,避免 50 条假错误。
@file:OptIn(androidx.media3.common.util.UnstableApi::class)
@file:Suppress("UnsafeOptInUsageError")

package com.linnaspro.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.backup.BackupConfig
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.DirBrowserSheet
import com.linnaspro.app.ui.sheet.DirBrowserState
import com.linnaspro.app.ui.sheet.DirEntry
import com.linnaspro.app.ui.sheet.FormAction
import com.linnaspro.app.ui.sheet.FormActionStyle
import com.linnaspro.app.ui.sheet.FormField
import com.linnaspro.app.ui.sheet.FormSheet
import com.linnaspro.app.ui.sheet.FormSheetState
import com.linnaspro.app.ui.sheet.InfoRow
import com.linnaspro.app.ui.sheet.InfoSection
import com.linnaspro.app.ui.sheet.InfoSheet
import com.linnaspro.app.ui.sheet.InfoSheetState
import com.linnaspro.app.ui.sheet.InputSheet
import com.linnaspro.app.ui.sheet.InputSheetState
import com.linnaspro.app.ui.sheet.ListSheet
import com.linnaspro.app.ui.sheet.ListSheetRow
import com.linnaspro.app.ui.sheet.ListSheetSection
import com.linnaspro.app.ui.sheet.ListSheetState
import com.linnaspro.app.ui.sheet.SheetHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.vault.OrderedVaultItem
import com.linnaspro.app.ui.vault.VaultItem
import com.linnaspro.app.ui.vault.VaultScreen
import com.linnaspro.app.ui.vault.VaultSeriesItem
import com.linnaspro.app.ui.vault.VaultUiState
import kotlinx.coroutines.withContext
import java.io.File

// 由 VaultActivity.kt 拆出：全部为 `internal fun VaultActivity.xxx()` 扩展函数。

// 由 VaultActivity.kt 拆出：全部为 `internal fun VaultActivity.xxx()` 扩展函数，主文件只保留状态与页面骨架。
    internal fun VaultActivity.promptSetup() {
        sheets.show {
            FormSheet(
                state = FormSheetState(
                    title = getString(R.string.vault_create_title),
                    subtitle = getString(R.string.vault_create_hint),
                    fields = listOf(
                        FormField(getString(R.string.label_password), password = true),
                        FormField(getString(R.string.label_password_again), password = true),
                    ),
                    validate = { values, _ ->
                        if (values[0].length < 4 || values[0] != values[1]) {
                            getString(R.string.vault_password_mismatch)
                        } else {
                            null
                        }
                    },
                    actions = listOf(
                        FormAction(getString(R.string.action_create), FormActionStyle.Primary) { values, _ ->
                            val a = values[0]
                            lifecycleScope.launch {
                                try {
                                    withContext(Dispatchers.IO) { client.vaultSetup(a) }
                                } catch (e: Exception) {
                                    toast(getString(R.string.vault_create_failed, e.message ?: ""))
                                    return@launch
                                }
                                // 创建成功后直接用刚设置的密码换 token 进入已解锁状态,
                                // 不再「创建完又让用户输一次刚设置的密码」。
                                sheets.dismiss()
                                val tok = try { withContext(Dispatchers.IO) { client.vaultUnlock(a) } } catch (_: Exception) { "" }
                                if (tok.isNotBlank()) {
                                    vt = tok
                                    VaultSession.unlock(this@promptSetup, tok)
                                    ui.hint = getString(R.string.vault_unlocked_hint)
                                    showUnlocked()
                                    loadList()
                                    toast(getString(R.string.vault_created))
                                } else {
                                    // 极端情况(换 token 网络失败):保险箱已创建,退回手动解锁流程。
                                    toast(getString(R.string.vault_created_unlock))
                                    promptUnlock()
                                }
                            }
                        },
                        FormAction(getString(R.string.action_cancel)) { _, _ ->
                            sheets.dismiss()
                            finish()
                        },
                    ),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun VaultActivity.withVaultToken(action: (String) -> Unit) {
        val cur = vt
        if (!cur.isNullOrBlank()) { action(cur); return }
        val saved = BiometricGate.loadSecret(this, vaultPwKey())
        if (saved.isNullOrBlank()) {
            pendingTokenAction = action
            promptUnlock()
            return
        }
        lifecycleScope.launch {
            val tok = try {
                withContext(Dispatchers.IO) { client.vaultUnlock(saved) }
            } catch (_: Exception) { "" }
            if (tok.isNotBlank()) {
                vt = tok
                VaultSession.unlock(this@withVaultToken, tok)
                showUnlocked()
                loadList()
                action(tok)
            } else {
                pendingTokenAction = action
                promptUnlock()
            }
        }
    }

    internal fun VaultActivity.promptUnlock() {
        showLocked()
        if (bioAvailable()) {
            bioUnlockThenFallBack()
        } else {
            showPasswordSheet()
        }
    }

    internal fun VaultActivity.bioAvailable(): Boolean =
        BiometricGate.isEnabled(this) && BiometricGate.canUse(this)

    internal fun VaultActivity.bioUnlockAvailable(): Boolean =
        bioAvailable() && BiometricGate.hasSecret(this, vaultPwKey())

    internal fun VaultActivity.showPasswordSheet(error: String? = null) {
        val bio = bioUnlockAvailable()
        val actions = mutableListOf<FormAction>()
        if (bio) {
            actions += FormAction(
                getString(R.string.vault_bio_unlock),
                FormActionStyle.Tonal,
                R.drawable.ic_login_fingerprint,
            ) { _, _ ->
                sheets.dismiss()
                bioUnlockThenFallBack()
            }
        }
        actions += FormAction(getString(R.string.action_unlock), FormActionStyle.Primary) { values, _ ->
            unlockWithPassword(values[0], viaBio = false, close = { sheets.dismiss() }) { msg ->
                // 密码不对:重开弹层并带上错误提示(旧实现是把错误挂在输入框上)
                toast(msg)
                showPasswordSheet(msg)
            }
        }
        actions += FormAction(getString(R.string.action_cancel)) { _, _ ->
            sheets.dismiss()
            finish()
        }
        sheets.show {
            FormSheet(
                state = FormSheetState(
                    title = getString(R.string.vault_unlock_title),
                    subtitle = if (bio) {
                        getString(R.string.vault_unlock_hint) + " · " + getString(R.string.vault_bio_unlock_hint)
                    } else {
                        getString(R.string.vault_unlock_hint)
                    },
                    fields = listOf(FormField(getString(R.string.vault_password_label), password = true)),
                    actions = actions,
                    errorText = error,
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun VaultActivity.unlockWithPassword(
        pw: String,
        viaBio: Boolean,
        close: (() -> Unit)? = null,
        onError: (String) -> Unit,
    ) {
        lifecycleScope.launch {
            try {
                val tok = withContext(Dispatchers.IO) { client.vaultUnlock(pw) }
                if (tok.isBlank()) { onError(getString(R.string.vault_wrong_password)); return@launch }
                vt = tok
                // 只要设置里开着生物识别就自动保存密码,下次进保险箱直接弹指纹,
                // 用户不必再勾选任何开关;保存失败只影响指纹入口,不影响本次解锁。
                if (bioAvailable() &&
                    !BiometricGate.saveSecret(this@unlockWithPassword, vaultPwKey(), pw)
                ) {
                    Log.w(VaultActivity.TAG, "自动保存指纹解锁密码失败,下次进入仍需输入密码")
                }
                VaultSession.unlock(this@unlockWithPassword, tok)
                // 解锁成功后自动关闭密码输入弹层,避免停留在已解锁页面上。
                close?.invoke()
                ui.hint = getString(if (viaBio) R.string.vault_unlocked_bio_hint else R.string.vault_unlocked_hint)
                showUnlocked()
                loadList()
                pendingTokenAction?.let { act ->
                    pendingTokenAction = null
                    act(tok)
                }
            } catch (e: Exception) {
                onError(getString(if (viaBio) R.string.vault_bio_unlock_failed else R.string.vault_unlock_failed, e.message ?: ""))
            }
        }
    }

    internal fun VaultActivity.bioUnlockThenFallBack() {
        val saved = BiometricGate.loadSecret(this, vaultPwKey())
        if (saved.isNullOrBlank()) { showPasswordSheet(); return }
        BiometricGate.authenticate(
            this, getString(R.string.vault_bio_title), getString(R.string.vault_bio_hint),
            onSuccess = {
                unlockWithPassword(saved, viaBio = true) { msg -> toast(msg) }
            },
            onFail = { msg ->
                if (msg == BiometricGate.MSG_RETRY) toast(msg) else showPasswordSheet()
            },
        )
    }

    internal fun VaultActivity.lockNow() {
        val token = vt ?: return
        // 评审 P1:锁定前必须先掐掉本页所有在飞的保险箱任务(下载 / 导入 / 导出 / 批量)。
        // 它们的闭包里已经捕获了 vt,不取消就会在「已锁定」之后继续解密、继续往磁盘写明文。
        lifecycleScope.coroutineContext.cancelChildren()
        vt = null
        vaultPath = ""
        VaultSession.lock()
        vaultEntries.clear()
        ui.items = emptyList()
        ui.empty = false
        ui.selection = emptySet()
        // 重新解锁后又是最外层「存储库总览」。
        ui.overview = true
        ui.roots = emptyList()
        ui.rootName = ""
        // 临时明文目录(vault_dl:下载/导出中转)必须一起清掉,否则锁定后文件仍躺在缓存目录里。
        runCatching { File(cacheDir, "vault_dl").deleteRecursively() }
        // 手动锁定只清会话,不清已保存的指纹密码:重进保险箱仍可自动弹指纹。
        // 真正要清理的是「改密码」和「设置里关闭生物识别」两条路径。
        showLocked()
        promptUnlock()
        // 本地状态先落定,服务端会话作废走异步,失败也不影响本地已锁定。
        lifecycleScope.launch {
            try { withContext(Dispatchers.IO) { client.vaultLock(token) } } catch (_: Exception) { }
        }
    }
