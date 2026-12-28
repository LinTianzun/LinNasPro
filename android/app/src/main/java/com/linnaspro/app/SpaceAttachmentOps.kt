@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.linnaspro.app

import com.linnaspro.app.ui.errtext.ErrorText

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.lifecycleScope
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
import com.linnaspro.app.transfer.TransferService
import com.linnaspro.app.ui.space.SwitchRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

/** 附件打开 / 保存 / 管理入口。弹层全部走共享 Compose 弹层(维护 SheetUnification 约定)。 */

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

/**
 * 图片附件交给应用内看图页(ImageActivity):支持缩放/滑动/保存,不再跳系统浏览器。
 * 站内看图走 Coil 的 ImageLoader(基于 SharedHttp.client,带 X-Token 拦截器),URL 不拼令牌:
 * 既符合 B7「令牌一律走请求头」,也避免一次性口令被 URL 日志 / 磁盘缓存 key 记录。
 * 只有交给外部应用的 ACTION_VIEW 才需要 withToken = true(外部无法自定义请求头)。
 */
internal fun SpaceActivity.openImageAttachment(a: SpaceAttachment) {
    val url = client.spaceAttachmentUrl(a)
    ImageActivity.start(
        this,
        vpaths = arrayListOf(),
        names = arrayListOf(a.name),
        urls = arrayListOf(url),
        startIndex = 0,
    )
}

/**
 * 附件操作条「下载」:统一走 TransferService(可暂停 / 续传 / 重试,支持 SAF 失败回退)。
 * 不再用系统 DownloadManager:它的目录类型参数与签名链接过期都容易让 APK / 压缩包直接失败。
 */
internal fun SpaceActivity.downloadAttachment(a: SpaceAttachment) {
    val item = TransferStore.Item(
        id = UUID.randomUUID().toString(),
        title = a.name,
        url = client.spaceAttachmentUrl(a.id, true),
        fileName = a.name,
        kind = TransferStore.KIND_DOWNLOAD,
        treeUri = UiPrefs.downloadTreeUri(this),
        mime = DownloadMime.of(a.name),
    )
    lifecycleScope.launch {
        TransferService.enqueue(applicationContext, item)
        toast(getString(R.string.ui_added_to_the_download_list))
    }
}

/**
 * 附件操作条「复制链接」:复制带签名的绝对地址(与服务端下发的 attachment.url 同源,TTL 30 分钟);
 * 旧响应没有 url 时回落到按 id 拼的绝对地址。不再复制附件文件名。
 */
internal fun SpaceActivity.copyAttachmentLink(a: SpaceAttachment) {
    copyToClipboard(client.spaceAttachmentUrl(a))
    toast(getString(R.string.space_link_copied))
}

internal fun SpaceActivity.showAttachmentActions(a: SpaceAttachment) {
    sheets.show {
        ActionSheet(
            state = ActionSheetState(
                title = a.name,
                subtitle = fmtSize(a.size),
                items = listOf(
                    ActionItem(getString(R.string.ui_download_to_phone), iconRes = R.drawable.ic_download) {
                        downloadAttachment(a)
                    },
                    ActionItem(getString(R.string.ui_save_to_library), iconRes = R.drawable.ic_library) {
                        pickLibrary(a)
                    },
                    ActionItem(getString(R.string.space_action_copy_link), iconRes = R.drawable.ic_link) {
                        copyAttachmentLink(a)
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
 * 选择保存目录(B5):统一走 Compose [DirBrowserSheet](面包屑 + 回上级 + 当前目录保存),
 * 不得退回「每层重开 ActionSheet」的老实现。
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
            toast(getString(R.string.space_saved_as, name))
        } catch (e: Exception) {
            toast(getString(R.string.space_save_failed, ErrorText.reason(applicationContext, e)))
        }
    }
}

internal fun SpaceActivity.showManage() {
    lifecycleScope.launch {
        try {
            val status = withContext(Dispatchers.IO) { client.spaceStatus() }
            val retention = if (status.retentionDays > 0) {
                getString(R.string.space_retention_days, status.retentionDays)
            } else {
                getString(R.string.ui_don_t_delete_automatically)
            }
            val summary = getString(
                R.string.space_status_summary,
                status.messageCount.toString(),
                fmtSize(status.attachmentBytes),
                fmtSize(status.quotaBytes),
                fmtSize(status.maxFileBytes),
                retention,
            )
            val dropDir = try {
                withContext(Dispatchers.IO) { client.spaceDropDir() }.dir
            } catch (e: Exception) {
                "Chat/my_device"
            }
            val actions = mutableListOf<FormAction>()
            actions += FormAction(
                label = getString(R.string.space_drop_dir_label, dropDir),
                style = FormActionStyle.Tonal,
            ) { _, _ -> showDropDirEdit(dropDir) }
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
            toast(getString(R.string.space_status_load_failed, ErrorText.reason(applicationContext, e)))
        }
    }
}

/** 选择账号级附件落盘目录:在服务端 space/drop 下逐层浏览/新建,不再手输相对路径。 */
internal fun SpaceActivity.showDropDirEdit(current: String) {
    sheets.show {
        DirBrowserSheet(
            state = DirBrowserState(
                title = getString(R.string.space_drop_dir_title),
                subtitle = getString(R.string.space_drop_dir_pick_hint, current),
                primaryLabel = getString(R.string.space_drop_dir_use_current),
                cancelLabel = getString(R.string.action_cancel),
                crumbText = { dir ->
                    val rel = dir.trim('/')
                    if (rel.isEmpty()) getString(R.string.space_drop_dir_base_crumb)
                    else getString(R.string.space_drop_dir_crumb, rel)
                },
                rootEntry = DirEntry(label = getString(R.string.space_drop_dir_root), path = ""),
                quickEntries = listOf(
                    DirEntry(
                        label = getString(R.string.space_drop_dir_default_entry),
                        path = "Chat/my_device",
                    ),
                ),
                upEntry = { dir ->
                    val rel = dir.trim('/')
                    if (rel.isEmpty()) null
                    else DirEntry(
                        label = getString(R.string.ui_up_one_level),
                        path = rel.substringBeforeLast('/', ""),
                    )
                },
                loader = { dir ->
                    try {
                        withContext(Dispatchers.IO) { client.spaceDropDirList(dir) }
                            .dirs
                            .map { d -> DirEntry(label = d.name, path = d.path) }
                    } catch (_: Exception) {
                        emptyList()
                    }
                },
                onCreateFolder = { parent, name ->
                    val rel = if (parent.isBlank()) name else "${parent.trimEnd('/')}/$name"
                    try {
                        withContext(Dispatchers.IO) { client.mkdirSpaceDropDir(rel) }
                        null
                    } catch (e: Exception) {
                        ErrorText.reason(applicationContext, e)
                    }
                },
                newFolderLabel = getString(R.string.space_drop_dir_new_folder),
                newFolderHint = getString(R.string.space_drop_dir_new_folder_hint),
                onPrimary = { path, _ ->
                    // 落盘根不能直接作为落盘目录,停在根时按默认目录处理。
                    val target = path.trim('/').ifBlank { "Chat/my_device" }
                    sheets.dismiss()
                    lifecycleScope.launch {
                        try {
                            val saved = withContext(Dispatchers.IO) { client.setSpaceDropDir(target) }
                            toast(getString(R.string.space_drop_dir_saved, saved))
                        } catch (e: Exception) {
                            toast(getString(R.string.space_action_failed, ErrorText.reason(applicationContext, e)))
                        }
                    }
                    null
                },
            ),
            onDismiss = { sheets.dismiss() },
        )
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
                            messages = emptyList()
                            pending = emptyList()
                            clearReply()
                            cursor = 0L
                            reportedSeq = 0L
                            loaded = true
                            toast(getString(R.string.space_cleanup_done, result.deletedMessages, fmtSize(result.freedBytes)))
                        } catch (e: Exception) {
                            toast(getString(R.string.space_cleanup_failed, ErrorText.reason(applicationContext, e)))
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

/** 单个附件上传进度(0f–1f);上传名空串表示隐藏进度行。 */
internal fun SpaceActivity.showProgress(name: String, ratio: Float) {
    uploadLabel = ""
    uploadName = name
    uploadRatio = ratio.coerceIn(0f, 1f)
}

internal fun SpaceActivity.hideProgress() {
    uploadLabel = ""
    uploadName = ""
    uploadRatio = 0f
}
