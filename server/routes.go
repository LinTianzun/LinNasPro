package main

import "net/http"

// routeAccess 描述一条路由的预期访问级别。它只用于声明与回归测试
// (见 route_test.go),真正的鉴权仍由 withToken / authorize 决定,
// 避免把「路由表」当成第二套权限实现而出现两处不一致。
type routeAccess int

const (
	// accessPublic 免 token(健康检查、登录状态、登录)。
	accessPublic routeAccess = iota
	// accessUser 任意已登录角色(admin/user/viewer)可访问的读写接口。
	accessUser
	// accessAdmin 仅管理员可访问。
	accessAdmin
)

// apiRoute 是挂在 /api 子 mux 上的一条路由。
// Method 为空表示不限制方法(沿用旧版 HandleFunc("/path") 的语义);
// Path 是子 mux 上注册的完整模式:因为 /api/ 前缀包装没有 StripPrefix,
// 子 mux 看到的仍是 "/api/..." 全路径。
// Handler 直接写方法表达式(如 (*Server).handleHealth),注册时再绑定到具体 Server。
type apiRoute struct {
	Method  string
	Path    string
	Access  routeAccess
	Handler func(*Server, http.ResponseWriter, *http.Request)
}

// publicPaths 是免 token 的接口白名单(withToken 直接放行)。
// 分享页 / 配对接口注册在更具体的路径上、根本不会进入 withToken,
// 因此不在此列。
var publicPaths = map[string]bool{
	"/api/health":          true,
	"/api/auth/status":     true,
	"/api/auth/login":      true,
	"/api/setup/status":    true,
	"/api/server/tls":      true,
	"/api/server/tls/cert": true,
}

// apiRoutes 是所有 /api 路由的声明式清单。新增接口时先在这里登记,
// 再同步维护 nonAdminRead*/nonAdminWrite*(route_test.go 会做交叉校验)。
var apiRoutes = []apiRoute{
	{http.MethodGet, "/api/health", accessPublic, (*Server).handleHealth},
	{http.MethodGet, "/api/libs", accessUser, (*Server).handleListLibs},
	{http.MethodPost, "/api/libs", accessAdmin, (*Server).handleAddLib},
	{http.MethodDelete, "/api/libs", accessAdmin, (*Server).handleRemoveLib},
	{http.MethodGet, "/api/disks", accessUser, (*Server).handleDisks},
	// 总览仪表盘(所有登录角色可访问)
	{http.MethodGet, "/api/overview", accessUser, (*Server).handleOverview},
	// 跨设备播放进度(按账号隔离,所有登录角色可读写自己的进度)
	{http.MethodGet, "/api/playback", accessUser, (*Server).handlePlaybackGet},
	{http.MethodPost, "/api/playback", accessUser, (*Server).handlePlaybackSet},
	{http.MethodGet, "/api/playback/recent", accessUser, (*Server).handlePlaybackRecent},
	// 媒体合集(按账号隔离,所有登录角色可管理自己的合集)
	{http.MethodGet, "/api/collections", accessUser, (*Server).handleCollectionsList},
	{http.MethodPost, "/api/collections", accessUser, (*Server).handleCollectionsCreate},
	{http.MethodPost, "/api/collections/update", accessUser, (*Server).handleCollectionsUpdate},
	{http.MethodPost, "/api/collections/delete", accessUser, (*Server).handleCollectionsDelete},
	// 我的收藏(按账号隔离,所有登录角色可管理自己的收藏)
	{http.MethodGet, "/api/favorites", accessUser, (*Server).handleFavoritesList},
	{http.MethodPost, "/api/favorites", accessUser, (*Server).handleFavoritesAdd},
	{http.MethodDelete, "/api/favorites", accessUser, (*Server).handleFavoritesRemove},
	// 收藏夹(收藏分组,按账号隔离)
	{http.MethodGet, "/api/favfolders", accessUser, (*Server).handleFavFoldersList},
	{http.MethodPost, "/api/favfolders", accessUser, (*Server).handleFavFoldersCreate},
	{http.MethodPost, "/api/favfolders/update", accessUser, (*Server).handleFavFoldersUpdate},
	{http.MethodPost, "/api/favfolders/delete", accessUser, (*Server).handleFavFoldersDelete},
	{http.MethodPost, "/api/favfolders/entries", accessUser, (*Server).handleFavFoldersEntriesAdd},
	{http.MethodPost, "/api/favfolders/entries/remove", accessUser, (*Server).handleFavFoldersEntriesRemove},
	{http.MethodPost, "/api/favfolders/entries/move", accessUser, (*Server).handleFavFoldersEntriesMove},
	{http.MethodGet, "/api/favfolders/entries", accessUser, (*Server).handleFavFoldersEntriesGet},
	{http.MethodPost, "/api/collections/entries", accessUser, (*Server).handleCollectionsEntriesAdd},
	{http.MethodPost, "/api/collections/entries/remove", accessUser, (*Server).handleCollectionsEntriesRemove},
	{http.MethodPost, "/api/collections/entries/reorder", accessUser, (*Server).handleCollectionsEntriesReorder},
	{http.MethodGet, "/api/collections/entries", accessUser, (*Server).handleCollectionEntries},
	{http.MethodGet, "/api/collections/media", accessUser, (*Server).handleCollectionsMedia},
	// 存储空间分析:汇总 / 大文件 / 重复文件候选
	{http.MethodGet, "/api/storage/summary", accessUser, (*Server).handleStorageSummary},
	{http.MethodGet, "/api/storage/large", accessUser, (*Server).handleStorageLarge},
	{http.MethodGet, "/api/storage/breakdown", accessUser, (*Server).handleStorageBreakdown},
	// 一键清理建议(重复/大文件/长期未动聚合,只读)
	{http.MethodGet, "/api/storage/suggestions", accessUser, (*Server).handleStorageSuggestions},
	{http.MethodPost, "/api/storage/duplicates/scan", accessUser, (*Server).handleStorageDupScan},
	{http.MethodGet, "/api/storage/duplicates", accessUser, (*Server).handleStorageDupStatus},
	// 存储空间趋势(按小时快照)与物理磁盘健康(支持 ?lib=<库ID> 按存储库过滤)
	{http.MethodGet, "/api/storage/trend", accessUser, (*Server).handleStorageTrend},
	// 磁盘健康属于系统级信息,非管理员名单里没有登记 → 仅管理员
	{http.MethodGet, "/api/disks/health", accessAdmin, (*Server).handleDisksHealth},
	// 校验巡检(批次 2):快速/深度签名,单飞可取消,只报告不修改
	{http.MethodPost, "/api/storage/patrol/start", accessUser, (*Server).handlePatrolStart},
	{http.MethodGet, "/api/storage/patrol/status", accessUser, (*Server).handlePatrolStatus},
	{http.MethodPost, "/api/storage/patrol/cancel", accessUser, (*Server).handlePatrolCancel},
	{http.MethodGet, "/api/storage/patrol/last", accessUser, (*Server).handlePatrolLast},
	// 自动整理(批次 4):规则 CRUD、预览、执行、撤销与作业历史(仅管理员)
	{http.MethodGet, "/api/organize/rules", accessAdmin, (*Server).handleOrganizeRules},
	{http.MethodPost, "/api/organize/rules", accessAdmin, (*Server).handleOrganizeRules},
	{http.MethodPut, "/api/organize/rules", accessAdmin, (*Server).handleOrganizeRules},
	{http.MethodDelete, "/api/organize/rules", accessAdmin, (*Server).handleOrganizeRuleDelete},
	{http.MethodPost, "/api/organize/preview", accessAdmin, (*Server).handleOrganizePreview},
	{http.MethodPost, "/api/organize/run", accessAdmin, (*Server).handleOrganizeRun},
	{http.MethodPost, "/api/organize/cancel", accessAdmin, (*Server).handleOrganizeCancel},
	{http.MethodGet, "/api/organize/status", accessAdmin, (*Server).handleOrganizeStatus},
	{http.MethodGet, "/api/organize/jobs", accessAdmin, (*Server).handleOrganizeJobs},
	{http.MethodPost, "/api/organize/undo", accessAdmin, (*Server).handleOrganizeUndo},
	// 告警记录:列表与标记已读(任意登录角色,只影响已读状态)
	{http.MethodGet, "/api/alerts", accessUser, (*Server).handleAlerts},
	{http.MethodPost, "/api/alerts/ack", accessUser, (*Server).handleAlertsAck},
	// 通知中心:上传 / 备份 / 索引 / 磁盘告警的统一入口
	{http.MethodGet, "/api/notifications", accessUser, (*Server).handleNotifications},
	{http.MethodPost, "/api/notifications/ack", accessUser, (*Server).handleNotificationsAck},
	// 首次启动向导:状态免登录读取,完成标记仅管理员
	{http.MethodGet, "/api/setup/status", accessPublic, (*Server).handleSetupStatus},
	{http.MethodPost, "/api/setup/complete", accessAdmin, (*Server).handleSetupComplete},
	{http.MethodGet, "/api/ls", accessUser, (*Server).handleList},
	{http.MethodGet, "/api/size", accessUser, (*Server).handleSize},
	{http.MethodGet, "/api/info", accessUser, (*Server).handleInfo},
	{http.MethodGet, "/api/subtitle", accessUser, (*Server).handleSubtitleList},
	{http.MethodGet, "/api/subtitle/content", accessUser, (*Server).handleSubtitleContent},
	{http.MethodGet, "/api/raw", accessUser, (*Server).handleRaw},
	{http.MethodGet, "/api/stream", accessUser, (*Server).handleStream},
	{http.MethodGet, "/api/thumb", accessUser, (*Server).handleThumb},
	// R20:视频进度条悬停预览(指定时间点抽帧),与 thumb 同走 Resolve + accessUser 守卫。
	{http.MethodGet, "/api/video/frame", accessUser, (*Server).handleVideoFrame},
	{http.MethodGet, "/api/search", accessUser, (*Server).handleSearch},
	// 跨库按类型列文件(我的文件 → 按类型)
	{http.MethodGet, "/api/files/by-kind", accessUser, (*Server).handleFilesByKind},
	// 左栏徽标计数聚合(一条请求替代 5 次 by-kind + 4 个列表)
	{http.MethodGet, "/api/counts", accessUser, (*Server).handleCounts},
	{http.MethodGet, "/api/search/content", accessUser, (*Server).handleSearchContent},
	{http.MethodGet, "/api/content/status", accessUser, (*Server).handleContentStatus},
	{http.MethodGet, "/api/media", accessUser, (*Server).handleMedia},
	{http.MethodGet, "/api/media/stats", accessUser, (*Server).handleMediaStats},
	{http.MethodGet, "/api/media/doc", accessUser, (*Server).handleDocRead},
	// EPUB 内嵌图片(assetID 由 OPF manifest 派生,不拼接文件路径;仅登录角色可读)。
	{http.MethodGet, "/api/media/doc/asset", accessUser, (*Server).handleDocAsset},
	// 文档 / 小说阅读进度跨设备同步(按账号隔离,last-write-wins by at)。
	{http.MethodGet, "/api/doc/progress", accessUser, (*Server).handleDocProgressGet},
	{http.MethodPost, "/api/doc/progress", accessUser, (*Server).handleDocProgressSet},
	// 文档 / 小说书签与书单跨设备同步(按账号隔离,书签条目级 LWW + 书单整单 LWW,均含删除墓碑)。
	{http.MethodGet, "/api/doc/saved", accessUser, (*Server).handleDocSavedGet},
	{http.MethodPost, "/api/doc/saved", accessUser, (*Server).handleDocSavedSync},
	{http.MethodGet, "/api/index/status", accessUser, (*Server).handleIndexStatus},
	// 重建 / 对账会触发全库磁盘遍历与索引写入,属于系统级维护,仅管理员可发起
	{http.MethodPost, "/api/reindex", accessAdmin, (*Server).handleReindex},
	{http.MethodPost, "/api/index/refresh", accessAdmin, (*Server).handleIndexRefresh},
	{http.MethodPost, "/api/mkdir", accessUser, (*Server).handleMkdir},
	{http.MethodPost, "/api/rename", accessUser, (*Server).handleRename},
	{http.MethodPost, "/api/delete", accessUser, (*Server).handleDelete},
	{http.MethodPost, "/api/upload/init", accessUser, (*Server).handleUploadInit},
	{http.MethodGet, "/api/upload/status", accessUser, (*Server).handleUploadStatus},
	{http.MethodPost, "/api/upload/chunk", accessUser, (*Server).handleUploadChunk},
	{http.MethodPost, "/api/upload/complete", accessUser, (*Server).handleUploadComplete},
	{http.MethodPost, "/api/upload/abort", accessUser, (*Server).handleUploadAbort},

	// 统一任务中心(上传 / 下载 / 照片备份):按账号隔离,状态变更经 SSE 推送。
	// 控制类接口用字面量路径 + ?id=(与 /api/shares?id= 同风格),避免路径参数
	// 触发三端契约护栏(api_contract_test.go 提取不到带 ${id} 的模板字面量)。
	// stream(字面量)与各控制字面量都显式登记。
	{http.MethodGet, "/api/tasks", accessUser, (*Server).handleTaskList},
	{http.MethodGet, "/api/tasks/stream", accessUser, (*Server).handleTaskStream},
	{http.MethodGet, "/api/tasks/get", accessUser, (*Server).handleTaskGet},
	{http.MethodPost, "/api/tasks/pause", accessUser, (*Server).handleTaskPause},
	{http.MethodPost, "/api/tasks/resume", accessUser, (*Server).handleTaskResume},
	{http.MethodPost, "/api/tasks/cancel", accessUser, (*Server).handleTaskCancel},
	{http.MethodDelete, "/api/tasks/remove", accessUser, (*Server).handleTaskRemove},

	// 下载任务(Phase 3):zip 打包后台生成 + Range 下发;单文件登记。
	// 控制类用字面量路径 + ?id=(与任务中心同风格),过三端契约护栏。
	{http.MethodPost, "/api/downloads/zip", accessUser, (*Server).handleDownloadZip},
	{http.MethodPost, "/api/downloads/raw", accessUser, (*Server).handleDownloadRaw},
	{http.MethodGet, "/api/downloads/file", accessUser, (*Server).handleDownloadFile},
	// 一次性下载票据:登录后签发 60 秒短票据,兑换成免 token 的直链(用后即焚)。
	{http.MethodPost, "/api/downloads/ticket", accessUser, (*Server).handleDownloadTicket},

	// 目录选择器 / 编辑存储库 / 文件移动复制
	// fs/dirs 会读取服务器任意绝对路径的目录结构,仅用于管理员的「添加/编辑存储库」,
	// 因此只允许 admin;普通用户浏览文件走 /api/ls(受存储库根目录限制)。
	{http.MethodGet, "/api/fs/dirs", accessAdmin, (*Server).handleFsDirs},
	{http.MethodPost, "/api/fs/mkdir", accessAdmin, (*Server).handleFsMkdir},
	{http.MethodPost, "/api/libs/update", accessAdmin, (*Server).handleLibUpdate},
	{http.MethodPost, "/api/libs/media-hide", accessAdmin, (*Server).handleMediaHide},
	{http.MethodPost, "/api/move", accessUser, (*Server).handleMove},
	{http.MethodPost, "/api/copy", accessUser, (*Server).handleCopy},

	// 系统设置(GET 任意登录角色,写仅管理员)
	{http.MethodGet, "/api/settings", accessUser, (*Server).handleSettingsInfo},
	{http.MethodPost, "/api/settings", accessAdmin, (*Server).handleSettingsUpdate},
	// 用户反馈 → GitHub Issues(任意登录角色可提交,含 viewer)
	{http.MethodGet, "/api/feedback/status", accessUser, (*Server).handleFeedbackStatus},
	{http.MethodGet, "/api/feedback/history", accessUser, (*Server).handleFeedbackHistory},
	{http.MethodPost, "/api/feedback", accessUser, (*Server).handleFeedbackSubmit},

	// 隐私保险箱(隐藏目录 + 密码门禁)
	{http.MethodGet, "/api/vault/status", accessUser, (*Server).handleVaultStatus},
	{http.MethodPost, "/api/vault/setup", accessAdmin, (*Server).handleVaultSetup},
	{http.MethodPost, "/api/vault/password", accessAdmin, (*Server).handleVaultChangePassword},
	{http.MethodPost, "/api/vault/unlock", accessUser, (*Server).handleVaultUnlock},
	{http.MethodPost, "/api/vault/lock", accessUser, (*Server).handleVaultLock},
	{http.MethodGet, "/api/vault/ls", accessUser, (*Server).handleVaultList},
	{http.MethodGet, "/api/vault/roots", accessUser, (*Server).handleVaultRoots},
	{http.MethodGet, "/api/vault/flat", accessUser, (*Server).handleVaultFlat},
	{http.MethodPost, "/api/vault/upload", accessUser, (*Server).handleVaultUpload},
	{http.MethodGet, "/api/vault/raw", accessUser, (*Server).handleVaultRaw},
	// 保险箱视频转码桥:导出为一次性地址,再交给 /api/stream?force=1 走转码。
	{http.MethodPost, "/api/vault/temp", accessUser, (*Server).handleVaultTemp},
	{http.MethodGet, "/api/vault/temp/status", accessUser, (*Server).handleVaultTempStatus},
	{http.MethodPost, "/api/vault/temp/cancel", accessUser, (*Server).handleVaultTempCancel},
	{http.MethodGet, "/api/vault/temp/jobs", accessUser, (*Server).handleVaultTempJobs},
	{http.MethodGet, "/api/temp", accessUser, (*Server).handleTempMedia},
	{http.MethodGet, "/api/vault/thumb", accessUser, (*Server).handleVaultThumb},
	{http.MethodPost, "/api/vault/delete", accessUser, (*Server).handleVaultDelete},
	{http.MethodPost, "/api/vault/mkdir", accessUser, (*Server).handleVaultMkdir},
	{http.MethodGet, "/api/vault/series", accessUser, (*Server).handleVaultSeriesList},
	{http.MethodPost, "/api/vault/series", accessUser, (*Server).handleVaultSeriesCreate},
	{http.MethodPost, "/api/vault/series/update", accessUser, (*Server).handleVaultSeriesUpdate},
	{http.MethodPost, "/api/vault/series/delete", accessUser, (*Server).handleVaultSeriesDelete},
	{http.MethodPost, "/api/vault/series/entries", accessUser, (*Server).handleVaultSeriesEntries},
	{http.MethodPost, "/api/vault/series/entries/remove", accessUser, (*Server).handleVaultSeriesRemoveEntries},
	{http.MethodPost, "/api/vault/series/cover", accessUser, (*Server).handleVaultSeriesCover},
	{http.MethodPost, "/api/vault/series/reorder", accessUser, (*Server).handleVaultSeriesReorder},
	{http.MethodGet, "/api/vault/dupes", accessUser, (*Server).handleVaultDupStatus},
	{http.MethodPost, "/api/vault/dupes/scan", accessUser, (*Server).handleVaultDupScan},
	{http.MethodGet, "/api/vault/integrity", accessUser, (*Server).handleVaultIntegrityStatus},
	{http.MethodPost, "/api/vault/integrity/scan", accessUser, (*Server).handleVaultIntegrityScan},
	{http.MethodPost, "/api/vault/import", accessUser, (*Server).handleVaultImport},
	{http.MethodPost, "/api/vault/export", accessUser, (*Server).handleVaultExport},
	{http.MethodGet, "/api/vault/tasks", accessUser, (*Server).handleVaultTaskList},
	{http.MethodPost, "/api/vault/tasks/pause", accessUser, (*Server).handleVaultTaskPause},
	{http.MethodPost, "/api/vault/tasks/resume", accessUser, (*Server).handleVaultTaskResume},
	{http.MethodGet, "/api/vault/task", accessUser, (*Server).handleVaultTaskGet},
	{http.MethodPost, "/api/vault/migrate", accessAdmin, (*Server).handleVaultMigrate},
	{http.MethodPost, "/api/vault/rename", accessUser, (*Server).handleVaultRename},
	{http.MethodPost, "/api/vault/move", accessUser, (*Server).handleVaultMove},
	{http.MethodPost, "/api/vault/copy", accessUser, (*Server).handleVaultCopy},
	{http.MethodPost, "/api/vault/info", accessUser, (*Server).handleVaultInfo},
	{http.MethodGet, "/api/vault/zip", accessUser, (*Server).handleVaultZip},

	// 设备管理
	{http.MethodGet, "/api/devices", accessUser, (*Server).handleDevices},
	{http.MethodPost, "/api/devices/clear", accessAdmin, (*Server).handleDevicesClear},
	{http.MethodPost, "/api/devices/update", accessAdmin, (*Server).handleDevicesUpdate},
	{http.MethodPost, "/api/devices/kick", accessAdmin, (*Server).handleDeviceKick},

	// 安全:多用户 / 会话 / 操作日志 / 分享链接
	{http.MethodGet, "/api/auth/status", accessPublic, (*Server).handleAuthStatus},
	{http.MethodPost, "/api/auth/login", accessPublic, (*Server).handleAuthLogin},
	{http.MethodGet, "/api/auth/me", accessUser, (*Server).handleAuthMe},
	// 个人中心:展示名 + 头像(头像 URL 也走 /api/auth/ 前缀,复用非管理员白名单)
	{http.MethodGet, "/api/auth/profile", accessUser, (*Server).handleAuthProfileGet},
	{http.MethodPost, "/api/auth/profile", accessUser, (*Server).handleAuthProfileUpdate},
	{http.MethodGet, "/api/auth/avatar", accessUser, (*Server).handleAuthAvatarGet},
	{http.MethodPost, "/api/auth/avatar", accessUser, (*Server).handleAuthAvatarPost},
	{http.MethodDelete, "/api/auth/avatar", accessUser, (*Server).handleAuthAvatarDelete},
	{http.MethodPost, "/api/auth/logout", accessUser, (*Server).handleAuthLogout},
	{http.MethodGet, "/api/auth/sessions", accessUser, (*Server).handleAuthSessions},
	{http.MethodPost, "/api/auth/revoke", accessUser, (*Server).handleAuthRevoke},
	{http.MethodGet, "/api/users", accessAdmin, (*Server).handleUsersList},
	{http.MethodPost, "/api/users", accessAdmin, (*Server).handleUsersCreate},
	{http.MethodDelete, "/api/users", accessAdmin, (*Server).handleUsersDelete},
	{http.MethodPost, "/api/users/update", accessAdmin, (*Server).handleUsersUpdate},
	// 修改自己的密码:任意登录角色
	{http.MethodPost, "/api/users/password", accessUser, (*Server).handleUsersPassword},
	{http.MethodGet, "/api/audit", accessAdmin, (*Server).handleAuditList},
	{http.MethodPost, "/api/shares", accessUser, (*Server).handleSharesCreate},
	{http.MethodGet, "/api/shares", accessUser, (*Server).handleSharesList},
	{http.MethodGet, "/api/shares/qr", accessUser, (*Server).handleSharesQR},
	{http.MethodGet, "/api/shares/access", accessUser, (*Server).handleShareAccess},
	{http.MethodDelete, "/api/shares", accessUser, (*Server).handleSharesDelete},
	{http.MethodPost, "/api/shares/update", accessUser, (*Server).handleSharesUpdate},
	// 上传收集箱(只上传不浏览;创建者审核后归档)
	{http.MethodGet, "/api/inbox", accessUser, (*Server).handleInboxList},
	{http.MethodPost, "/api/inbox", accessUser, (*Server).handleInboxCreate},
	{http.MethodDelete, "/api/inbox", accessUser, (*Server).handleInboxDelete},
	{http.MethodPost, "/api/inbox/archive", accessUser, (*Server).handleInboxArchive},
	{http.MethodPost, "/api/inbox/discard", accessUser, (*Server).handleInboxDiscard},
	{http.MethodPost, "/api/inbox/update", accessUser, (*Server).handleInboxUpdate},
	{http.MethodPost, "/api/inbox/restore", accessUser, (*Server).handleInboxRestore},
	{http.MethodGet, "/api/inbox/qr/view", accessUser, (*Server).handleInboxQR},
	{http.MethodGet, "/api/inbox/file/download", accessUser, (*Server).handleInboxFile},

	// 远程访问(Tailscale)与开机自启:读任意登录角色,写仅管理员
	{http.MethodGet, "/api/remote", accessUser, (*Server).handleRemoteInfo},
	{http.MethodPost, "/api/remote/serve", accessAdmin, (*Server).handleRemoteServe},
	{http.MethodGet, "/api/autostart", accessUser, (*Server).handleAutostartGet},
	{http.MethodPost, "/api/autostart", accessAdmin, (*Server).handleAutostartSet},

	// 回收站
	{http.MethodGet, "/api/trash", accessUser, (*Server).handleTrashList},
	{http.MethodGet, "/api/trash/thumb", accessUser, (*Server).handleTrashThumb},
	{http.MethodPost, "/api/trash/restore", accessUser, (*Server).handleTrashRestore},
	{http.MethodPost, "/api/trash/delete", accessUser, (*Server).handleTrashDelete},
	{http.MethodPost, "/api/trash/empty", accessUser, (*Server).handleTrashEmpty},

	// 维护(立即清理回收站/转码缓存,管理员)
	{http.MethodPost, "/api/maintenance/cleanup", accessAdmin, (*Server).handleMaintenanceCleanup},

	// 打包下载(文件夹/多选 → zip 流)
	{http.MethodGet, "/api/zip", accessUser, (*Server).handleZip},
	// ZIP 预览与安全解压(只读预览 + 后台解压任务,限条目/总量/压缩比)
	{http.MethodGet, "/api/zip/list", accessUser, (*Server).handleZipList},
	{http.MethodPost, "/api/zip/extract", accessUser, (*Server).handleZipExtract},
	{http.MethodGet, "/api/zip/extract/status", accessUser, (*Server).handleZipExtractStatus},
	{http.MethodPost, "/api/zip/extract/cancel", accessUser, (*Server).handleZipExtractCancel},

	// Android 客户端在线更新(v1.8.0)
	// HTTPS 状态与证书指纹:免登录,配对页要在登录前展示指纹供用户核对。
	{http.MethodGet, "/api/server/tls", accessPublic, (*Server).handleServerTLS},
	// 浏览器侧的证书信任引导:证书本身是公开信息(它就贴在 HTTPS 端点上),
	// 所以下载接口免登录——用户正是在浏览器拦截、还没装证书的时候才需要它。
	{http.MethodGet, "/api/server/tls/cert", accessPublic, (*Server).handleServerTLSCert},
	// 往系统信任库里写东西属于系统级操作,只有管理员能动。
	{http.MethodPost, "/api/server/tls/trust", accessAdmin, (*Server).handleServerTLSTrust},

	{http.MethodGet, "/api/app/version", accessUser, (*Server).handleAppVersion},
	{http.MethodGet, "/api/app/apk", accessUser, (*Server).handleAppApk},
	{http.MethodGet, "/api/app/server-version", accessUser, (*Server).handleAppServerVersion},
	{http.MethodGet, "/api/app/server", accessUser, (*Server).handleAppServer},
	// 更新治理（仅管理员）：应用本地/GitHub 更新包并自动重启、回滚上一版本、清理旧更新包
	{http.MethodPost, "/api/app/server/apply", accessAdmin, (*Server).handleAppServerApply},
	{http.MethodPost, "/api/app/server/rollback", accessAdmin, (*Server).handleAppServerRollback},
	{http.MethodPost, "/api/app/server/cleanup", accessAdmin, (*Server).handleAppServerCleanup},

	// 相册备份偏好(按账号):目录 + 已备份指纹,重装 App 后可恢复,避免目录变化 / 重复备份
	{http.MethodGet, "/api/backup/prefs", accessUser, (*Server).handleBackupPrefsGet},
	{http.MethodPost, "/api/backup/prefs", accessUser, (*Server).handleBackupPrefsSet},
	{http.MethodPost, "/api/backup/exists", accessUser, (*Server).handleBackupExists},
	// 多设备照片备份:每台设备上报最近一次备份结果,Web 设备页汇总展示。
	{http.MethodGet, "/api/backup/devices", accessUser, (*Server).handleBackupDevices},
	{http.MethodGet, "/api/backup/command", accessUser, (*Server).handleBackupCommand},
	{http.MethodPost, "/api/backup/report", accessUser, (*Server).handleBackupReport},
	{http.MethodPost, "/api/backup/devices/delete", accessUser, (*Server).handleBackupDeviceDelete},
	// 异地备份(系统级):状态、立即备份与恢复演练都仅管理员可访问。
	{http.MethodGet, "/api/system/backup/status", accessAdmin, (*Server).handleBackupStatus},
	{http.MethodPost, "/api/system/backup/run", accessAdmin, (*Server).handleBackupRun},
	{http.MethodPost, "/api/system/backup/verify", accessAdmin, (*Server).handleBackupVerify},

	// Wake-on-LAN 网络唤醒:查询任意登录角色,增删/发送仅管理员
	{http.MethodGet, "/api/wol", accessUser, (*Server).handleWolList},
	{http.MethodPost, "/api/wol", accessAdmin, (*Server).handleWolAdd},
	{http.MethodDelete, "/api/wol", accessAdmin, (*Server).handleWolDelete},
	{http.MethodPost, "/api/wol/send", accessAdmin, (*Server).handleWolSend},

	// 移动热点(手机不在同一网络时,由电脑开热点让手机接入)
	{http.MethodGet, "/api/hotspot", accessUser, (*Server).handleHotspotStatus},
	{http.MethodPost, "/api/hotspot", accessUser, (*Server).handleHotspotAction},
	// 任意文本二维码(热点 Wi-Fi 扫码加入等)
	{http.MethodGet, "/api/qr", accessUser, (*Server).handleQRText},
	// 「扫码直连」二维码(带短时效配对码):必须已登录才能签发,否则等于把凭据
	// 公开给同网段任何人。公开的 /pair 页用的是无凭据的 /api/pair/qr。
	{http.MethodGet, "/api/pair/qr/connect", accessUser, (*Server).handlePairQRConnect},
	// 在服务端所在电脑打开系统设置页(会操作服务器本机,仅管理员)
	{http.MethodPost, "/api/system/open", accessAdmin, (*Server).handleOpenSettings},

	// 对话空间:同一账号的 Web 与 Android 之间的私人收件箱
	{http.MethodGet, "/api/space/messages", accessUser, (*Server).handleSpaceMessages},
	{http.MethodGet, "/api/space/message", accessUser, (*Server).handleSpaceMessageOne},
	{http.MethodGet, "/api/space/events", accessUser, (*Server).handleSpaceEvents},
	{http.MethodPost, "/api/space/messages", accessUser, (*Server).handleSpaceSend},
	{http.MethodPost, "/api/space/share", accessUser, (*Server).handleSpaceShare},
	{http.MethodGet, "/api/space/status", accessUser, (*Server).handleSpaceStatus},
	{http.MethodPost, "/api/space/read", accessUser, (*Server).handleSpaceRead},
	{http.MethodPost, "/api/space/cleanup", accessUser, (*Server).handleSpaceCleanup},
	{http.MethodPost, "/api/space/messages/delete", accessUser, (*Server).handleSpaceDelete},
	{http.MethodGet, "/api/space/attachment", accessUser, (*Server).handleSpaceAttachment},
	{http.MethodGet, "/api/space/attachment/thumb", accessUser, (*Server).handleSpaceAttachmentThumb},
	{http.MethodPost, "/api/space/attachments/save", accessUser, (*Server).handleSpaceAttachmentSave},
	// 附件落盘目录(按账号):读取/设置相对 DataDir/space/drop 的子目录,发消息时把附件另存一份。
	{http.MethodGet, "/api/space/drop-dir", accessUser, (*Server).handleSpaceDropDirGet},
	{http.MethodPost, "/api/space/drop-dir", accessUser, (*Server).handleSpaceDropDirSet},
	{http.MethodGet, "/api/space/drop-dir/list", accessUser, (*Server).handleSpaceDropDirList},
	{http.MethodPost, "/api/space/drop-dir/mkdir", accessUser, (*Server).handleSpaceDropDirMkdir},
	{http.MethodPost, "/api/space/drop-files/delete", accessUser, (*Server).handleSpaceDropFileDelete},
	{http.MethodPost, "/api/space/drop-files/restore", accessUser, (*Server).handleSpaceDropFileRestore},
	// 后续分块 / 完成仍复用 /api/upload/chunk、/api/upload/complete
	{http.MethodPost, "/api/space/upload/init", accessUser, (*Server).handleSpaceUploadInit},
	// 会话 / 群聊(P2):会话列表与创建、成员管理、设备候选、下载审计
	{http.MethodGet, "/api/space/conversations", accessUser, (*Server).handleSpaceConversations},
	{http.MethodPost, "/api/space/conversations", accessUser, (*Server).handleSpaceCreateConversation},
	{http.MethodPost, "/api/space/conversations/update", accessUser, (*Server).handleSpaceUpdateConversation},
	{http.MethodPost, "/api/space/conversations/leave", accessUser, (*Server).handleSpaceLeaveConversation},
	{http.MethodDelete, "/api/space/conversations", accessUser, (*Server).handleSpaceDeleteConversation},
	{http.MethodGet, "/api/space/peers", accessUser, (*Server).handleSpacePeers},
	{http.MethodGet, "/api/space/downloads", accessUser, (*Server).handleSpaceDownloads},
	{http.MethodPost, "/api/space/messages/forward", accessUser, (*Server).handleSpaceForward},
	{http.MethodPost, "/api/space/attachments/zip", accessUser, (*Server).handleSpaceAttachmentsZip},
	// 交互态:收藏 / 置顶 / 表情回应 / 撤回 / 删除撤销 / 会话标记(刷新与换设备不丢失)
	{http.MethodPost, "/api/space/messages/star", accessUser, (*Server).handleSpaceStar},
	{http.MethodPost, "/api/space/messages/pin", accessUser, (*Server).handleSpacePin},
	{http.MethodPost, "/api/space/messages/reaction", accessUser, (*Server).handleSpaceReaction},
	{http.MethodPost, "/api/space/messages/recall", accessUser, (*Server).handleSpaceRecall},
	{http.MethodPost, "/api/space/messages/soft-delete", accessUser, (*Server).handleSpaceSoftDelete},
	{http.MethodPost, "/api/space/messages/restore", accessUser, (*Server).handleSpaceRestore},
	{http.MethodPost, "/api/space/conversations/flags", accessUser, (*Server).handleSpaceConvFlags},
	// 归档合集:按账号服务端同步(Web / Android 共用),换设备不丢。
	{http.MethodGet, "/api/space/archives", accessUser, (*Server).handleSpaceArchivesGet},
	{http.MethodPost, "/api/space/archives", accessUser, (*Server).handleSpaceArchivesSave},
	{http.MethodPost, "/api/space/archives/delete", accessUser, (*Server).handleSpaceArchivesDelete},

	// 视频画质增强（门 2）：档位可用性与切换所有登录角色可用；管理操作仅管理员。
	{http.MethodGet, "/api/quality/profiles", accessUser, (*Server).handleQualityProfiles},
	{http.MethodPost, "/api/quality/profiles", accessAdmin, (*Server).handleQualityProfileCreate},
	{http.MethodPost, "/api/quality/profiles/update", accessAdmin, (*Server).handleQualityProfileUpdate},
	{http.MethodPost, "/api/quality/profiles/delete", accessAdmin, (*Server).handleQualityProfileDelete},
	{http.MethodPost, "/api/quality/profiles/toggle", accessAdmin, (*Server).handleQualityProfileToggle},
	{http.MethodGet, "/api/quality/settings", accessUser, (*Server).handleQualitySettingsGet},
	{http.MethodPost, "/api/quality/settings", accessAdmin, (*Server).handleQualitySettingsUpdate},
	{http.MethodGet, "/api/quality/available", accessUser, (*Server).handleQualityAvailable},
	{http.MethodPost, "/api/quality/activate", accessUser, (*Server).handleQualityActivate},
	{http.MethodPost, "/api/quality/filters/apply", accessUser, (*Server).handleQualityFilterBurn},
	{http.MethodGet, "/api/quality/superres/status", accessUser, (*Server).handleSuperResStatus},
	{http.MethodPost, "/api/quality/superres/generate", accessUser, (*Server).handleSuperResGenerate},

	// 外置工具生态(E01/E02/E03):available/activate 所有登录角色;
	// 预设库/条目 CRUD 仅管理员。票据兑换在 /api/stream 内由 toolTicketVPath 处理。
	{http.MethodGet, "/api/tools/available", accessUser, (*Server).handleToolsAvailable},
	{http.MethodPost, "/api/tools/activate", accessUser, (*Server).handleToolsActivate},
	{http.MethodGet, "/api/tools", accessAdmin, (*Server).handleToolsList},
	{http.MethodPost, "/api/tools", accessAdmin, (*Server).handleToolsCreate},
	{http.MethodPost, "/api/tools/update", accessAdmin, (*Server).handleToolsUpdate},
	{http.MethodPost, "/api/tools/toggle", accessAdmin, (*Server).handleToolsToggle},
	{http.MethodPost, "/api/tools/delete", accessAdmin, (*Server).handleToolsDelete},
	{http.MethodGet, "/api/tools/settings", accessAdmin, (*Server).handleToolsSettingsGet},
	{http.MethodPost, "/api/tools/settings", accessAdmin, (*Server).handleToolsSettingsUpdate},
	{http.MethodGet, "/api/tools/presets", accessAdmin, (*Server).handleToolsPresets},
	{http.MethodPost, "/api/tools/from-preset", accessAdmin, (*Server).handleToolsFromPreset},
	{http.MethodGet, "/api/tools/schema", accessAdmin, (*Server).handleToolsSchema},
}
