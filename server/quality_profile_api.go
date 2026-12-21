package main

import (
	"crypto/sha256"
	"encoding/hex"
	"encoding/json"
	"errors"
	"math"
	"net/http"
	"net/url"
	"sort"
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
		streamURL = qualityStreamURL(vpath, p.ID, client)
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"ok": true, "kind": "stream", "url": streamURL, "profile": p.ID,
		"available": true, "burnEnabled": profileBurnsFilters(p), "note": p.Note,
	})
}

// POST /api/quality/filters/apply —— 一键烧录滤镜：
// 白名单校验并归一化滤镜参数后，保存为一个用户档位（相同参数幂等复用），
// 返回可直接播放的流地址（服务端 ffmpeg 烧录，全端/外放/下载一致）。
func (s *Server) handleQualityFilterBurn(w http.ResponseWriter, r *http.Request) {
	var req struct {
		VPath   string       `json:"vpath"`
		Filters []FilterSpec `json:"filters"`
		Client  string       `json:"client"`
		Label   string       `json:"label"`
	}
	if err := readJSON(r, &req); err != nil {
		writeProfileErr(w, invalidField("请求体不是合法 JSON"))
		return
	}
	vpath := strings.TrimSpace(req.VPath)
	if vpath == "" {
		writeProfileErr(w, invalidField("缺少 vpath"))
		return
	}
	if len(req.Filters) == 0 {
		writeProfileErr(w, invalidField("至少选择一个滤镜"))
		return
	}
	if len(req.Filters) > qualityMaxFilters {
		writeProfileErr(w, invalidField("滤镜数量超出上限（≤%d）", qualityMaxFilters))
		return
	}
	client, ok := normalizeClient(req.Client)
	if !ok {
		client = "pc"
	}
	canonical := make([]FilterSpec, 0, len(req.Filters))
	for _, f := range req.Filters {
		kind := FilterKind(strings.TrimSpace(string(f.Kind)))
		lo, hi, ok := filterRange(kind)
		if !ok {
			writeProfileErr(w, invalidField("未知滤镜类型: %s", string(f.Kind)))
			return
		}
		if math.IsNaN(f.Value) || math.IsInf(f.Value, 0) || f.Value < lo || f.Value > hi {
			writeProfileErr(w, invalidField("滤镜 %s 取值须在 %g–%g 之间", string(kind), lo, hi))
			return
		}
		canonical = append(canonical, FilterSpec{Kind: kind, Value: f.Value})
	}
	sort.Slice(canonical, func(i, j int) bool {
		if canonical[i].Kind != canonical[j].Kind {
			return canonical[i].Kind < canonical[j].Kind
		}
		return canonical[i].Value < canonical[j].Value
	})
	// 归一化去重 + 确定性 id：同一组白名单滤镜复用同一个用户档位。
	tmp := QualityProfile{
		ID: "filter-tmp", Label: "自定义滤镜", Enabled: true, UserUsable: true,
		Clients:  []ClientScope{ScopeAnyPC, ScopeAndroid},
		Clarity:  ClaritySpec{Mode: ClarityTranscode, VideoBps: 8000000, AudioBps: 160000, Container: "frag-mp4"},
		Filters:  canonical,
		SuperRes: SuperResSpec{Mode: SRModeOff},
	}
	if err := normalizeProfile(&tmp, true); err != nil {
		writeProfileErr(w, err)
		return
	}
	sigRaw, _ := json.Marshal(struct {
		Filters []FilterSpec `json:"filters"`
		Clarity ClaritySpec  `json:"clarity"`
	}{tmp.Filters, tmp.Clarity})
	sum := sha256.Sum256(sigRaw)
	id := "filter-" + hex.EncodeToString(sum[:6])
	label := strings.TrimSpace(req.Label)
	if label == "" {
		label = "自定义滤镜"
	}
	if len([]rune(label)) > qualityMaxLabelRunes {
		label = string([]rune(label)[:qualityMaxLabelRunes])
	}
	note := "用户自定义滤镜：保留源分辨率转码烧录，全端生效（首次转码稍慢，之后复用缓存）"

	reg := s.profilesOf()
	now := time.Now().Unix()
	var stored *QualityProfile
	if existing, err := reg.Resolve(id); err == nil {
		stored = existing
	}
	if stored == nil {
		p := tmp
		p.ID = id
		p.Label = label
		p.Note = note
		p.Origin = "user"
		p.UpdatedAt = now
		created, err := reg.CreateWithOrigin(p, "user")
		if err != nil {
			writeProfileErr(w, err)
			return
		}
		stored = &created
	}
	usage := qualityUsageEntry{
		Time: now, User: currentUserName(r), IP: clientIP(r),
		Profile: stored.ID, Client: client, Kind: "filter_apply", Result: "ok",
	}
	s.appendQualityUsage(usage)
	streamURL := qualityStreamURL(vpath, stored.ID, client)
	writeJSON(w, http.StatusOK, map[string]any{
		"ok": true, "profileId": stored.ID, "url": streamURL,
		"note": stored.Note, "burnEnabled": true,
		"available": true, "label": stored.Label,
	})
}

// qualityStreamURL 拼可直接播放的流地址。
// 普通存储库路径走 /api/stream?vpath=;对话空间附件是已签名直链,不支持被 /api/stream 二次解析,
// 因此直接在原附件地址上追加 profile/client,由 handleSpaceAttachment 按档位转码/烧录。
func qualityStreamURL(vpath, profileID, client string) string {
	raw := strings.TrimSpace(vpath)
	if u, err := url.Parse(raw); err == nil {
		path := strings.TrimRight(u.Path, "/")
		if path == "/api/space/attachment" || strings.HasSuffix(path, "/api/space/attachment") {
			q := u.Query()
			q.Set("profile", profileID)
			q.Set("client", client)
			q.Del("dl")
			u.RawQuery = q.Encode()
			return u.String()
		}
	}
	return "/api/stream?vpath=" + url.QueryEscape(vpath) +
		"&profile=" + url.QueryEscape(profileID) + "&client=" + url.QueryEscape(client)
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
	id := normalizeProfileQueryParam(q.Get("profile"))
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

// normalizeProfileQueryParam 归一化深链/旧客户端传来的 profile 查询参数：
// 去空白、转小写（档位 id 规范为小写），auto/default 视为未指定（走默认解析）。
func normalizeProfileQueryParam(raw string) string {
	id := strings.ToLower(strings.TrimSpace(raw))
	switch id {
	case "auto", "default":
		return ""
	}
	return id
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
