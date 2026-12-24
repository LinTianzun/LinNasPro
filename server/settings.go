package main

import (
	"net/http"
	"runtime"
	"strings"
	"time"
)

// handleSettingsInfo GET /api/settings — 系统信息(只读)
func (s *Server) handleSettingsInfo(w http.ResponseWriter, r *http.Request) {
	// 回收站当前占用:设置页要在「容量上限」旁边直接显示,避免用户填了个数字
	// 却不知道离上限还有多远。
	_, trashUsedBytes := s.trashUsage()
	feedbackRepo, feedbackToken, feedbackTokenSource := s.feedbackEndpointConfig()
	info := map[string]any{
		"version":    Version,
		"serverName": s.cfg.ServerName,
		"port":       s.cfg.Port,
		"tray":       s.cfg.Tray,
		"host":       s.cfg.Host,
		"dataDir":    s.cfg.DataDir,
		"tokenSet":   s.cfg.Token != "",
		// tokenSetAt / tokenExpiresAt 让设置页能显示「这把口令什么时候设的、
		// 什么时候到期」,免得用户被 401 了才知道口令有寿命。
		"tokenSetAt":             s.cfg.TokenSetAt,
		"tokenExpiresAt":         s.globalTokenExpiresAt(),
		"tokenExpired":           s.cfg.globalTokenExpired(time.Now()),
		"libCount":               len(s.cfg.Libraries),
		"goos":                   runtime.GOOS,
		"goarch":                 runtime.GOARCH,
		"ffmpeg":                 findFFmpeg() != "",
		"vaultDir":               s.vaultDir(),
		"vaultRoots":             s.vaultRootsInfo(),
		"serverNow":              time.Now().Unix(),
		"idleLockMinutes":        s.auth.IdleMinutes(),
		"sessionMaxDays":         s.auth.MaxAgeDays(),
		"multiUser":              s.auth.MultiUser(),
		"userCount":              s.auth.UserCount(),
		"trashRetentionDays":     s.cfg.TrashRetentionDays,
		"trashMaxMB":             s.cfg.TrashMaxMB,
		"maxFileMB":              s.cfg.MaxFileMB,
		"maxUploads":             s.maxUploads(),
		"maxDownloads":           s.maxDownloads(),
		"uploadLimitKBps":        s.cfg.UploadLimitKBps,
		"downloadLimitKBps":      s.cfg.DownloadLimitKBps,
		"throttleDuringPlayback": s.cfg.ThrottleDuringPlayback,
		"trashUsedBytes":         trashUsedBytes,
		"transcodeCacheMB":       s.cfg.TranscodeCacheMB,
		"indexRefreshSeconds":    s.cfg.IndexRefreshSeconds,
		"spaceWarnPercent":       s.cfg.SpaceWarnPercent,
		"spaceCriticalPercent":   s.cfg.SpaceCriticalPercent,
		"spaceQuotaMB":           s.effectiveSpaceQuotaMB(),
		"spaceMaxFileMB":         s.effectiveSpaceMaxFileMB(),
		"spaceRetentionDays":     s.cfg.SpaceRetentionDays,
		"backupEnabled":          s.cfg.BackupEnabled,
		"backupTarget":           s.cfg.BackupTarget,
		"backupIntervalHours":    s.cfg.BackupIntervalHours,
		"backupKeep":             s.cfg.BackupKeep,
		"backupDrillDays":        s.cfg.BackupDrillDays,
		"backupPasswordSet":      s.cfg.BackupPassword != "",
		"feedbackRepo":           feedbackRepo,
		"feedbackTokenSet":       feedbackToken != "",
		"feedbackTokenSource":    feedbackTokenSource,
		"feedbackConfigured":     feedbackRepo != "" && feedbackToken != "",
	}
	if s.index != nil {
		st := s.index.Status()
		st["stats"] = s.index.Stats()
		info["index"] = st
	} else {
		info["index"] = nil
	}
	if vc, err := s.readVaultCfg(); err == nil {
		info["vaultExists"] = vc != nil
	}
	// 服务器绝对路径只对管理员可见:user/viewer 仍能读取其余系统信息(版本/配额等),
	// 但 dataDir / vaultDir / backupTarget 置空,避免向普通账号暴露宿主目录结构。
	// 字段保留是为了不改变响应 JSON 的形状。
	if u := userFrom(r); u != nil && u.Role != "admin" {
		info["dataDir"] = ""
		info["vaultDir"] = ""
		info["backupTarget"] = ""
		// vaultRoots 每项也带物理路径 dir,与上面三个字段同属绝对路径,同样只给管理员。
		if roots, ok := info["vaultRoots"].([]map[string]any); ok {
			for _, root := range roots {
				root["dir"] = ""
			}
		}
	}
	writeJSON(w, 200, info)
}

// globalTokenExpiresAt 返回全局访问口令的到期时刻(Unix 秒)。
// 0 表示「未设置口令」或「签发时刻未知」(老配置),前端据此不显示到期时间。
func (s *Server) globalTokenExpiresAt() int64 {
	if s.cfg.Token == "" || s.cfg.TokenSetAt <= 0 {
		return 0
	}
	return s.cfg.TokenSetAt + int64(globalTokenMaxAge/time.Second)
}

// handleSettingsUpdate POST /api/settings {token} — 修改访问口令(立即生效)
func (s *Server) handleSettingsUpdate(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Token                  *string `json:"token"`
		ServerName             *string `json:"serverName"`
		Port                   *int    `json:"port"`
		Tray                   *bool   `json:"tray"`
		IdleLockMinutes        *int    `json:"idleLockMinutes"`
		SessionMaxDays         *int    `json:"sessionMaxDays"`
		TrashRetentionDays     *int    `json:"trashRetentionDays"`
		TrashMaxMB             *int    `json:"trashMaxMB"`
		MaxFileMB              *int    `json:"maxFileMB"`
		MaxUploads             *int    `json:"maxUploads"`
		MaxDownloads           *int    `json:"maxDownloads"`
		UploadLimitKBps        *int    `json:"uploadLimitKBps"`
		DownloadLimitKBps      *int    `json:"downloadLimitKBps"`
		ThrottleDuringPlayback *bool   `json:"throttleDuringPlayback"`
		TranscodeCacheMB       *int    `json:"transcodeCacheMB"`
		IndexRefreshSeconds    *int    `json:"indexRefreshSeconds"`
		SpaceWarnPercent       *int    `json:"spaceWarnPercent"`
		SpaceCriticalPercent   *int    `json:"spaceCriticalPercent"`
		SpaceQuotaMB           *int    `json:"spaceQuotaMB"`
		SpaceMaxFileMB         *int    `json:"spaceMaxFileMB"`
		SpaceRetentionDays     *int    `json:"spaceRetentionDays"`
		BackupEnabled          *bool   `json:"backupEnabled"`
		BackupTarget           *string `json:"backupTarget"`
		BackupIntervalHours    *int    `json:"backupIntervalHours"`
		BackupKeep             *int    `json:"backupKeep"`
		BackupDrillDays        *int    `json:"backupDrillDays"`
		BackupPassword         *string `json:"backupPassword"`
		ClearBackupPassword    bool    `json:"clearBackupPassword"`
		FeedbackRepo           *string `json:"feedbackRepo"`
		FeedbackToken          *string `json:"feedbackToken"`
		ClearFeedbackToken     bool    `json:"clearFeedbackToken"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, 400, "请求格式错误")
		return
	}
	// 反馈通道配置先校验再改内存,避免一个字段非法却把前面的改动留在内存里。
	var feedbackRepoNorm *string
	if req.FeedbackRepo != nil {
		raw := strings.TrimSpace(*req.FeedbackRepo)
		if raw == "" {
			empty := ""
			feedbackRepoNorm = &empty
		} else if normalized, ok := normalizeFeedbackRepo(raw); ok {
			feedbackRepoNorm = &normalized
		} else {
			writeErr(w, 400, "GitHub 仓库格式应为 owner/repo（例如 LinTianzun/LinNasPro）")
			return
		}
	}
	if feedbackRepoNorm != nil {
		// 反馈仓库一旦生效就固定下来，避免通过设置接口被误改；更换需改服务端配置/环境变量。
		if curRepo, _, _ := s.feedbackEndpointConfig(); curRepo != "" && *feedbackRepoNorm != curRepo {
			writeErr(w, http.StatusConflict, "反馈仓库已固定为 "+curRepo+"，不能在页面修改；如需更换请编辑服务端 config.json 中的 feedbackRepo 或环境变量 LINNAS_FEEDBACK_REPO")
			return
		}
	}
	if req.FeedbackToken != nil && runeLen(strings.TrimSpace(*req.FeedbackToken)) > 512 {
		writeErr(w, 400, "GitHub Token 过长")
		return
	}
	if req.ClearFeedbackToken || (req.FeedbackToken != nil && strings.TrimSpace(*req.FeedbackToken) != "") {
		// Token 一旦生效（环境变量 / 发布包内置 / 配置）也固定下来，不允许通过接口替换或清除。
		if _, curToken, _ := s.feedbackEndpointConfig(); curToken != "" {
			next := ""
			if req.FeedbackToken != nil {
				next = strings.TrimSpace(*req.FeedbackToken)
			}
			if req.ClearFeedbackToken || next != curToken {
				writeErr(w, http.StatusConflict, "反馈 Token 已固定，不能在页面修改；如需更换请编辑服务端 config.json 中的 feedbackToken、环境变量 LINNAS_FEEDBACK_TOKEN，或重新构建发布包")
				return
			}
		}
	}
	// P0-2:写 cfg 可变字段的整段(改字段 + SaveConfig)必须持 cfgMu 写锁,
	// 与库增删/保险箱/WoL 等其它写 handler 串行,避免并发保存撕裂 config.json。
	s.cfgMu.Lock()
	defer s.cfgMu.Unlock()
	restartRequired := false
	if req.Port != nil {
		p := *req.Port
		if p < 1024 || p > 65535 {
			writeErr(w, 400, "端口需在 1024–65535 之间")
			return
		}
		if p != s.cfg.Port {
			s.cfg.Port = p
			restartRequired = true
		}
	}
	if req.Tray != nil && *req.Tray != s.cfg.Tray {
		s.cfg.Tray = *req.Tray
		// 已开启开机自启时同步改写启动脚本的 -tray 参数,下次开机生效。
		if autostartEnabled() {
			if err := autostartSetTray(s.cfg.Tray); err != nil {
				writeErr(w, 500, "保存托盘设置失败: "+err.Error())
				return
			}
		}
	}
	if req.Token != nil {
		s.cfg.Token = *req.Token
		// 记录签发时刻:全局口令有硬性绝对寿命(见 globalTokenMaxAge),
		// 过期后这把「万能钥匙」不再被接受,管理员必须重新设一次。
		// 设成空口令等于关闭访问控制,同样要清掉签发时刻,免得日后
		// 又设了口令时沿用一条旧的签发记录。
		if s.cfg.Token == "" {
			s.cfg.TokenSetAt = 0
		} else {
			s.cfg.TokenSetAt = time.Now().Unix()
		}
	}
	if req.ServerName != nil {
		n := strings.TrimSpace(*req.ServerName)
		if r := []rune(n); len(r) > 40 {
			n = string(r[:40])
		}
		s.cfg.ServerName = n
	}
	if req.IdleLockMinutes != nil {
		m := *req.IdleLockMinutes
		if m < 1 {
			m = 1
		}
		if m > 10080 {
			m = 10080
		}
		s.cfg.IdleLockMinutes = m
		s.auth.idle = time.Duration(m) * time.Minute
	}
	if req.SessionMaxDays != nil {
		d := *req.SessionMaxDays
		if d < 0 {
			d = 0
		}
		if d > 3650 {
			d = 3650
		}
		s.cfg.SessionMaxDays = d
		s.auth.SetMaxAge(d)
	}
	if req.TrashRetentionDays != nil {
		d := *req.TrashRetentionDays
		if d < 0 {
			d = 0
		}
		if d > 3650 {
			d = 3650
		}
		s.cfg.TrashRetentionDays = d
	}
	if req.TrashMaxMB != nil {
		mb := *req.TrashMaxMB
		if mb < 0 {
			mb = 0
		}
		// 上限 100 TB:再大就没有「上限」的意义了,同时避免 int 溢出。
		if mb > 100*1024*1024 {
			mb = 100 * 1024 * 1024
		}
		s.cfg.TrashMaxMB = mb
	}
	if req.MaxFileMB != nil {
		mb := *req.MaxFileMB
		if mb < 0 {
			mb = 0
		}
		// 上限 100 TB:与回收站一致,再大就没有「上限」的意义。
		if mb > 100*1024*1024 {
			mb = 100 * 1024 * 1024
		}
		s.cfg.MaxFileMB = mb
	}
	if req.MaxUploads != nil {
		n := *req.MaxUploads
		if n < 1 {
			n = 1
		}
		if n > 16 {
			n = 16
		}
		s.cfg.MaxUploads = n
	}
	if req.MaxDownloads != nil {
		n := *req.MaxDownloads
		if n < 1 {
			n = 1
		}
		if n > 16 {
			n = 16
		}
		s.cfg.MaxDownloads = n
	}
	if req.UploadLimitKBps != nil {
		v := *req.UploadLimitKBps
		if v < 0 {
			v = 0
		}
		// 上限 1 GB/s,再大就等于不限,填了也没意义。
		if v > 1024*1024 {
			v = 1024 * 1024
		}
		s.cfg.UploadLimitKBps = v
	}
	if req.DownloadLimitKBps != nil {
		v := *req.DownloadLimitKBps
		if v < 0 {
			v = 0
		}
		if v > 1024*1024 {
			v = 1024 * 1024
		}
		s.cfg.DownloadLimitKBps = v
	}
	if req.ThrottleDuringPlayback != nil {
		s.cfg.ThrottleDuringPlayback = *req.ThrottleDuringPlayback
	}
	if req.TranscodeCacheMB != nil {
		mb := *req.TranscodeCacheMB
		if mb < 0 {
			mb = 0
		}
		if mb > 1024*1024 {
			mb = 1024 * 1024
		}
		s.cfg.TranscodeCacheMB = mb
	}
	if req.IndexRefreshSeconds != nil {
		secs := *req.IndexRefreshSeconds
		if secs < 0 {
			secs = 0
		}
		if secs > 86400 {
			secs = 86400
		}
		s.cfg.IndexRefreshSeconds = secs
	}
	if req.SpaceWarnPercent != nil {
		p := *req.SpaceWarnPercent
		if p < 1 {
			p = 1
		}
		if p > 50 {
			p = 50
		}
		s.cfg.SpaceWarnPercent = p
	}
	if req.SpaceCriticalPercent != nil {
		p := *req.SpaceCriticalPercent
		if p < 1 {
			p = 1
		}
		if p > 20 {
			p = 20
		}
		s.cfg.SpaceCriticalPercent = p
	}
	if req.SpaceQuotaMB != nil {
		mb := *req.SpaceQuotaMB
		if mb < 1 {
			mb = 1
		}
		if mb > 1024*1024 {
			mb = 1024 * 1024
		}
		s.cfg.SpaceQuotaMB = mb
	}
	if req.SpaceMaxFileMB != nil {
		mb := *req.SpaceMaxFileMB
		if mb < 1 {
			mb = 1
		}
		if mb > 1024*1024 {
			mb = 1024 * 1024
		}
		s.cfg.SpaceMaxFileMB = mb
	}
	if req.SpaceRetentionDays != nil {
		days := *req.SpaceRetentionDays
		if days < 0 {
			days = 0
		}
		if days > 3650 {
			days = 3650
		}
		s.cfg.SpaceRetentionDays = days
	}
	if req.BackupEnabled != nil {
		s.cfg.BackupEnabled = *req.BackupEnabled
	}
	if req.BackupTarget != nil {
		target := strings.TrimSpace(*req.BackupTarget)
		if target != "" {
			// 提前创建并验证可写，避免保存后定时任务反复失败。
			abs, err := prepareBackupTarget(target, s.cfg.DataDir)
			if err != nil {
				writeErr(w, 400, err.Error())
				return
			}
			target = abs
		}
		s.cfg.BackupTarget = target
	}
	if req.BackupIntervalHours != nil {
		h := *req.BackupIntervalHours
		if h < 1 {
			h = 1
		}
		if h > 168 {
			h = 168
		}
		s.cfg.BackupIntervalHours = h
	}
	if req.BackupKeep != nil {
		k := *req.BackupKeep
		if k < 1 {
			k = 1
		}
		if k > 60 {
			k = 60
		}
		s.cfg.BackupKeep = k
	}
	if req.BackupDrillDays != nil {
		d := *req.BackupDrillDays
		// 0 = 关闭;有效区间 1–maxBackupDrillDays(含)。越界夹紧,避免脏值。
		if d < 0 {
			d = 0
		}
		if d > maxBackupDrillDays {
			d = maxBackupDrillDays
		}
		s.cfg.BackupDrillDays = d
	}
	if req.ClearBackupPassword {
		s.cfg.BackupPassword = ""
	} else if req.BackupPassword != nil {
		pw := strings.TrimSpace(*req.BackupPassword)
		if r := []rune(pw); len(r) > 128 {
			pw = string(r[:128])
		}
		if pw != "" {
			s.cfg.BackupPassword = pw
		}
	}
	if feedbackRepoNorm != nil {
		s.cfg.FeedbackRepo = *feedbackRepoNorm
	}
	if req.ClearFeedbackToken {
		s.cfg.FeedbackToken = ""
	} else if req.FeedbackToken != nil {
		if tok := strings.TrimSpace(*req.FeedbackToken); tok != "" {
			s.cfg.FeedbackToken = tok
		}
	}
	if err := s.cfg.SaveConfig(); err != nil {
		writeErr(w, 500, "保存配置失败: "+err.Error())
		return
	}
	fbRepo, fbToken, fbSource := s.feedbackEndpointConfigLocked()
	writeJSON(w, 200, map[string]any{
		"ok":                   true,
		"serverName":           s.cfg.DisplayName(),
		"port":                 s.cfg.Port,
		"tray":                 s.cfg.Tray,
		"restartRequired":      restartRequired,
		"tokenSet":             s.cfg.Token != "",
		"tokenSetAt":           s.cfg.TokenSetAt,
		"tokenExpiresAt":       s.globalTokenExpiresAt(),
		"tokenExpired":         s.cfg.globalTokenExpired(time.Now()),
		"idleLockMinutes":      s.auth.IdleMinutes(),
		"sessionMaxDays":       s.auth.MaxAgeDays(),
		"trashRetentionDays":   s.cfg.TrashRetentionDays,
		"trashMaxMB":           s.cfg.TrashMaxMB,
		"maxFileMB":            s.cfg.MaxFileMB,
		"transcodeCacheMB":     s.cfg.TranscodeCacheMB,
		"indexRefreshSeconds":  s.cfg.IndexRefreshSeconds,
		"spaceWarnPercent":     s.cfg.SpaceWarnPercent,
		"spaceCriticalPercent": s.cfg.SpaceCriticalPercent,
		"spaceQuotaMB":         s.effectiveSpaceQuotaMB(),
		"spaceMaxFileMB":       s.effectiveSpaceMaxFileMB(),
		"spaceRetentionDays":   s.cfg.SpaceRetentionDays,
		"backupEnabled":        s.cfg.BackupEnabled,
		"backupTarget":         s.cfg.BackupTarget,
		"backupIntervalHours":  s.cfg.BackupIntervalHours,
		"backupKeep":           s.cfg.BackupKeep,
		"backupDrillDays":      s.cfg.BackupDrillDays,
		"backupPasswordSet":    s.cfg.BackupPassword != "",
		"feedbackRepo":         fbRepo,
		"feedbackTokenSet":     fbToken != "",
		"feedbackTokenSource":  fbSource,
		"feedbackConfigured":   fbRepo != "" && fbToken != "",
	})
}

// handleMaintenanceCleanup POST /api/maintenance/cleanup — 立即执行回收站与转码缓存清理
func (s *Server) handleMaintenanceCleanup(w http.ResponseWriter, r *http.Request) {
	trashRemoved := s.cleanTrashByAge(s.cfg.TrashRetentionDays)
	transRemoved, freed := s.trimTranscodeCache(s.cfg.TranscodeCacheMB)
	writeJSON(w, 200, map[string]any{
		"ok":               true,
		"trashRemoved":     trashRemoved,
		"transcodeRemoved": transRemoved,
		"freedMB":          float64(freed) / (1024 * 1024),
	})
}
