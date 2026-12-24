package main

import (
	"encoding/json"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

// ============================================================
//  首次启动向导
//  - setup.json 记录「向导是否已完成」;
//  - 默认 admin/admin 账号由 authStore.EnsureDefaultAdmin 在首次启动时创建,
//    并带 MustChangePassword 标记;
//  - 向导三步:选库(libs) → 设账号(默认密码已改) → 连手机(出现过 Android 设备)。
//  - needsSetup 只对「真正的新安装」为 true:向导未完成,且(还没有存储库或默认密码未改),
//    避免老用户升级后被强制走一遍向导。
// ============================================================

type setupDoc struct {
	Done        bool  `json:"done"`
	CompletedAt int64 `json:"completedAt"`
}

type setupStore struct {
	mu   sync.Mutex
	doc  setupDoc
	path string
}

func newSetupStore(dataDir string) *setupStore {
	st := &setupStore{path: filepath.Join(dataDir, "setup.json")}
	if raw, err := os.ReadFile(st.path); err == nil {
		var doc setupDoc
		if json.Unmarshal(raw, &doc) == nil {
			st.doc = doc
		}
	}
	return st
}

func (st *setupStore) Done() bool {
	st.mu.Lock()
	defer st.mu.Unlock()
	return st.doc.Done
}

func (st *setupStore) Complete() error {
	st.mu.Lock()
	defer st.mu.Unlock()
	st.doc.Done = true
	st.doc.CompletedAt = time.Now().Unix()
	raw, err := json.MarshalIndent(st.doc, "", "  ")
	if err != nil {
		return err
	}
	return writeFile0600Atomic(st.path, raw)
}

// setupStep 是向导中的一步及其完成状态。
type setupStep struct {
	Done bool   `json:"done"`
	Hint string `json:"hint,omitempty"`
}

type setupStatusResp struct {
	NeedsSetup   bool                 `json:"needsSetup"`
	Done         bool                 `json:"done"`
	DefaultAdmin bool                 `json:"defaultAdmin"`
	Steps        map[string]setupStep `json:"steps"`
}

// buildSetupStatus 基于当前配置/账号/设备计算向导状态(纯读取,无副作用)。
func (s *Server) buildSetupStatus() setupStatusResp {
	done := s.setup != nil && s.setup.Done()
	pendingPw := s.auth.PendingPasswordChange()
	libDone := s.cfg != nil && len(s.cfg.Libraries) > 0
	accountDone := s.auth.UserCount() > 0 && !pendingPw
	phoneDone := s.devices != nil && s.devices.hasAndroid()

	steps := map[string]setupStep{
		"library": {Done: libDone, Hint: "选择一个要共享的硬盘或文件夹"},
		"account": {Done: accountDone, Hint: "修改默认管理员密码,保护你的数据"},
		"phone":   {Done: phoneDone, Hint: "手机安装 LinNasPro App 并扫码配对"},
	}
	return setupStatusResp{
		NeedsSetup:   !done && (!libDone || pendingPw),
		Done:         done,
		DefaultAdmin: pendingPw,
		Steps:        steps,
	}
}

// handleSetupStatus GET /api/setup/status — 免登录,供登录页/向导读取。
func (s *Server) handleSetupStatus(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, 200, s.buildSetupStatus())
}

// handleSetupComplete POST /api/setup/complete — 标记向导已完成(仅管理员)。
func (s *Server) handleSetupComplete(w http.ResponseWriter, r *http.Request) {
	if s.setup == nil {
		writeJSON(w, 200, map[string]bool{"ok": true})
		return
	}
	if err := s.setup.Complete(); err != nil {
		writeErr(w, 500, "保存向导状态失败: "+err.Error())
		return
	}
	writeJSON(w, 200, map[string]any{"ok": true, "status": s.buildSetupStatus()})
}

// hasAndroid 报告是否出现过 Android App 设备(用于「连手机」步骤判定)。
func (d *deviceRegistry) hasAndroid() bool {
	d.mu.Lock()
	defer d.mu.Unlock()
	for _, di := range d.m {
		ua := strings.ToLower(di.UA)
		if strings.Contains(ua, "linnaspro-android") || strings.Contains(ua, "android") {
			return true
		}
	}
	return false
}
