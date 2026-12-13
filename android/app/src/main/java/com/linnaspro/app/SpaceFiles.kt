package com.linnaspro.app

import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import com.linnaspro.app.ui.loadThumb
import com.linnaspro.app.ui.space.SpaceFileEntry
import com.linnaspro.app.ui.space.SpaceFileKind
import com.linnaspro.app.ui.space.collectSpaceFileEntries
import com.linnaspro.app.ui.space.formatFileSize
import com.linnaspro.app.ui.space.groupSpaceFiles
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 会话内「文件」聚合视图：把同一会话所有附件按 图片/视频/文档/其他 分组列出，
 * 支持预览、下载、保存到存储库。数据来自既有分页消息接口（向前翻页取全量，避免只拿首屏）。
 *
 * 纯逻辑见 [com.linnaspro.app.ui.space.SpaceFilesModel]（fileKindOf/groupSpaceFiles/formatFileSize）。
 */
internal fun SpaceActivity.openFiles() {
    val ctx = this
    val dialog = Dialog(ctx)
    val root = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(14), dp(16), dp(10))
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(ThemeColors.color(ctx, R.attr.lSurface))
        }
    }

    // 标题行：标题 + 关闭
    val titleRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val title = ScreenUi.text(ctx, getString(R.string.space_files_title), R.dimen.text_lg, R.attr.lText, bold = true, maxLines = 1, ellipsize = true)
    titleRow.addView(title, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    titleRow.addView(
        ImageView(ctx).apply {
            setImageResource(R.drawable.ic_close)
            imageTintList = ThemeColors.csl(ctx, R.attr.lTextDim)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = getString(R.string.space_files_close)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setOnClickListener { dialog.dismiss() }
        },
        LinearLayout.LayoutParams(dp(36), dp(36)),
    )
    root.addView(titleRow)

    val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    val scroll = ScrollView(ctx).apply { addView(list) }
    root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(460)))
    list.addView(ScreenUi.text(ctx, getString(R.string.space_files_loading), R.dimen.text_sm, R.attr.lTextDim))

    dialog.setContentView(root)
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        setGravity(Gravity.CENTER)
        setLayout((resources.displayMetrics.widthPixels * 0.94f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    dialog.show()

    lifecycleScope.launch {
        val messages = try {
            fetchAllFilesPaged()
        } catch (_: Exception) {
            toast(getString(R.string.space_files_load_failed))
            emptyList()
        }
        if (!dialog.isShowing) return@launch

        val groups = groupSpaceFiles(collectSpaceFileEntries(messages))
        title.text = getString(R.string.space_files_title) + " (" + groups.sumOf { it.items.size } + ")"
        list.removeAllViews()
        if (groups.isEmpty()) {
            list.addView(ScreenUi.text(ctx, getString(R.string.space_files_empty), R.dimen.text_sm, R.attr.lTextDim))
            return@launch
        }
        for (group in groups) {
            list.addView(
                ScreenUi.text(
                    ctx,
                    fileGroupLabel(group.kind) + " · " + group.items.size,
                    R.dimen.text_sm,
                    R.attr.lText,
                    bold = true,
                    maxLines = 1,
                ).apply { setPadding(0, dp(10), 0, dp(4)) },
            )
            for (entry in group.items) list.addView(fileRow(entry))
        }
    }
}

private fun SpaceActivity.fileGroupLabel(kind: SpaceFileKind): String = getString(
    when (kind) {
        SpaceFileKind.IMAGE -> R.string.space_files_group_image
        SpaceFileKind.VIDEO -> R.string.space_files_group_video
        SpaceFileKind.DOC -> R.string.space_files_group_doc
        SpaceFileKind.OTHER -> R.string.space_files_group_other
    },
)

private val spaceFileTimeFmt = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())

/** 构建一行：缩略图 + 名称/大小/时间/发送者，点行预览，点「更多」进入下载/保存。 */
private fun SpaceActivity.fileRow(entry: SpaceFileEntry): View {
    val ctx = this
    val a = entry.attachment
    val kind = com.linnaspro.app.ui.space.fileKindOf(a.name, a.mime)
    val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(6), 0, dp(6))
    }

    val thumb = ImageView(ctx).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        contentDescription = a.name
        loadThumb(if (kind == SpaceFileKind.IMAGE) client.spaceAttachmentUrl(a) else client.spaceAttachmentThumbUrl(a)) {
            placeholder(R.drawable.ic_file)
            error(R.drawable.ic_file)
        }
    }
    row.addView(
        thumb,
        LinearLayout.LayoutParams(dp(44), dp(44)).apply { setMargins(0, 0, dp(10), 0) },
    )

    val meta = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    meta.addView(ScreenUi.text(ctx, a.name, R.dimen.text_sm, R.attr.lText, maxLines = 1, ellipsize = true))
    meta.addView(
        ScreenUi.text(
            ctx,
            formatFileSize(a.size) + " · " + spaceFileTimeFmt.format(Date(entry.created * 1000)),
            R.dimen.text_xs,
            R.attr.lTextDim,
            maxLines = 1,
            ellipsize = true,
        ),
    )
    val who = listOf(entry.sender, entry.deviceName).filter { it.isNotBlank() }.joinToString(" · ")
        .ifBlank { getString(R.string.space_files_unknown_sender) }
    meta.addView(ScreenUi.text(ctx, who, R.dimen.text_xs, R.attr.lTextDim, maxLines = 1, ellipsize = true))
    row.addView(meta, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

    row.addView(
        ImageView(ctx).apply {
            setImageResource(R.drawable.ic_more)
            imageTintList = ThemeColors.csl(ctx, R.attr.lTextDim)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = getString(R.string.ui_attachment_actions)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setOnClickListener { showAttachmentActions(a) }
        },
        LinearLayout.LayoutParams(dp(36), dp(36)),
    )

    row.setOnClickListener {
        if (isPlayable(a)) playAttachment(a) else openExternally(a)
    }
    row.setOnLongClickListener { showAttachmentActions(a); true }
    return row
}

/** 向前翻页拉全量消息（before 游标，服务端 seq<before 的最近 limit 条，升序返回）。 */
private suspend fun SpaceActivity.fetchAllFilesPaged(): List<SpaceMessage> =
    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val bySeq = LinkedHashMap<Long, SpaceMessage>()
        var before = 0L
        var guard = 0
        while (guard < 500) {
            guard += 1
            val r = client.spaceMessages(before = before, limit = 200, conv = activeConv)
            val batch = r.messages
            if (batch.isEmpty()) break
            batch.forEach { bySeq[it.seq] = it }
            val minSeq = batch.minOf { it.seq }
            if (batch.size < 200 || minSeq <= 1L) break
            if (before > 0 && minSeq >= before) break
            before = minSeq
        }
        bySeq.values.sortedBy { it.seq }
    }
