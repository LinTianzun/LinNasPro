package com.linnaspro.app.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.os.LocaleListCompat
import com.linnaspro.app.R
import com.linnaspro.app.ThemeStore
import com.linnaspro.app.UiPrefs
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.compose.ScreenTopBar
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.ui.backup.BackupActivity

/**
 * 轻量偏好页(v5 设计稿风格):替代「我的 → 外观与体验 / 传输与备份」跳进旧 XML 设置页的路径。
 *
 * 只承载三类原有设置(主题 / 语言 / 下载保存位置)与备份入口,行为与原设置页一致:
 * - 主题:ThemeStore.setIndex + recreate;
 * - 语言:AppCompatDelegate.setApplicationLocales(AppCompat 自行重建界面);
 * - 下载位置:SAF OpenDocumentTree + takePersistableUriPermission(与旧实现同一套偏好 key)。
 */
class PreferencesActivity : ComponentActivity() {

    companion object {
        private const val EXTRA_SECTION = "section"
        const val SECTION_APPEARANCE = "appearance"
        const val SECTION_TRANSFER = "transfer"

        fun start(ctx: Context, section: String) {
            ctx.startActivity(
                Intent(ctx, PreferencesActivity::class.java).putExtra(EXTRA_SECTION, section),
            )
        }
    }

    private var themeIndex by mutableIntStateOf(0)
    private var langTag by mutableStateOf("")
    private var downloadName by mutableStateOf("")

    /** 与旧设置页同一套 SAF 流程:持久权限 + 写 download_tree / download_tree_name。 */
    private val downloadTreeLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
            if (uri == null) return@registerForActivityResult
            try {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                contentResolver.takePersistableUriPermission(uri, flags)
                UiPrefs.setDownloadTree(this, uri.toString())
                val name = queryTreeName(uri)
                UiPrefs.setDownloadTreeName(this, name)
                downloadName = name
                Toast.makeText(this, getString(R.string.prefs_saved_to, name), Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(
                    this,
                    getString(R.string.prefs_dir_failed, e.message ?: ""),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }

    private fun queryTreeName(uri: Uri): String = try {
        contentResolver.query(uri, null, null, null, null)?.use { c ->
            val idx = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            if (idx >= 0 && c.moveToFirst()) c.getString(idx) else null
        } ?: uri.lastPathSegment ?: getString(R.string.download_dir_default)
    } catch (_: Exception) {
        uri.lastPathSegment ?: getString(R.string.download_dir_default)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(ThemeStore.styleRes(this))
        super.onCreate(savedInstanceState)
        themeIndex = ThemeStore.index(this)
        langTag = normaliseTag(AppCompatDelegate.getApplicationLocales().toLanguageTags())
        downloadName = UiPrefs.downloadTreeName(this)
        val section = intent.getStringExtra(EXTRA_SECTION) ?: SECTION_APPEARANCE
        setContent {
            LinNasTheme {
                PreferencesScreen(
                    section = section,
                    themeIndex = themeIndex,
                    langTag = langTag,
                    downloadName = downloadName,
                    onBack = { finish() },
                    onTheme = { i ->
                        ThemeStore.setIndex(this, i)
                        themeIndex = i
                        recreate()
                    },
                    onLanguage = { tag ->
                        val list = if (tag.isBlank()) {
                            LocaleListCompat.getEmptyLocaleList()
                        } else {
                            LocaleListCompat.forLanguageTags(tag)
                        }
                        AppCompatDelegate.setApplicationLocales(list)
                        langTag = tag
                    },
                    onPickDownloadDir = { downloadTreeLauncher.launch(null) },
                    onOpenBackup = { startActivity(Intent(this, BackupActivity::class.java)) },
                )
            }
        }
    }
}

/** 「zh-Hans-CN」→ 「zh」;空串表示跟随系统。 */
internal fun normaliseTag(tag: String): String = when {
    tag.isBlank() -> ""
    tag.startsWith("zh") -> "zh"
    tag.startsWith("en") -> "en"
    else -> tag.substringBefore('-')
}

@Composable
private fun PrefsCard(content: @Composable () -> Unit) {
    val lin = LocalLinNasColors.current
    Column(
        Modifier.fillMaxWidth().padding(top = 12.dp)
            .clip(RoundedCornerShape(18.dp)).background(lin.surface)
            .border(1.dp, lin.outline.copy(alpha = .45f), RoundedCornerShape(18.dp))
            .padding(14.dp),
    ) { content() }
}

@Composable
private fun PrefsTitle(text: String) {
    val lin = LocalLinNasColors.current
    Text(
        text, color = lin.textDim, fontSize = 11.sp, fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 2.dp, bottom = 4.dp),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PreferencesScreen(
    section: String,
    themeIndex: Int,
    langTag: String,
    downloadName: String,
    onBack: () -> Unit,
    onTheme: (Int) -> Unit,
    onLanguage: (String) -> Unit,
    onPickDownloadDir: () -> Unit,
    onOpenBackup: () -> Unit,
) {
    val lin = LocalLinNasColors.current
    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(
            title = stringResource(
                if (section == PreferencesActivity.SECTION_TRANSFER) R.string.me_group_transfer
                else R.string.me_group_appearance,
            ),
            onBack = onBack,
        )
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            if (section == PreferencesActivity.SECTION_TRANSFER) {
                PrefsTitle(stringResource(R.string.me_group_transfer))
                PrefsCard {
                    Row(
                        Modifier.fillMaxWidth().clickable { onPickDownloadDir() }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.me_item_download_dir), color = lin.text,
                                fontSize = 13.5.sp, fontWeight = FontWeight.Medium,
                            )
                            Text(
                                downloadName.ifBlank { stringResource(R.string.download_dir_default) },
                                color = lin.textDim, fontSize = 10.5.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 1.dp),
                            )
                        }
                        Icon(
                            painterResource(R.drawable.ic_chevron), null, tint = lin.textDim,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                    Box(Modifier.fillMaxWidth().height(1.dp).background(lin.outline.copy(alpha = .3f)))
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpenBackup() }.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.me_item_backup), color = lin.text,
                                fontSize = 13.5.sp, fontWeight = FontWeight.Medium,
                            )
                            Text(
                                stringResource(R.string.me_item_backup_prefs), color = lin.textDim,
                                fontSize = 10.5.sp, modifier = Modifier.padding(top = 1.dp),
                            )
                        }
                        Icon(
                            painterResource(R.drawable.ic_chevron), null, tint = lin.textDim,
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }
            } else {
                PrefsTitle(stringResource(R.string.me_item_theme))
                PrefsCard {
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        maxItemsInEachRow = 5,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        ThemeStore.all.forEachIndexed { i, theme ->
                            val selected = i == themeIndex
                            Column(
                                Modifier.width(56.dp).clickable { onTheme(i) },
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Box(
                                    Modifier.size(40.dp).clip(CircleShape)
                                        .background(colorResource(theme.swatch))
                                        .border(
                                            if (selected) 2.5.dp else 1.dp,
                                            if (selected) lin.primary else lin.outline.copy(alpha = .5f),
                                            CircleShape,
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    // 选中色块压一个对勾,深色主题块用白色、浅色块用深色。
                                    if (selected) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_sheet_check),
                                            contentDescription = null,
                                            tint = if (theme.dark) Color.White else Color(0xFF10131A),
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                                Text(
                                    theme.label, color = if (selected) lin.text else lin.textDim,
                                    fontSize = 10.5.sp, maxLines = 1,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }
                    }
                }
                PrefsTitle(stringResource(R.string.me_item_language))
                PrefsCard {
                    val options = listOf(
                        "" to stringResource(R.string.lang_system),
                        "zh" to stringResource(R.string.lang_zh),
                        "en" to stringResource(R.string.lang_en),
                    )
                    options.forEachIndexed { idx, (tag, label) ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onLanguage(tag) }.padding(vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(label, color = lin.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                            if (normaliseTag(langTag) == tag) {
                                Icon(
                                    painterResource(R.drawable.ic_sheet_check), null,
                                    tint = lin.primary, modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        if (idx != options.lastIndex) {
                            Box(Modifier.fillMaxWidth().height(1.dp).background(lin.outline.copy(alpha = .3f)))
                        }
                    }
                }
            }
            Spacer(Modifier.height(28.dp))
        }
    }
}
