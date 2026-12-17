package main

import (
	"encoding/json"
	"errors"
	"net/http"
	"net/url"
	"strings"
	"time"
)

// ============================================================
//  视频画质增强 API（门 2 / T02）
// ============================================================

func (s *Server) profilesOf() *ProfileRegistry {
	s.profileOnce.Do(func() {
		if s.profiles == nil {
			dir := ""
			if s.cfg != nil {
				dir = s.cfg.DataDir
			}
			s.profiles = newProfileRegistry(dir)
		}
	})
	return s.profiles
}

func (s *Server) roleOf(r *http.Request) string {
	if u := userFrom(r); u != nil && u.Role != "" {
		return u.Role
	}
	return "user"
}

func writeProfileErr(w http.ResponseWriter, err error) {
	var pe *profileError
	if errors.As(err, &pe) {
		switch pe.Code {
		case "profile_not_found":
			writeErrCode(w, http.StatusNotFound, pe.Code, pe.Msg)
		case "profile_disabled":
			writeErrCode(w, http.StatusConflict, pe.Code, pe.Msg)
		case "profile_not_applicable":
			writeErrCode(w, http.StatusForbidden, pe.Code, pe.Msg)
		case "superres_disabled", "superres_unavailable":
			writeErrCode(w, http.StatusConflict, pe.Code, pe.Msg)
		default:
			writeErrCode(w, http.StatusBadRequest, pe.Code, pe.Msg)
		}
		return
	}
	writeErr(w, http.StatusInternalServerError, err.Error())
}

func decodeProfileBody(r *http.Request) (QualityProfile, error) {
	var raw json.RawMessage
	if err := readJSON(r, &raw); err != nil {
		return QualityProfile{}, invalidField("请求体不是合法 JSON")
	}
	var wrap struct {
		Profile *QualityProfile `json:"profile"`
	}
	if err := json.Unmarshal(raw, &wrap); err == nil && wrap.Profile != nil {
		return *wrap.Profile, nil
	}
	var p QualityProfile
	if err := json.Unmarshal(raw, &p); err != nil {
		return QualityProfile{}, invalidField("请求体不是合法档位 JSON")
	}
	return p, nil
}

// profileVisible 判断档位对角色 + 客户端是否可见/可用。
func profileVisible(p *QualityProfile, role, client string) bool {
	if p == nil || !p.Enabled {
		return false
	}
	if p.ID == "original" {
		return true
	}
	if role != "admin" && !p.UserUsable {
		return false
	}
	for _, c := range p.Clients {
		if clientMatches(c, client) {
			return true
		}
	}
	return false
}

// GET /api/quality/profiles —— admin 全量 / 其他角色脱敏。
func (s *Server) handleQualityProfiles(w http.ResponseWriter, r *http.Request) {
	reg := s.profilesOf()
	role := s.roleOf(r)
	client, _ := normalizeClient(r.URL.Query().Get("client"))
	if client == "" {
		client = "pc"
	}
	if role == "admin" {
		list, st := reg.List()
		writeJSON(w, http.StatusOK, map[string]any{
			"version":        qualityProfileVersion,
			"profiles":       list,
			"settings":       st,
			"defaultProfile": st.DefaultProfile,
		})
		return
	}
	list, def := reg.PublicFor(role, client)
	writeJSON(w, http.StatusOK, map[string]any{
		"version":        qualityProfileVersion,
		"profiles":       list,
		"defaultProfile": def,
	})
}

// POST /api/quality/profiles —— 新增档位（admin）。
func (s *Server) handleQualityProfileCreate(w http.ResponseWriter, r *http.Request) {
	p, err := decodeProfileBody(r)
	if err != nil {
		writeProfileErr(w, err)
		return
	}
	created, err := s.profilesOf().Create(p)
	if err != nil {
		writeProfileErr(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "profile": created})
}

// POST /api/quality/profiles/update —— 编辑档位（admin，id 不可改）。
func (s *Server) handleQualityProfileUpdate(w http.ResponseWriter, r *http.Request) {
	p, err := decodeProfileBody(r)
	if err != nil {
		writeProfileErr(w, err)
		return
	}
	updated, err := s.profilesOf().Update(p)
	if err != nil {
		writeProfileErr(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "profile": updated})
}

// POST /api/quality/profiles/delete —— 删除档位（admin，original 不可删）。
func (s *Server) handleQualityProfileDelete(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID string `json:"id"`
	}
	if err := readJSON(r, &req); err != nil {
		writeProfileErr(w, invalidField("请求体不是合法 JSON"))
		return
	}
	if err := s.profilesOf().Delete(req.ID); err != nil {
		writeProfileErr(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

// POST /api/quality/profiles/toggle —— 启用/停用档位（admin）。
func (s *Server) handleQualityProfileToggle(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID      string `json:"id"`
		Enabled *bool  `json:"enabled"`
	}
	if err := readJSON(r, &req); err != nil {
		writeProfileErr(w, invalidField("请求体不是合法 JSON"))
		return
	}
	if req.Enabled == nil {
		writeProfileErr(w, invalidField("缺少 enabled"))
		return
	}
	p, err := s.profilesOf().Toggle(req.ID, *req.Enabled)
	if err != nil {
		writeProfileErr(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "profile": p})
}

// GET /api/quality/settings —— 全局开关与默认档位。
func (s *Server) handleQualitySettingsGet(w http.ResponseWriter, r *http.Request) {
	st := s.profilesOf().Settings()
	if s.roleOf(r) != "admin" {
		writeJSON(w, http.StatusOK, map[string]any{
			"defaultProfile": st.DefaultProfile,
			"allowSuperRes":  st.AllowSuperRes,
		})
		return
	}
	writeJSON(w, http.StatusOK, st)
}

// POST /api/quality/settings —— 写全局设置（admin）。
func (s *Server) handleQualitySettingsUpdate(w http.ResponseWriter, r *http.Request) {
	var req QualitySettings
	if err := readJSON(r, &req); err != nil {
		writeProfileErr(w, invalidField("请求体不是合法 JSON"))
		return
	}
	if req.AllowSuperRes {
		// P0/Q8：不做 AI 超分，开关不可打开。
		writeErrCode(w, http.StatusConflict, "superres_disabled", "AI 超分未启用")
		return
	}
	st, err := s.profilesOf().UpdateSettings(req)
	if err != nil {
		writeProfileErr(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "settings": st})
}

// GET /api/quality/available —— 当前角色 + 客户端可用档位。
func (s *Server) handleQualityAvailable(w http.ResponseWriter, r *http.Request) {
	clientRaw := r.URL.Query().Get("client")
	client, ok := normalizeClient(clientRaw)
	if !ok {
		writeProfileErr(w, invalidField("client 仅支持 pc / android"))
		return
	}
	list, def := s.profilesOf().PublicFor(s.roleOf(r), client)
	writeJSON(w, http.StatusOK, map[string]any{
		"profiles":       list,
		"defaultProfile": def,
		"client":         client,
	})
}

// POST /api/quality/activate —— 播放前校验档位并记录使用日志。
func (s *Server) handleQualityActivate(w http.ResponseWriter, r *http.Request) {
	var req struct {
		VPath     string `json:"vpath"`
		ProfileID string `json:"profileId"`
		Profile   string `json:"profile"` // 兼容旧字段名
		Client    string `json:"client"`
	}
	if err := readJSON(r, &req); err != nil {
		writeProfileErr(w, invalidField("请求体不是合法 JSON"))
		return
	}
	profileID := strings.TrimSpace(req.ProfileID)
	if profileID == "" {
		profileID = strings.TrimSpace(req.Profile)
	}
	if profileID == "" {
		writeProfileErr(w, invalidField("缺少 profileId"))
		return
	}
	vpath := strings.TrimSpace(req.VPath)
	client, ok := normalizeClient(req.Client)
	if !ok {
		client = "pc"
	}
	reg := s.profilesOf()
	role := s.roleOf(r)
	p, err := reg.Resolve(profileID)
	usage := qualityUsageEntry{
		Time: time.Now().Unix(), User: currentUserName(r), IP: clientIP(r),
		Profile: profileID, Client: client, Kind: "activate",
	}
	if err != nil {
		usage.Result = "denied"
		s.appendQualityUsage(usage)
		writeProfileErr(w, err)
		return
	}
	if !profileVisible(p, role, client) {
		usage.Result = "denied"
		s.appendQualityUsage(usage)
		writeProfileErr(w, errProfileNotApplicable)
		return
	}
	if avail, reason := publicAvailability(*p); !avail {
		usage.Result = "denied"
		s.appendQualityUsage(usage)
		writeErrCode(w, http.StatusConflict, "superres_unavailable", reason)
		return
	}
	usage.Result = "ok"
	s.appendQualityUsage(usage)
	streamURL := ""
	if vpath != "" {
		streamURL = "/api/stream?vpath=" + url.QueryEscape(vpath) +
			"&profile=" + url.QueryEscape(p.ID) + "&client=" + url.QueryEscape(client)
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"ok": true, "kind": "stream", "url": streamURL, "profile": p.ID,
		"available": true, "burnEnabled": false, "note": p.Note,
	})
}

// GET /api/quality/superres/status —— AI 超分能力占位（P0 恒不可用）。
func (s *Server) handleSuperResStatus(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{
		"available": false,
		"mode":      "off",
		"reason":    "AI 超分未启用",
		"models":    []any{},
	})
}

// POST /api/quality/superres/generate —— P0 不实现，恒 409。
func (s *Server) handleSuperResGenerate(w http.ResponseWriter, r *http.Request) {
	writeErrCode(w, http.StatusConflict, "superres_disabled", "AI 超分未启用")
}

// resolveStreamProfile 解析 /api/stream 的档位参数：
// profile > 旧 tool/preset 映射 > 全局 defaultProfile > original。
// 返回的 *QualityProfile 若为 original 或 nil，表示不套画质参数（保持原行为）。
func (s *Server) resolveStreamProfile(r *http.Request) (*QualityProfile, error) {
	q := r.URL.Query()
	reg := s.profilesOf()
	role := s.roleOf(r)
	client, ok := normalizeClient(q.Get("client"))
	if !ok {
		client = "pc"
	}
	id := strings.TrimSpace(q.Get("profile"))
	if id == "" {
		tool := strings.TrimSpace(q.Get("tool"))
		preset := strings.TrimSpace(q.Get("preset"))
		if preset != "" {
			switch preset {
			case "lite":
				id = "mobile-lite"
			case "data":
				id = "mobile-data"
			case "mobile-lite", "mobile-data", "original":
				id = preset
			default:
				if tool == "mobile-smooth" && (preset == "mobile-smooth") {
					id = "mobile-lite"
				} else if p, err := reg.Resolve(preset); err == nil {
					id = p.ID
				}
			}
		}
	}
	if id == "" {
		def := reg.Settings().DefaultProfile
		if p, err := reg.Resolve(def); err == nil && profileVisible(p, role, client) {
			if avail, _ := publicAvailability(*p); avail {
				return p, nil
			}
		}
		orig, err := reg.Resolve("original")
		if err != nil {
			return nil, nil
		}
		return orig, nil
	}
	p, err := reg.Resolve(id)
	if err != nil {
		return nil, err
	}
	if !profileVisible(p, role, client) {
		return nil, errProfileNotApplicable
	}
	if avail, reason := publicAvailability(*p); !avail {
		return nil, &profileError{Code: "superres_unavailable", Msg: reason}
	}
	return p, nil
}

// profileNeedsQualityPipeline 判断档位是否需要走带画质参数的转码（否则保持原行为）。
func profileNeedsQualityPipeline(p *QualityProfile) bool {
	if p == nil || p.ID == "original" {
		return false
	}
	if p.Clarity.Mode == ClarityTranscode {
		return true
	}
	if len(p.Filters) > 0 {
		return true
	}
	if p.SuperRes.Mode == SRModeSharpen {
		return true
	}
	return false
}
