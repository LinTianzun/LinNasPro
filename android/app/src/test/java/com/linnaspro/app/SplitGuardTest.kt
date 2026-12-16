package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.regex.Pattern

/**
 * Android 拆分护栏(棘轮):防「切块间隙丢顶层声明」。
 *
 * 背景:2026-12 服务端/Web 拆分都出过「切块脚本按行号切片,间隙里的函数静默丢弃」
 * 的回归。Android 拆分虽每步经 gradle 编译+单测验证,但编译只报「调用方找不到」——
 * 纯声明丢失(无调用方或调用方同批丢失)可能拖到运行时才炸。本测试钉住:
 * 每个拆分批次的「拆分前声明基线」必须全部出现在拆分结果(主文件+新文件)的并集里。
 *
 * splitBaselines 是拆分时记录的基线(棘轮:新批次拆分后追加,已有条目只增不删);
 * 基线里出现而并集里没有的名字 = 被切块间隙吃掉了。
 */
class SplitGuardTest {

    private fun mainDir(): File {
        val candidates = listOf(
            "src/main/java/com/linnaspro/app",
            "app/src/main/java/com/linnaspro/app",
            "../app/src/main/java/com/linnaspro/app",
        )
        for (c in candidates) {
            val f = File(c)
            if (f.isDirectory) return f
        }
        throw IllegalStateException("main source dir not found")
    }

    private val splitBatches = listOf<Pair<String, List<String>>>(
        Pair("OfflineDownloader.kt", listOf("OfflineDownloadRanges.kt", "OfflineDownloadWorker.kt")),
        Pair("VaultSeriesLogic.kt", listOf("VaultSeriesHelpers.kt", "VaultSeriesMenus.kt", "VaultSeriesEntries.kt", "VaultSeriesDrill.kt")),
        Pair("ui/files/FilesList.kt", listOf("ui/files/FilesListRows.kt", "ui/files/FilesListCards.kt")),
        Pair("ui/media/MediaScreen.kt", listOf("ui/media/MediaScreenData.kt", "ui/media/MediaScreenRows.kt", "ui/media/MediaScreenStates.kt")),
        Pair("ui/home/HomeScreen.kt", listOf("ui/home/HomeScreenData.kt", "ui/home/HomeScreenWidgets.kt", "ui/home/HomeScreenCards.kt")),
        Pair("ui/vault/VaultScreen.kt", listOf("ui/vault/VaultBreadcrumb.kt", "ui/vault/VaultTopBar.kt", "ui/vault/VaultPanels.kt", "ui/vault/VaultRows.kt", "ui/vault/VaultOverview.kt")),
        Pair("ui/player/PlayerSheets.kt", listOf("ui/player/PlayerSheetOptions.kt", "ui/player/PlayerSheetRows.kt", "ui/player/PlayerLandSheets.kt")),
        Pair("ui/share/ShareReceiverScreen.kt", listOf("ui/share/ShareReceiverData.kt")),
    )

    // 拆分时记录的声明基线(由 gen_baselines.py 从各批次拆分前原文生成)。
    
    // 拆分时记录的声明基线(由 gen_baselines.py 从各批次拆分前原文生成)。
        private val splitBaselines: Map<String, List<String>> = mapOf(
        "OfflineDownloader.kt" to listOf("OfflineDownloadWorker", "OfflineDownloader", "splitDownloadRanges"),
        "VaultSeriesLogic.kt" to listOf("SERIES_COLORS", "addToSeries", "batchRemoveFromSeries", "beginSeriesAddContent", "buildSeriesRows", "confirmBatchRemoveFromSeries", "confirmDeleteSeries", "decorateSeries", "drillRows", "enrichEntries", "enterSeriesDir", "enterSeriesSelection", "exitSeriesSelection", "goSeriesList", "goVaultRoot", "listSeriesChildren", "loadSeries", "mergeSeriesPaths", "moveSeriesEntry", "mutateSelectedToFiles", "openSeries", "openSeriesEntry", "orderedRow", "planSeriesEntries", "planSeriesRows", "playAllInSeries", "prefetchQueueChildren", "prefetchSeriesChildren", "promptCreateSeries", "promptRenameSeries", "refreshSeries", "removeFromSeries", "reorderSeriesEntries", "seriesChildRow", "seriesDirEntries", "seriesDrillTo", "seriesDrillUp", "seriesQueueDeep", "seriesQueueFlat", "seriesQueueOf", "seriesReorderPaths", "seriesRowIsDir", "seriesRowItem", "seriesSheets", "seriesUser", "setSeriesCover", "showAddToSeries", "showCoverColors", "showSeriesEntryMenu", "showSeriesMenu", "thumbFor", "toggleSeriesSelection", "toggleSeriesView"),
        "ui/files/FilesList.kt" to listOf("BadgeIcon", "ExtraRow", "FileGridCard", "FileListRowItem", "FilesExtra", "FilesList", "FilesListState", "LibCard", "LibChip", "ReadOnlyBanner", "RootExtrasCard", "RowMeta", "ThumbImage", "UploadFailedBanner", "libDiskOf", "libUsedFraction", "rowDisplayName", "rowIcon", "rowKey", "rowKeys", "rowMetaKind", "rowMetaText", "rowThumb", "rowVpath", "thumbPlaceholder"),
        "ui/media/MediaScreen.kt" to listOf("BOTTOM_PADDING", "EmptyState", "ErrorState", "FolderRow", "FolderUpBar", "GridContent", "LazyGridLoadMore", "LazyListLoadMore", "ListContent", "LoadingFooter", "MediaCell", "MediaHeaderAction", "MediaRow", "MediaScreen", "MediaScreenState", "MediaThumb", "MonthHeaderRow", "SectionHeaderRow", "Skeleton", "placeholderOf", "watchRowEntry"),
        "ui/home/HomeScreen.kt" to listOf("BackupRows", "HeroCard", "HomeCard", "HomeQuick", "HomeScreen", "HomeSection", "IconTile", "QuickGrid", "RecentRows", "StatCell", "TaskRow", "TasksBody", "ThinBar", "WatchRows", "mbToBytes"),
        "ui/vault/VaultScreen.kt" to listOf("BottomBar", "CrumbChevron", "CrumbChip", "EmptyPanel", "HeaderIcon", "LockedPanel", "ProgressPanel", "SelectionBar", "SeriesCrumbRow", "VaultBreadcrumb", "VaultHeroHeader", "VaultMenuItem", "VaultOverview", "VaultRootCard", "VaultRow", "VaultScreen", "VaultTopBar", "VaultUiState", "clickableNoRipple", "vaultPathLabel"),
        "ui/player/PlayerSheets.kt" to listOf("CardBorder", "CardBorderDark", "CardBottom", "CardBottomDark", "CardTop", "CardTopDark", "EpisodeSearchField", "IconBody", "IconBodyDark", "IconStrong", "IconStrongDark", "LandContent", "LandEpisodesState", "LandHeader", "LandSheetState", "LoopRow", "MoreCell", "OptionBorder", "OptionBorderDark", "OptionFill", "OptionFillDark", "OptionRow", "PlayerEpisodeList", "PlayerEpisodeRow", "PlayerEpisodesSheet", "PlayerLandEpisodes", "PlayerLandSheet", "PlayerMessageSections", "PlayerMessageSheet", "PlayerMoreSections", "PlayerMoreSheet", "PlayerOptionSheet", "PlayerSettingsSections", "PlayerSettingsSheet", "PlayerSheetCard", "RowBorder", "RowBorderDark", "RowFill", "RowFillDark", "SectionTitle", "SegmentFill", "SegmentFillDark", "SegmentRow", "SegmentUnderline", "SegmentUnderlineDark", "SettingHint", "SheetHeader", "SwitchRow", "TextBody", "TextBodyDark", "TextDim", "TextDimDark", "TextSection", "TextSectionDark", "TextStrong", "TextStrongDark", "darkPlayerGlass"),
        "ui/share/ShareReceiverScreen.kt" to listOf("Brick", "CancelUploadDialog", "ErrorBody", "FileRow", "LoginRequiredDialog", "ProgressTrack", "ReadyBody", "ReadyFooter", "ShareFileKind", "SharePhase", "ShareReceiverActions", "ShareReceiverData", "ShareReceiverScreen", "ShareReceiverState", "ShareTarget", "TargetRow", "WorkingBody", "drawableOf", "leadIconOf", "shareText"),
    )

    // 顶层声明:行首无缩进的 fun/val/var/class/object/enum class/sealed interface/interface
    // (可带 internal/private/public 与 suspend 前缀);名字可能带接收者 Foo.bar,取末段。
    private val declRe = Pattern.compile(
        "^(?:internal |private |public |)?(?:suspend )?" +
            "(?:fun |val |var |class |object |enum class |sealed interface |interface )" +
            "([A-Za-z_][A-Za-z0-9_]*(?:\\.[A-Za-z_][A-Za-z0-9_]*)*)",
    )

    private fun topLevelDecls(text: String): Set<String> {
        val out = mutableSetOf<String>()
        for (line in text.split("\n")) {
            if (line.startsWith(" ") || line.startsWith("\t")) continue
            val m = declRe.matcher(line)
            if (m.find()) {
                out.add(m.group(1).substringAfterLast("."))
            }
        }
        return out
    }

    @Test
    fun splitDeclarationsPreserved() {
        val main = mainDir()
        for ((orig, parts) in splitBatches) {
            val baseline = splitBaselines[orig] ?: continue
            val union = mutableSetOf<String>()
            // 主文件(拆分后保留骨架)自身也算拆分结果的一部分
            union.addAll(topLevelDecls(File(main, orig).readText()))
            for (part in parts) {
                union.addAll(topLevelDecls(File(main, part).readText()))
            }
            val missing = baseline.filter { it !in union }.sorted()
            assertTrue(
                "$orig 拆分丢失了 ${missing.size} 个顶层声明: ${missing.joinToString(", ")}\n" +
                    "(切块间隙被丢弃;基线里登记的名字是否在结果文件里?)",
                missing.isEmpty(),
            )
        }
    }

    @Test
    fun selfCheckDetectsDroppedDeclaration() {
        val orig = "package x\n\ninternal fun kept() {}\nfun dropped() {}\n"
        val parts = "package x\n\ninternal fun kept() {}\n"
        val lost = topLevelDecls(orig).filter { it !in topLevelDecls(parts) }
        assertEquals(listOf("dropped"), lost)
    }
}
