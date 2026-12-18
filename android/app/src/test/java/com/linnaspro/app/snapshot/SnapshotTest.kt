package com.linnaspro.app.snapshot

import android.content.Context
import android.view.ContextThemeWrapper
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.linnaspro.app.Entry
import com.linnaspro.app.Library
import com.linnaspro.app.ListRow
import com.linnaspro.app.R
import com.linnaspro.app.ThemeStore
import com.linnaspro.app.compose.LinNasTheme
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.domain.MediaFolderState
import com.linnaspro.app.ui.common.EmptyKind
import com.linnaspro.app.ui.common.EmptyStateView
import com.linnaspro.app.ui.files.FilesHeaderBar
import com.linnaspro.app.ui.files.FilesHeaderState
import com.linnaspro.app.ui.files.FilesList
import com.linnaspro.app.ui.files.FilesListState
import com.linnaspro.app.ui.home.Greeting
import com.linnaspro.app.ui.home.HomeBackupRow
import com.linnaspro.app.ui.home.HomeLibRow
import com.linnaspro.app.ui.home.HomeRecentRow
import com.linnaspro.app.ui.home.HomeScreen
import com.linnaspro.app.ui.home.HomeTaskRow
import com.linnaspro.app.ui.home.HomeUiState
import com.linnaspro.app.ui.settings.SettingsScreen
import com.linnaspro.app.ui.settings.SettingsSection
import com.linnaspro.app.ui.settings.SettingsUiState
import com.linnaspro.app.share.ShareFile
import com.linnaspro.app.ui.share.ShareReceiverActions
import com.linnaspro.app.ui.share.ShareReceiverData
import com.linnaspro.app.ui.share.ShareReceiverScreen
import com.linnaspro.app.ui.share.ShareReceiverState
import com.linnaspro.app.ui.share.ShareTarget
import com.linnaspro.app.ui.home.HomeWatchRow
import com.linnaspro.app.ui.media.MediaScreen
import com.linnaspro.app.ui.media.MediaScreenState
import com.linnaspro.app.ui.media.MediaWatchRow
import com.linnaspro.app.ui.media.MediaHeaderState
import com.linnaspro.app.ui.media.MediaLibRow
import com.linnaspro.app.ui.me.MeDiskRow
import com.linnaspro.app.ui.me.MeProfile
import com.linnaspro.app.ui.me.MeScreen
import com.linnaspro.app.ui.testkit.setContentThemed
import com.linnaspro.app.ui.trash.TrashScreen
import com.linnaspro.app.ui.trash.TrashUiState
import com.linnaspro.app.ui.transfers.RowAction
import com.linnaspro.app.ui.transfers.RowIcon
import com.linnaspro.app.ui.transfers.RowText
import com.linnaspro.app.ui.transfers.RowTone
import com.linnaspro.app.ui.transfers.TransferActions
import com.linnaspro.app.ui.transfers.TransferRowUi
import com.linnaspro.app.ui.transfers.TransferScreen
import com.linnaspro.app.ui.transfers.TransferScreenState
import com.linnaspro.app.ui.transfers.TransferStats
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * E2:6 个核心屏的截图回归骨架(Roborazzi + Robolectric,无真机/模拟器)。
 *
 * - 录图:`./gradlew :app:recordRoborazziDebug`(产物写到 `app/build/snapshots/` 下的 png);
 * - 校验:`./gradlew :app:verifyRoborazziDebug`(需要先把基准图提交进仓库,后续再接 CI);
 * - 普通单测 `:app:testDebugUnitTest` 下 Roborazzi 不处于 record/verify 模式,
 *   捕获调用会空转,因此骨架本身不会让现有测试变红。
 *
 * 覆盖范围说明:
 * - 首页 / 文件 / 我的 / 回收站 / 传输 已是 Compose 页面,直接整屏快照;
 * - 媒体页当前只有页头是 Compose(网格仍是 RecyclerView),这里只快照页头;
 * - 传输页 v1.9.66 起整页 Compose(`ui/transfers/TransferScreen.kt`),快照按真实行模型铺页。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = RobolectricDeviceQualifiers.Pixel5)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SnapshotTest {

    @get:Rule
    val compose = createComposeRule()

    /** 统一外壳:铺满屏幕并垫上当前主题底色,避免快照背景随宿主窗口变化。 */
    private fun capture(name: String, content: @Composable () -> Unit) {
        compose.setContentThemed { content() }
        compose.onRoot().captureRoboImage("src/test/snapshots/$name.png")
    }

    // --------------------------------------------- 空态(文件 / 筛选无结果)
    @Test
    fun emptyStatesFiles() {
        capture("empty_states") {
            Column(Modifier.fillMaxSize()) {
                EmptyStateView(
                    kind = EmptyKind.Files,
                    title = "还没有文件",
                    hint = "从右下角上传，或新建文件夹",
                    modifier = Modifier.fillMaxWidth().height(300.dp),
                    centerVertically = true,
                )
                EmptyStateView(
                    kind = EmptyKind.Search,
                    title = "没有匹配的文件",
                    hint = "试试放宽类型、大小或时间筛选",
                    actionLabel = "清空筛选",
                    onAction = {},
                    modifier = Modifier.fillMaxWidth().height(300.dp),
                    centerVertically = true,
                )
            }
        }
    }

    // --------------------------------------------- 空态(回收站 / 媒体库)
    @Test
    fun emptyStatesLibrary() {
        capture("empty_states_2") {
            Column(Modifier.fillMaxSize()) {
                EmptyStateView(
                    kind = EmptyKind.Trash,
                    title = "回收站是空的",
                    hint = "删除的文件会先放进这里",
                    verticalPadding = 60.dp,
                )
                EmptyStateView(
                    kind = EmptyKind.Media,
                    title = "媒体库还是空的",
                    hint = "去「文件」里看看吧",
                    actionLabel = "重试",
                    onAction = {},
                    modifier = Modifier.fillMaxWidth().height(300.dp),
                    centerVertically = true,
                )
            }
        }
    }

    // ---------------------------------------------------------------- 首页
    @Test
    fun homeScreen() {
        capture("home") {
            HomeScreen(
                state = sampleHomeState(),
                onRefresh = {},
                onQuick = {},
                onSearch = {},
                onWatch = {},
            )
        }
    }

    private fun sampleHomeState() = HomeUiState(
        greeting = Greeting.Evening,
        userName = "Sunday",
        roleAdmin = true,
        serverName = "LinNasPro",
        serverVersion = "1.18.8",
        usedMB = 512_345.0,
        totalMB = 2_000_000.0,
        freeMB = 1_487_655.0,
        usedPercent = 26,
        indexedFiles = 12_345L,
        activeTasks = 1,
        backupsOk = 3,
        backupsTotal = 3,
        libs = listOf(
            HomeLibRow(id = 1L, name = "media", usedPercent = 62, readOnly = false, offline = false),
            HomeLibRow(id = 2L, name = "backup", usedPercent = 18, readOnly = true, offline = true),
        ),
        scanLine = "12,345 files indexed",
        tasks = listOf(
            HomeTaskRow(id = "t1", title = "movie-4k.mkv", percent = 42, kind = "upload", meta = "12.4 MB/s"),
        ),
        recent = listOf(HomeRecentRow(name = "clip-01.mp4", sub = "video", kind = "video")),
        watch = listOf(
            HomeWatchRow(vpath = "/lib1/videos/episode-01.mp4", progressPercent = 35, positionSec = 120, durationSec = 900),
        ),
        backups = listOf(HomeBackupRow(deviceName = "Pixel 8", ok = true, hasFailure = false, count = 120)),
        shares = 2,
        devices = 3,
    )

    // ---------------------------------------------------------------- 文件
    @Test
    fun filesScreen() {
        capture("files") { FilesPageSample() }
    }

    /**
     * A-P2-6：200% 大字体基线（fontScale = 2.0）。
     *
     * 文件页网格在大字体下应减少列数、卡片变宽，放大后的文字不被挤爆。
     * 通过覆盖 [LocalDensity] 的 fontScale 模拟系统 200% 字体缩放（sp 换算随之放大），
     * 网格规格读同一 fontScale，从而触发 [GridSpec] 的降列分支。
     */
    @Test
    fun filesScreenLargeFont() {
        val base = compose.density
        compose.setContentThemed {
            // 保持设备密度，只把字体缩放提到 2.0（200%），sp 换算与网格规格同源。
            CompositionLocalProvider(
                LocalDensity provides Density(density = base.density, fontScale = 2.0f),
            ) {
                Box(Modifier.fillMaxSize().background(LocalLinNasColors.current.ink)) {
                    FilesPageSample()
                }
            }
        }
        compose.onRoot().captureRoboImage("src/test/snapshots/files_large_font.png")
    }

    /** 文件页代表样本(页头 + 列表);主题快照也复用这一页。 */
    @Composable
    private fun FilesPageSample() {
        val header = remember { sampleFilesHeader() }
        val list = remember { sampleFilesList() }
        Column(Modifier.fillMaxSize()) {
            FilesHeaderBar(
                state = header,
                onCrumb = {},
                onSortClick = {},
                onViewToggle = {},
                onOpenSearch = {},
            )
            FilesList(
                state = list,
                thumbUrlOf = { "" },
                onOpen = {},
                onMore = { _, _ -> },
                onLongPress = {},
                modifier = Modifier.weight(1f),
            )
        }
    }

    private fun sampleFilesHeader() = FilesHeaderState().apply {
        crumbs = listOf("storage" to "/lib1", "movies" to "/lib1/movies")
        sortLabel = "name"
        libCount = 2
        writableCount = 1
    }

    private fun sampleFilesList() = FilesListState().apply {
        basePath = "/lib1/movies"
        rows = listOf(
            ListRow.FileRow(Entry("movie-4k.mkv", false, 2_400_000_000L, 1_700_000_000_000L, "/lib1/movies/movie-4k.mkv")),
            ListRow.FileRow(Entry("cover.jpg", false, 512_000L, 1_700_000_000_000L, "/lib1/movies/cover.jpg")),
            ListRow.FileRow(Entry("subs", true, 0L, 1_700_000_000_000L, "/lib1/movies/subs")),
        )
    }

    // ---------------------------------------------------------------- 媒体(整页 Compose:头部 + 网格 + 续播卡)
    @Test
    fun mediaScreen() {
        val header = MediaHeaderState().apply {
            type = "video"
            mode = "flat"
            count = 126
            offlineCount = 12
            libs = listOf(MediaLibRow("", "all"), MediaLibRow("1", "media"))
            lib = ""
            viewMode = "grid"
        }
        // 时间戳固定(秒级、落在月中),月份标题不随运行日期漂移,截图可回归。
        val entries = listOf(
            Entry("IMG_0142.mp4", false, 2_400_000L, 1_700_000_000L, vpath = "/lib1/videos/IMG_0142.mp4"),
            Entry("IMG_0131.mp4", false, 18_300_000L, 1_699_900_000L, vpath = "/lib1/videos/IMG_0131.mp4"),
            Entry("IMG_0128.mp4", false, 5_100_000L, 1_699_800_000L, vpath = "/lib1/videos/IMG_0128.mp4"),
            Entry("IMG_0102.mp4", false, 7_600_000L, 1_690_000_000L, vpath = "/lib1/videos/IMG_0102.mp4"),
        )
        val state = MediaScreenState().apply {
            this.entries = entries
            watch = listOf(
                MediaWatchRow(
                    title = "IMG_0142",
                    meta = "38% · 剩余 12 分钟",
                    vpath = "/lib1/videos/IMG_0142.mp4",
                ),
            )
            canLoadMore = true
        }

        capture("media") {
            MediaScreen(
                header = header,
                state = state,
                folderState = MediaFolderState(),
                thumbUrlOf = { "" },
                onHeader = {},
                onOpen = {},
                onRowMore = {},
                onOpenFolder = {},
                onLoadMore = {},
                onBackPath = {},
                onRemoveWatch = {},
            )
        }
    }

    // ---------------------------------------------------------------- 传输(整页 Compose)
    @Test
    fun transferScreen() {
        capture("transfer") {
            TransferScreen(
                state = TransferScreenState().apply {
                    stats = TransferStats(uploads = 2, downloads = 2, offline = 1)
                    cmdPaused = true
                    backupSub = "照片备份 · 今晚 01:24 · 已备份 1204 张"
                    downloadDir = "Download"
                    uploads = listOf(
                        transferRow(
                            "u1", "movie-4k.mkv", RowIcon.DOWNLOAD, RowTone.PRIMARY, RowTone.DIM,
                            RowText.Lit("上传中 42% · 5.0 MB / 12.0 MB"), "12.4 MB/s", 42, true,
                            RowAction.PAUSE, "暂停", RowAction.CLEAR, "清除",
                        ),
                        transferRow(
                            "u2", "photo-backup.zip", RowIcon.DOWNLOAD, RowTone.PRIMARY, RowTone.DIM,
                            RowText.Lit("已暂停 88% · 880.0 MB / 1.0 GB"), "", 88, true,
                            RowAction.RESUME, "继续", RowAction.CLEAR, "清除",
                        ),
                    )
                    offline = listOf(
                        transferRow(
                            "o1", "episode-01.mp4", RowIcon.DOWNLOAD, RowTone.DIM, RowTone.PRIMARY,
                            RowText.Lit("缓存中 5%"), "0 KB/s", 5, true,
                            RowAction.PAUSE, "暂停", RowAction.REMOVE, "取消",
                            longPress = RowAction.REMOVE,
                        ),
                    )
                    downloads = listOf(
                        transferRow(
                            "d1", "ubuntu-24.04.iso", RowIcon.DOWNLOAD, RowTone.PRIMARY, RowTone.DIM,
                            RowText.Lit("已保存 · Download · ubuntu-24.04.iso"), "", 100, false,
                            RowAction.OPEN, "打开", RowAction.DELETE, "删除",
                            longPress = RowAction.DELETE,
                        ),
                        transferRow(
                            "d2", "nightly-build.apk", RowIcon.DOWNLOAD, RowTone.PRIMARY, RowTone.DIM,
                            RowText.Lit("35% · 350.0 MB / 1.0 GB"), "3.6 MB/s", 35, true,
                            RowAction.PAUSE, "暂停", RowAction.CANCEL, "取消",
                        ),
                    )
                    serverTasks = emptyList()
                },
                actions = TransferActions(
                    onRowAction = { _, _, _ -> },
                    onOpenBackup = {},
                    onOpenBackupFromBanner = {},
                    onOpenDownloadDir = {},
                    onClearFinished = {},
                ),
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    /** 造一条任务行:快照只关心渲染,按钮文案用字面串避免依赖资源环境。 */
    @Suppress("LongParameterList")
    private fun transferRow(
        key: String,
        title: String,
        icon: RowIcon,
        iconTone: RowTone,
        stateTone: RowTone,
        state: RowText,
        speedText: String,
        progress: Int,
        showProgress: Boolean,
        action: RowAction?,
        actionText: String?,
        clear: RowAction?,
        clearText: String?,
        longPress: RowAction? = null,
    ) = TransferRowUi(
        key = key,
        title = title,
        icon = icon,
        iconTone = iconTone,
        stateTone = stateTone,
        state = state,
        speedText = speedText,
        progress = progress,
        showProgress = showProgress,
        action = action,
        actionText = actionText?.let { RowText.Lit(it) },
        secondary = null,
        secondaryText = null,
        clear = clear,
        clearText = clearText?.let { RowText.Lit(it) },
        longPress = longPress,
    )

    // ---------------------------------------------------------------- 我的
    @Test
    fun meScreen() {
        capture("me") {
            MeScreen(
                profile = MeProfile(
                    userName = "Sunday",
                    roleAdmin = true,
                    serverName = "LinNasPro",
                    serverVersion = "1.18.8",
                    connected = true,
                    usedText = "512 GB",
                    freeText = "1.4 TB",
                    totalText = "2 TB",
                    usedPercent = 26,
                ),
                disks = listOf(
                    MeDiskRow("1", "media", "/lib1", 1_487_655L, 2_000_000L, false),
                    MeDiskRow("2", "backup", "/lib2", 102_400L, 1_000_000L, true),
                ),
                expanded = emptySet(),
                onToggleGroup = {},
                onOpen = {},
                onDisabled = {},
                onLogout = {},
            )
        }
    }

    // ---------------------------------------------------------------- 回收站
    @Test
    fun trashScreen() {
        capture("trash") {
            TrashScreen(
                state = TrashUiState(),
                onBack = {},
                onEmpty = {},
                onRowMore = {},
            )
        }
    }

    // ---------------------------------------------------------------- 设置
    @Test
    fun settingsScreen() {
        capture("settings") { SettingsScreen(state = sampleSettingsState()) }
    }

    private fun sampleSettingsState() = SettingsUiState().apply {
        section = SettingsSection.APPEARANCE
        canAdmin = true
        serverHost = "192.168.1.20:52780"
        accountLabel = "admin"
        tokenSet = true
        downloadName = "LinNasPro"
        uploadLimitOn = true
        uploadLimitText = "2048"
        bioEnabled = true
        bioAvailable = true
        appearance.themeIndex = 2
        appearance.languageTag = "zh-CN"
        home.appVersionLabel = "LinNasPro App v1.9.66"
        home.serverVersionLabel = "Server 1.18.8"
    }

    /**
     * B0:10 套主题 × 3 个代表页 —— 「换个主题就崩版」是最常见的视觉回归,之前一张基线都没有。
     *
     * 只调用一次 setContent(ComposeContentTestRule 不允许第二次),用 mutableStateOf 驱动
     * 「当前主题 / 当前页面」重组,逐张捕获 `theme_<key>_<screen>.png`。
     * 颜色走 ContextThemeWrapper 换成该主题的 XML 样式,再由 LinNasTheme 从 attr 解析 ——
     * 与运行期完全同一条路径,所以这批图能真正照出「设计 token 漂移」。
     */
    @Test
    fun tenThemePalettes() {
        val app = ApplicationProvider.getApplicationContext<Context>()
        var themeKey by mutableStateOf(ThemeStore.all.first().key)
        var pageIndex by mutableStateOf(0)
        val pages: List<Pair<String, @Composable () -> Unit>> = listOf(
            "home" to {
                HomeScreen(
                    state = remember { sampleHomeState() },
                    onRefresh = {},
                    onQuick = {},
                    onSearch = {},
                    onWatch = {},
                )
            },
            "files" to { FilesPageSample() },
            "settings" to { SettingsScreen(state = sampleSettingsState()) },
        )

        compose.setContent {
            // 不用 remember 包一层:lint 的 RememberReturnType 在这里会误判,
            // 而且 ContextThemeWrapper 很轻,重组时重建一次没有代价。
            val themed = ContextThemeWrapper(app, ThemeStore.all.first { it.key == themeKey }.style)
            CompositionLocalProvider(LocalContext provides themed) {
                LinNasTheme {
                    Box(Modifier.fillMaxSize().background(LocalLinNasColors.current.ink)) {
                        pages[pageIndex].second()
                    }
                }
            }
        }

        for (theme in ThemeStore.all) {
            themeKey = theme.key
            compose.waitForIdle()
            for ((index, page) in pages.withIndex()) {
                pageIndex = index
                compose.waitForIdle()
                compose.onRoot().captureRoboImage("src/test/snapshots/theme_${theme.key}_${page.first}.png")
            }
        }
    }

    // ---------------------------------------------------------------- 分享接收
    @Test
    fun shareReceiverScreen() {
        val state = ShareReceiverState(
            initialFiles = ShareReceiverData.fileRows(
                listOf(
                    ShareFile(
                        uri = "content://media/1",
                        name = "IMG_20261204_2312.jpg",
                        size = 3_412_000L,
                        mime = "image/jpeg",
                    ),
                    ShareFile(
                        uri = "content://media/2",
                        name = "Screenrecording-2026-12-04.mp4",
                        size = 48_120_000L,
                        mime = "video/mp4",
                    ),
                    ShareFile(
                        uri = "content://media/3",
                        name = "notes.txt",
                        size = -1L,
                        mime = "text/plain",
                    ),
                ),
            ),
            text = "Weekend trip photos, park them here first.",
        )
        state.selectTarget(ShareTarget.STORAGE)
        state.applyDir("/lib1/share/2026-12")
        capture("share_receiver") {
            ShareReceiverScreen(state = state, actions = ShareReceiverActions())
        }
    }

    @Test
    fun shareReceiverPickerScreen() {
        val state = ShareReceiverState(
            initialFiles = ShareReceiverData.fileRows(
                listOf(
                    ShareFile(
                        uri = "content://media/1",
                        name = "IMG_20261204_2312.jpg",
                        size = 3_412_000L,
                        mime = "image/jpeg",
                    ),
                ),
            ),
            text = "",
        )
        state.selectTarget(ShareTarget.STORAGE)
        state.applyDir("/lib1/Camera")
        state.applyLibs(
            listOf(
                Library(id = "lib1", name = "Photos", path = "D:/nas/photos"),
                Library(id = "lib2", name = "Movies", path = "D:/nas/movies"),
            ),
        )
        state.openPicker()
        state.beginPickerLoad("/lib1/Camera")
        state.applyPickerFolders(
            listOf(
                Entry(name = "2025", isDir = true, size = 0, modTime = 0),
                Entry(name = "2026", isDir = true, size = 0, modTime = 0),
                Entry(name = "Screenshots", isDir = true, size = 0, modTime = 0),
                Entry(name = "cover.jpg", isDir = false, size = 2_048_000, modTime = 0),
            ),
        )
        capture("share_receiver_picker") {
            ShareReceiverScreen(state = state, actions = ShareReceiverActions())
        }
    }

    @Test
    fun shareReceiverWorkingScreen() {
        val state = ShareReceiverState(
            initialFiles = ShareReceiverData.fileRows(
                listOf(
                    ShareFile(
                        uri = "content://media/1",
                        name = "IMG_20261204_2312.jpg",
                        size = 3_412_000L,
                        mime = "image/jpeg",
                    ),
                    ShareFile(
                        uri = "content://media/2",
                        name = "clip.mp4",
                        size = 48_120_000L,
                        mime = "video/mp4",
                    ),
                    ShareFile(
                        uri = "content://media/3",
                        name = "clip-2.mp4",
                        size = 10_000_000L,
                        mime = "video/mp4",
                    ),
                ),
            ),
            text = "",
        )
        val total = 61_532_000L
        state.beginWorking(ShareReceiverData.progressLabel(2, 3, "clip.mp4"))
        state.progress(
            ShareReceiverData.progressLabel(2, 3, "clip.mp4"),
            ShareReceiverData.fraction(3_412_000L, 1_200_000L, total),
            ShareReceiverData.bytesText(3_412_000L, 1_200_000L, total),
        )
        capture("share_receiver_working") {
            ShareReceiverScreen(state = state, actions = ShareReceiverActions())
        }
    }

    @Test
    fun shareReceiverErrorScreen() {
        val state = ShareReceiverState(
            initialFiles = ShareReceiverData.fileRows(
                listOf(
                    ShareFile(
                        uri = "content://media/1",
                        name = "IMG_20261204_2312.jpg",
                        size = 3_412_000L,
                        mime = "image/jpeg",
                    ),
                    ShareFile(
                        uri = "content://media/2",
                        name = "clip.mp4",
                        size = 48_120_000L,
                        mime = "video/mp4",
                    ),
                ),
            ),
            text = "",
        )
        state.selectTarget(ShareTarget.STORAGE)
        state.applyDir("/lib1/share/2026-12")
        state.beginWorking(ShareReceiverData.progressLabel(2, 2, "clip.mp4"))
        state.fail("Read timed out")
        capture("share_receiver_error") {
            ShareReceiverScreen(state = state, actions = ShareReceiverActions())
        }
    }

}
