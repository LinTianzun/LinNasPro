@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.linnaspro.app

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil.load
import com.google.android.material.materialswitch.MaterialSwitch
import com.linnaspro.app.backup.BackupConfig
import com.linnaspro.app.space.SpaceNotifyConfig
import com.linnaspro.app.space.SpaceNotifyPermission
import com.linnaspro.app.space.SpaceNotifyScheduler
import com.linnaspro.app.ui.sheet.ActionItem
import com.linnaspro.app.ui.sheet.ActionSheet
import com.linnaspro.app.ui.sheet.ActionSheetState
import com.linnaspro.app.ui.sheet.DirBrowserSheet
import com.linnaspro.app.ui.sheet.DirBrowserState
import com.linnaspro.app.ui.sheet.DirEntry
import com.linnaspro.app.ui.sheet.ConfirmSheet
import com.linnaspro.app.ui.sheet.ConfirmSheetState
import com.linnaspro.app.ui.sheet.FormAction
import com.linnaspro.app.ui.sheet.FormActionStyle
import com.linnaspro.app.ui.sheet.FormSheet
import com.linnaspro.app.ui.sheet.FormSheetState
import com.linnaspro.app.ui.sheet.SheetHost
import com.linnaspro.app.ui.space.SwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

    /** 视频/音频附件交给站内播放器,避免跳系统浏览器。 */
    internal fun SpaceActivity.isPlayable(a: SpaceAttachment): Boolean =
        a.mime.startsWith("video/") || a.mime.startsWith("audio/")

    internal fun SpaceActivity.playAttachment(a: SpaceAttachment) {
        val url = client.spaceAttachmentUrl(a.id)
        startActivity(Intent(this, PlayerActivity::class.java).apply {
            putExtra(PlayerActivity.EXTRA_URL, url)
            putExtra(PlayerActivity.EXTRA_TITLE, a.name)
            // PlayerActivity 直接把 http(s) 地址当作播放源;同时作为续播键。
            putExtra(PlayerActivity.EXTRA_VPATH, url)
        })
    }

    internal fun SpaceActivity.openExternally(a: SpaceAttachment) {
        try {
            // 外部应用无法自定义请求头,只能把令牌拼进这一次性 URL(不外传、不复制)。
            startActivity(
                Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse(client.spaceAttachmentUrl(a.id, withToken = true)),
                ),
            )
        } catch (_: ActivityNotFoundException) {
            toast(getString(R.string.ui_no_app_can_open_this))
        }
    }

    internal fun SpaceActivity.showAttachmentActions(a: SpaceAttachment) {
        sheets.show {
            ActionSheet(
                state = ActionSheetState(
                    title = a.name,
                    subtitle = fmtSize(a.size),
                    items = listOf(
                        ActionItem(getString(R.string.ui_download_to_phone), iconRes = R.drawable.ic_download) {
                            Downloads.enqueue(
                                this@showAttachmentActions,
                                client.spaceAttachmentUrl(a.id, true),
                                a.name,
                                "LinNasPro/对话空间",
                            )
                            toast(getString(R.string.ui_added_to_the_download_list))
                        },
                        ActionItem(getString(R.string.ui_save_to_library), iconRes = R.drawable.ic_library) {
                            pickLibrary(a)
                        },
                    ),
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun SpaceActivity.pickLibrary(a: SpaceAttachment) {
        lifecycleScope.launch {
            val libs = withContext(Dispatchers.IO) { client.libs() }.filter { !it.readOnly }
            if (libs.isEmpty()) {
                toast(getString(R.string.ui_no_writable_library))
                return@launch
            }
            sheets.show {
                ActionSheet(
                    state = ActionSheetState(
                        title = getString(R.string.ui_save_to_library),
                        subtitle = a.name,
                        items = libs.map { lib ->
                            ActionItem(lib.name, iconRes = R.drawable.ic_library, subtitle = lib.path) {
                                browseDir("/" + lib.id, a)
                            }
                        },
                    ),
                    onDismiss = { sheets.dismiss() },
                )
            }
        }
    }

    /**
     * 选择保存目录(B5):改走统一的 Compose [DirBrowserSheet]。
     *
     * 原实现每进一层就重开一张 ActionSheet,层级深了会连开七八个弹层,没有面包屑、不能回根、
     * 也不能直接在当前目录保存。现在与保险箱 / 存储库选择器共用同一套目录浏览体验。
     */
    internal fun SpaceActivity.browseDir(vpath: String, a: SpaceAttachment) {
        sheets.show {
            DirBrowserSheet(
                state = DirBrowserState(
                    title = getString(R.string.ui_choose_the_save_folder),
                    subtitle = a.name,
                    primaryLabel = getString(R.string.ui_save_to_current_folder),
                    cancelLabel = getString(R.string.action_cancel),
                    crumbText = { dir -> dir.ifBlank { "/" } },
                    rootEntry = DirEntry(label = getString(R.string.ft_root_dir), path = "/"),
                    upEntry = { dir ->
                        val trimmed = dir.trimEnd('/')
                        if (trimmed.count { it == '/' } <= 1) null
                        else DirEntry(
                            label = getString(R.string.ui_up_one_level),
                            path = trimmed.substringBeforeLast('/').ifBlank { "/" },
                        )
                    },
                    loader = { dir ->
                        try {
                            withContext(Dispatchers.IO) { client.ls(dir) }
                                .entries
                                .filter { it.isDir }
                                .map { entry ->
                                    val child = if (dir.endsWith("/")) dir + entry.name else "$dir/${entry.name}"
                                    DirEntry(label = entry.name, path = child)
                                }
                        } catch (_: Exception) {
                            emptyList()
                        }
                    },
                    onPrimary = { path, _ ->
                        sheets.dismiss()
                        doSave(a, path)
                        null
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun SpaceActivity.doSave(a: SpaceAttachment, vpath: String) {
        lifecycleScope.launch {
            try {
                val name = withContext(Dispatchers.IO) { client.spaceSaveAttachment(a.id, vpath) }
                toast("已保存为 $name")
            } catch (e: Exception) {
                toast("保存失败：${e.message}")
            }
        }
    }

    internal fun SpaceActivity.showManage() {
        lifecycleScope.launch {
            try {
                val status = withContext(Dispatchers.IO) { client.spaceStatus() }
                val retention = if (status.retentionDays > 0) "${status.retentionDays} 天" else getString(R.string.ui_don_t_delete_automatically)
                val summary = "${status.messageCount} 条消息\n" +
                    "附件 ${fmtSize(status.attachmentBytes)} / ${fmtSize(status.quotaBytes)}\n" +
                    "单文件上限 ${fmtSize(status.maxFileBytes)} · 保留期 $retention"
                val actions = mutableListOf<FormAction>()
                if (ServerConfig.sessionRole != "viewer") {
                    actions += FormAction(
                        label = getString(R.string.ui_clear_this_account_s_space),
                        style = FormActionStyle.Danger,
                    ) { _, _ -> confirmCleanup() }
                }
                actions += FormAction(label = getString(R.string.action_close), style = FormActionStyle.Tonal) { _, _ ->
                    sheets.dismiss()
                }
                sheets.show {
                    FormSheet(
                        state = FormSheetState(
                            title = getString(R.string.ui_space_management),
                            subtitle = summary,
                            extra = {
                                // 通知开关从设置页移到这里:只影响本机后台提醒,与空间数据无关。
                                SwitchRow(
                                    title = getString(R.string.ui_background_new_message_notification),
                                    subtitle = getString(R.string.ui_check_for_new_messages_every),
                                    checked = SpaceNotifyConfig.enabled(this@showManage),
                                    onCheckedChange = { checked ->
                                        SpaceNotifyConfig.setEnabled(this@showManage, checked)
                                        if (checked) {
                                            SpaceNotifyPermission.requestIfNeeded(this@showManage)
                                            SpaceNotifyScheduler.schedule(this@showManage)
                                        } else {
                                            SpaceNotifyScheduler.cancel(this@showManage)
                                        }
                                        toast(
                                            if (checked) getString(R.string.ui_space_notifications_turned_on)
                                            else getString(R.string.ui_space_notifications_turned_off),
                                        )
                                    },
                                )
                            },
                            actions = actions,
                        ),
                        onDismiss = { sheets.dismiss() },
                    )
                }
            } catch (e: Exception) {
                toast("读取空间占用失败：${e.message}")
            }
        }
    }

    internal fun SpaceActivity.confirmCleanup() {
        sheets.show {
            ConfirmSheet(
                state = ConfirmSheetState(
                    title = getString(R.string.ui_permanently_clear_the_space),
                    subtitle = getString(R.string.ui_all_messages_and_attachments_of),
                    confirmLabel = getString(R.string.ui_delete_permanently_2),
                    cancelLabel = getString(R.string.action_cancel),
                    destructive = true,
                    onConfirm = {
                        lifecycleScope.launch {
                            sending = true
                            try {
                                val result = withContext(Dispatchers.IO) { client.spaceCleanup(true) }
                                messages.clear()
                                pending.clear()
                                clearReply()
                                cursor = 0L
                                reportedSeq = 0L
                                loaded = true
                                render()
                                toast("已删除 ${result.deletedMessages} 条消息，释放 ${fmtSize(result.freedBytes)}")
                            } catch (e: Exception) {
                                toast("清理失败：${e.message}")
                            } finally {
                                sending = false
                            }
                        }
                    },
                ),
                onDismiss = { sheets.dismiss() },
            )
        }
    }

    internal fun SpaceActivity.showProgress(name: String, ratio: Float) {
        progressRow.visibility = View.VISIBLE
        progressText.text = "正在上传 $name"
        progressBar.progress = (ratio.coerceIn(0f, 1f) * 1000).toInt()
    }

    internal fun SpaceActivity.hideProgress() {
        progressRow.visibility = View.GONE
        progressBar.progress = 0
        progressText.text = ""
    }
