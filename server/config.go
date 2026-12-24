package main

import (
	"fmt"
	"strings"
	"time"
)

// Version of LinNasPro server.
const Version = "2.0.70"

// DefaultPort is the port LinNasPro listens on by default.
//
// 刻意与上游 LinNAS(52700)错开:两套系统要能在同一台机器上并存,
// 端口相同会导致后启动的一方 bind 失败。详见 docs/COEXISTENCE.md。
const DefaultPort = 52780

// Config holds all server configuration.
type Config struct {
	Port int `json:"port"` // HTTP listen port
	// TLSEnabled 是否额外开启 HTTPS 监听(与 HTTP 并存,老客户端不受影响)。
	TLSEnabled bool `json:"tlsEnabled"`
	// TLSPort HTTPS 端口,默认 DefaultTLSPort(52782),与 HTTP / UDP 发现 / 上游全部错开。
	TLSPort int    `json:"tlsPort,omitempty"`
	Host    string // listen address, "" = all interfaces
	Token   string // shared access token; empty = no auth (LAN only)
	// TokenSetAt 是全局访问口令最后一次被设置的时刻(Unix 秒)。
	// 它给「一把永远不过期的万能钥匙」加了绝对寿命:口令设置超过
	// globalTokenMaxAge 后就不再被接受,管理员必须重新设置一次。
	// 0 = 未知(老配置没有这个键),按「不追溯判死」处理,见 LoadConfig。
	TokenSetAt int64     `json:"tokenSetAt,omitempty"`
	DataDir    string    // where LinNasPro keeps its own data (config etc.)
	VaultDir   string    // 隐私保险箱目录(默认放在第一个可写存储库里,如 H:\NAS\.linNasVault)
	Libraries  []Library // registered storage libraries
	// LibSeq 是存储库 ID 的单调序号(只增不减),保证删除库后 ID 永不被复用,
	// 否则依赖 "lib:<id>" 前缀的保险箱令牌会跨库串台。
	LibSeq int `json:"libSeq,omitempty"`
	// Tray 静默/开机启动时是否驻留系统托盘(关闭 = 只跑后台服务,不显示托盘图标)。
	Tray bool `json:"tray"`
	// IdleLockMinutes 会话闲置多少分钟后自动锁定(需重新登录),默认 7 天。
	// 手机上长期挂着的客户端不应因为过一夜就掉登录,所以默认窗口放宽到一周。
	IdleLockMinutes int `json:"idleLockMinutes,omitempty"`
	// SessionMaxDays 会话最大存活天数(自登录起算,不因活跃而延长);0 = 不限制。默认 30。
	// 与 IdleLockMinutes 互补:闲置锁定管「长期不用」,这里管「一直用也终会过期」——
	// 否则被盗 token 只要持续发请求就永远不会失效。
	SessionMaxDays int `json:"sessionMaxDays"`
	// TrashRetentionDays 回收站保留天数,超过后自动清理;0 = 不自动清理。默认 30。
	// 刻意不加 omitempty:0(关闭)也需要能持久化。
	TrashRetentionDays int `json:"trashRetentionDays"`
	// TrashMaxMB 回收站容量上限(MB),超出后按「最旧优先」淘汰;0 = 不限制。默认 10240。
	// 保留天数只能限制「多久」,删掉一个大目录就能立刻撑爆磁盘,所以再加一层字节上限。
	TrashMaxMB int `json:"trashMaxMB"`
	// TranscodeCacheMB 转码缓存上限(MB),超出按最久未用淘汰;0 = 不限制。默认 2048。
	TranscodeCacheMB int `json:"transcodeCacheMB"`
	// IndexRefreshSeconds 索引自动对账间隔(秒),用于发现资源管理器等外部改动;0 = 关闭。默认 120。
	// 刻意不加 omitempty:0(关闭)也需要能持久化。
	IndexRefreshSeconds int `json:"indexRefreshSeconds"`
	// SpaceWarnPercent 单库可用空间百分比低于该值时给出告警。默认 10。
	SpaceWarnPercent int `json:"spaceWarnPercent"`
	// SpaceCriticalPercent 单库可用空间百分比低于该值时给出更严重的告警。默认 3。
	SpaceCriticalPercent int `json:"spaceCriticalPercent"`
	// SpaceQuotaMB 每个账号的对话空间附件配额(MB),默认 10240。
	SpaceQuotaMB int `json:"spaceQuotaMB"`
	// SpaceMaxFileMB 对话空间单附件上限(MB),默认 5120。
	SpaceMaxFileMB int `json:"spaceMaxFileMB"`
	// 传输限速与并发(服务端全局,Web / Android 都能改,改完立即生效)。
	// 限速单位 KB/s,0 = 不限;并发为 0 表示用默认值(3)。
	MaxUploads             int  `json:"maxUploads"`
	MaxDownloads           int  `json:"maxDownloads"`
	UploadLimitKBps        int  `json:"uploadLimitKBps"`
	DownloadLimitKBps      int  `json:"downloadLimitKBps"`
	ThrottleDuringPlayback bool `json:"throttleDuringPlayback"`

	// MaxFileMB 全局单文件上传上限(MB):init 按声明大小拦、complete 按实际
	// 落盘大小复核;0 = 不限制。库上传走这里,对话空间附件另有 SpaceMaxFileMB。
	// 防止超大文件把盘写满。
	//
	// 新装默认 defaultMaxFileMB(10 GB);升级时若老配置里没有这个键,按 0
	// (不限制)解释,避免老用户升级后突然被拦(见 LoadConfig 的 rawKeys 分支)。
	MaxFileMB int `json:"maxFileMB"`
	// SpaceRetentionDays 对话消息保留天数;0 = 不自动删除。默认 0。
	SpaceRetentionDays int `json:"spaceRetentionDays"`
	// BackupEnabled 是否启用定时异地备份(仅应用状态,不含媒体文件)。
	BackupEnabled bool `json:"backupEnabled"`
	// BackupTarget 备份目标目录:本机绝对路径或 UNC 共享(如 \\NAS\backup)。
	BackupTarget string `json:"backupTarget,omitempty"`
	// BackupIntervalHours 自动备份间隔(小时),默认 24。
	BackupIntervalHours int `json:"backupIntervalHours,omitempty"`
	// BackupKeep 保留最近多少份归档,默认 7。
	BackupKeep int `json:"backupKeep,omitempty"`
	// BackupPassword 归档加密口令;空 = 不加密。接口只回传是否已设置。
	BackupPassword string `json:"backupPassword,omitempty"`
	// BackupDrillDays 备份恢复演练周期(天):0 = 关闭(默认);1–30 天时后台
	// 定期对最近一次成功归档做只读校验,结果进入备份状态与告警中心。
	BackupDrillDays int `json:"backupDrillDays,omitempty"`
	// WolHosts 记住的 Wake-on-LAN 主机列表。
	WolHosts []WolHost `json:"wolHosts,omitempty"`
	// ServerName 用户自定义的服务器显示名(如「客厅NAS」),空 = 默认 "LinNasPro"。
	ServerName string `json:"serverName,omitempty"`
	// FeedbackRepo / FeedbackToken 是「用户反馈 → GitHub Issues」通道配置。
	// 仓库格式 owner/repo;Token 为有该仓库 Issues 写权限的 GitHub Token。
	// 环境变量 LINNAS_FEEDBACK_REPO / LINNAS_FEEDBACK_TOKEN 优先于这里的配置;
	// 接口只回传是否已设置,绝不回传 Token 明文。
	FeedbackRepo  string `json:"feedbackRepo,omitempty"`
	FeedbackToken string `json:"feedbackToken,omitempty"`
}

// globalTokenExpired 报告全局访问口令是否已超过绝对寿命上限。
//
// TokenSetAt==0 表示「不知道这把口令是什么时候设的」——老配置没有这个键,
// 或者用户从老版本升级上来。这时不追溯判死(否则升级即全场掉线),
// 但也不假装它安全:设置页会提示「未记录签发时间,建议重新设置一次」。
func (c Config) globalTokenExpired(now time.Time) bool {
	if c.Token == "" || c.TokenSetAt <= 0 {
		return false
	}
	return now.Sub(time.Unix(c.TokenSetAt, 0)) > globalTokenMaxAge
}

// globalTokenAge 返回全局口令已使用多久(0 = 未知)。
func (c Config) globalTokenAge(now time.Time) time.Duration {
	if c.TokenSetAt <= 0 {
		return 0
	}
	d := now.Sub(time.Unix(c.TokenSetAt, 0))
	if d < 0 {
		return 0
	}
	return d
}

// DisplayName 返回用于界面展示的服务器名(未设置则回退 "LinNasPro")。
func (c Config) DisplayName() string {
	if n := strings.TrimSpace(c.ServerName); n != "" {
		return n
	}
	return "LinNasPro"
}

// 默认值(0 表示用户显式关闭,与「未设置」区分)。
const (
	// defaultIdleLockMinutes 会话闲置超时默认 7 天(10080 分钟)。
	// 旧版默认是 30 分钟,加载配置时会自动迁移(见 LoadConfig)。
	defaultIdleLockMinutes = 7 * 24 * 60
	// legacyIdleLockMinutes 旧版默认值;仅用于识别「从未改过」的配置并迁移。
	legacyIdleLockMinutes = 30

	// defaultSessionMaxDays 会话绝对存活上限默认 30 天(0 = 不限制)。
	defaultSessionMaxDays = 30

	defaultTrashRetentionDays = 30
	// defaultTrashMaxMB 回收站容量上限默认 10 GB(0 = 不限制)。
	defaultTrashMaxMB           = 10240
	defaultTranscodeCacheMB     = 2048
	defaultSpaceWarnPercent     = 10
	defaultSpaceCriticalPercent = 3
	defaultSpaceQuotaMB         = 10240
	defaultSpaceMaxFileMB       = 5120
	// defaultMaxFileMB 全局单文件上传上限默认 10 GB(0 = 不限制)。
	defaultMaxFileMB = 10240

	defaultBackupIntervalHours = 24
	defaultBackupKeep          = 7
	// defaultBackupDrillDays 备份恢复演练默认关闭(0);maxBackupDrillDays 为允许的上限。
	defaultBackupDrillDays = 0
	maxBackupDrillDays     = 30
)

// globalTokenMaxAge 是全局访问口令的绝对寿命上限。
//
// 全局口令是「一把钥匙开全站」,而且它不像会话那样有闲置超时与账号停用开关——
// 历史上它一旦设置就永远有效,泄露后没有任何办法让它失效,只能靠人工改配置。
// 这里给它一个硬性上限:设置超过该时长后服务端不再接受这把口令,管理员
// 必须在设置页重新设一次(改口令即换一把新钥匙)。
//
// 90 天是刻意选的:足够长,不会打断「半年没动过设置页」的正常用户;
// 又足够短,能把一把泄露的万能钥匙的有效期压到可接受的范围内。
const globalTokenMaxAge = 90 * 24 * time.Hour

// Library is one registered storage location (e.g. H:\, I:\).
type Library struct {
	ID       string   `json:"id"`       // short stable id, e.g. "lib1"
	Name     string   `json:"name"`     // display name, e.g. "磁盘"
	Path     string   `json:"path"`     // absolute filesystem path
	ReadOnly bool     `json:"readOnly"` // disallow uploads/deletes
	Enabled  bool     `json:"enabled"`  // whether it is served
	Exclude  []string `json:"exclude"`  // 相对子目录黑名单(隐藏且不索引),如 "U盘备份"
	// MediaHide 标记为「不在媒体库展示」的路径:相对库根、正斜杠(文件或目录)。
	// 这些路径仍索引、仍可在文件浏览/搜索中访问,只是不出现在媒体库(视频/图片/音乐)。
	MediaHide []string `json:"mediaHide"`
}

// String renders config for logging.
func (c Config) String() string {
	return fmt.Sprintf("LinNasPro v%s port=%d libs=%d", Version, c.Port, len(c.Libraries))
}

// LibraryByID finds a library by its id.
func (c *Config) LibraryByID(id string) *Library {
	for i := range c.Libraries {
		if c.Libraries[i].ID == id {
			return &c.Libraries[i]
		}
	}
	return nil
}
