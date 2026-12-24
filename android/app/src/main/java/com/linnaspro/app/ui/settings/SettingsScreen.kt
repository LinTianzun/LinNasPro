package com.linnaspro.app.ui.settings

import androidx.compose.runtime.mutableIntStateOf
import com.linnaspro.app.compose.LinNasType

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.linnaspro.app.R
import com.linnaspro.app.compose.LocalLinNasColors
import com.linnaspro.app.ui.compose.ScreenTopBar

/**
 * 设置页的 UI 状态。
 *
 * 一个 Activity([PreferencesActivity])持有一份;各分区的状态对象直接复用既有 Compose 屏
 * ([SettingsConnectionState] / [SettingsContentState] / [SettingsAdminState] /
 * [SettingsAppearanceState] / [SettingsHomeState]),因此与旧 XML 设置页的展示口径完全一致。
 */
@Stable
class SettingsUiState {
    /** 当前分区;默认「外观」(旧 `PreferencesActivity.start(ctx)` 无 section 时的行为)。 */
    var section by mutableStateOf(SettingsSection.APPEARANCE)

    /** 是否显示「管理与维护」分区(旧 `SettingsState.canAdmin`)。 */
    var canAdmin by mutableStateOf(false)

    val home = SettingsHomeState()
    val connection = SettingsConnectionState()
    val content = SettingsContentState()
    val admin = SettingsAdminState()
    val appearance = SettingsAppearanceState()

    /** 「关于」分区:服务器地址 / 账号 / 是否设置口令。 */
    var serverHost by mutableStateOf("")
    var accountLabel by mutableStateOf("")
    var tokenSet by mutableStateOf(false)

    /** 「传输」分区:服务端全局传输策略(管理员可改)。 */
    val serverTransfer = ServerTransferState()

    /** 「传输」分区:下载目录名 + 上传限速。 */
    var downloadName by mutableStateOf("")
    var uploadLimitOn by mutableStateOf(false)
    var uploadLimitText by mutableStateOf(SettingsLogic.UPLOAD_LIMIT_DEFAULT_KBPS.toString())

    /** 「安全」分区:生物识别。 */
    var bioEnabled by mutableStateOf(false)
    var bioAvailable by mutableStateOf(false)
}

/** 服务端传输策略的可编辑副本(Compose 状态)。 */
class ServerTransferState {
    var maxUploads by mutableIntStateOf(3)
    var maxDownloads by mutableIntStateOf(3)
    var uploadLimitKBps by mutableIntStateOf(0)
    var downloadLimitKBps by mutableIntStateOf(0)
    var throttleDuringPlayback by mutableStateOf(true)

    fun toValues() = SettingsLogic.ServerTransferValues(
        maxUploads = maxUploads,
        maxDownloads = maxDownloads,
        uploadLimitKBps = uploadLimitKBps,
        downloadLimitKBps = downloadLimitKBps,
        throttleDuringPlayback = throttleDuringPlayback,
    )

    fun apply(v: SettingsLogic.ServerTransferValues) {
        maxUploads = v.maxUploads
        maxDownloads = v.maxDownloads
        uploadLimitKBps = v.uploadLimitKBps
        downloadLimitKBps = v.downloadLimitKBps
        throttleDuringPlayback = v.throttleDuringPlayback
    }
}

/** 设置页的全部交互回调(纯事件,便于快照测试用默认空实现渲染)。 */
class SettingsActions(
    val onBack: () -> Unit = {},
    val onSection: (SettingsSection) -> Unit = {},
    val onHomeCategory: (Int) -> Unit = {},
    // 连接
    val onScan: () -> Unit = {},
    val onManual: () -> Unit = {},
    val onQrPair: () -> Unit = {},
    val onLogin: () -> Unit = {},
    val onLogout: () -> Unit = {},
    val onChangeToken: () -> Unit = {},
    val onSysInfo: () -> Unit = {},
    val onRetrust: () -> Unit = {},
    // 内容
    val onDevices: () -> Unit = {},
    val onVault: () -> Unit = {},
    val onCollections: () -> Unit = {},
    val onSpace: () -> Unit = {},
    val onTrash: () -> Unit = {},
    val onShares: () -> Unit = {},
    // 管理
    val onAudit: () -> Unit = {},
    val onSessions: () -> Unit = {},
    val onUsers: () -> Unit = {},
    val onWol: () -> Unit = {},
    val onMaintenance: () -> Unit = {},
    val onLibAdmin: () -> Unit = {},
    val onVersionCheck: () -> Unit = {},
    // 外观
    val onTheme: (Int) -> Unit = {},
    val onLanguage: (String) -> Unit = {},
    // 传输
    val onLimitToggle: (Boolean) -> Unit = {},
    val onLimitText: (String) -> Unit = {},
    val onSaveLimit: () -> Unit = {},
    val onPickDownloadDir: () -> Unit = {},
    val onOpenBackup: () -> Unit = {},
    val onOpenBackupDevices: () -> Unit = {},
    // 传输:服务端策略保存(并发/限速/播放降速)
    val onSaveServerTransfer: (SettingsLogic.ServerTransferValues) -> Unit = {},
    // 安全
    val onBio: (Boolean) -> Unit = {},
    val onChangePassword: () -> Unit = {},
    // 关于
    val onOpenAbout: () -> Unit = {},
)

/**
 * 设置页(App 唯一设置入口)。
 *
 * 结构:顶栏([ScreenTopBar]) + 分区胶囊条([SectionChipRow]) + 当前分区内容。
 * 旧 XML 设置页(`pageSettings` + 5 个 ComposeView + `SettingsTabController.showSettingsPage`)
 * 的多页切换被这个 Composable 内部状态替代。
 */
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    actions: SettingsActions = SettingsActions(),
    modifier: Modifier = Modifier,
) {
    val colors = LocalLinNasColors.current
    Column(modifier = modifier.fillMaxSize().background(colors.ink)) {
        ScreenTopBar(title = stringResource(R.string.settings_title), onBack = actions.onBack)
        SectionChipRow(selected = state.section, canAdmin = state.canAdmin, onSelect = actions.onSection)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            when (state.section) {
                SettingsSection.HOME -> SettingsHomeScreen(
                    state = state.home,
                    onCategory = actions.onHomeCategory,
                )

                SettingsSection.CONNECT -> SettingsConnectionScreen(
                    state = state.connection,
                    onScan = actions.onScan,
                    onManual = actions.onManual,
                    onQrPair = actions.onQrPair,
                    onLogin = actions.onLogin,
                    onLogout = actions.onLogout,
                    onChangeToken = actions.onChangeToken,
                    onBio = actions.onBio,
                    onSysInfo = actions.onSysInfo,
                    onRetrust = actions.onRetrust,
                )

                SettingsSection.CONTENT -> SettingsContentScreen(
                    state = state.content,
                    onDevices = actions.onDevices,
                    onVault = actions.onVault,
                    onCollections = actions.onCollections,
                    onSpace = actions.onSpace,
                    onTrash = actions.onTrash,
                    onShares = actions.onShares,
                )

                SettingsSection.ADMIN -> SettingsAdminScreen(
                    state = state.admin,
                    onAudit = actions.onAudit,
                    onSessions = actions.onSessions,
                    onUsers = actions.onUsers,
                    onWol = actions.onWol,
                    onMaintenance = actions.onMaintenance,
                    onLibAdmin = actions.onLibAdmin,
                    onVersionCheck = actions.onVersionCheck,
                )

                SettingsSection.APPEARANCE -> SettingsAppearanceScreen(
                    state = state.appearance,
                    onPickTheme = actions.onTheme,
                    onPickLanguage = actions.onLanguage,
                )

                SettingsSection.TRANSFER -> SettingsTransferScreen(
                    serverTransfer = state.serverTransfer.toValues(),
                    canEditServerTransfer = state.canAdmin,
                    onSaveServerTransfer = actions.onSaveServerTransfer,
                    limitOn = state.uploadLimitOn,
                    limitText = state.uploadLimitText,
                    downloadName = state.downloadName,
                    onLimitToggle = actions.onLimitToggle,
                    onLimitText = actions.onLimitText,
                    onSaveLimit = actions.onSaveLimit,
                    onPickDownloadDir = actions.onPickDownloadDir,
                    onOpenBackup = actions.onOpenBackup,
                    onOpenBackupDevices = actions.onOpenBackupDevices,
                )

                SettingsSection.SECURITY -> SettingsSecurityScreen(
                    bioEnabled = state.bioEnabled,
                    bioAvailable = state.bioAvailable,
                    onBio = actions.onBio,
                    onOpenSessions = actions.onSessions,
                    onChangePassword = actions.onChangePassword,
                    onLogout = actions.onLogout,
                )

                SettingsSection.ABOUT -> SettingsAboutScreen(
                    appVersionLabel = state.home.appVersionLabel,
                    serverVersionLabel = state.home.serverVersionLabel,
                    serverHost = state.serverHost,
                    accountLabel = state.accountLabel,
                    tokenSet = state.tokenSet,
                    onOpenVersionCheck = actions.onVersionCheck,
                    onOpenAbout = actions.onOpenAbout,
                )
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** 分区胶囊条:横向滚动,管理员才出现「管理」;每项来自 [SettingsSection.forUser]。 */
@Composable
private fun SectionChipRow(
    selected: SettingsSection,
    canAdmin: Boolean,
    onSelect: (SettingsSection) -> Unit,
) {
    val colors = LocalLinNasColors.current
    Box(
        Modifier
            .fillMaxWidth()
            // P2-7:横向胶囊列表右侧被裁,两端加渐隐遮罩(左/右各 24dp)。
            .drawWithContent {
                drawContent()
                val edge = 24.dp.toPx()
                val mask = Brush.horizontalGradient(
                    listOf(colors.ink.copy(alpha = 1f), Color.Transparent),
                    startX = 0f, endX = edge,
                )
                drawRect(brush = mask)
                val maskEnd = Brush.horizontalGradient(
                    listOf(Color.Transparent, colors.ink.copy(alpha = 1f)),
                    startX = size.width - edge, endX = size.width,
                )
                drawRect(brush = maskEnd)
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SettingsSection.forUser(canAdmin).forEach { section ->
                val on = section == selected
                val shape = RoundedCornerShape(50)
                Box(
                    modifier = Modifier
                        // P2-7:胶囊触控命中区提到 48dp(视觉高度不变,靠上下 padding 撑大)。
                        .heightIn(min = 48.dp)
                        .clip(shape)
                        .background(if (on) colors.primary else colors.surfaceHigh)
                        .border(1.dp, if (on) colors.primary else colors.outline, shape)
                        .clickable { onSelect(section) }
                        .padding(horizontal = 16.dp, vertical = 7.dp),
                ) {
                    Text(
                        text = stringResource(section.titleRes),
                        fontSize = LinNasType.BODY_SMALL.sp,
                        color = if (on) colors.onPrimary else colors.textDim,
                        fontWeight = if (on) FontWeight.Medium else FontWeight.Normal,
                    )
                }
            }
        }
    }
}