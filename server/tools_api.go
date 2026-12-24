package main

// 工具 REST API（E03 的 T02 子集）：available / activate / create / update / toggle。
// 设计稿 docs/EXTERNAL_TOOLS_ECOSYSTEM_ARCHITECTURE.md §8/§9。

import (
	"encoding/json"
	"net/http"
	"os"
	"strings"
	"time"
)

// toolsAvailableResponse GET /api/tools/available。
type toolsAvailableResponse struct {
	ServerLocal bool         `json:"serverLocal"`
	Tools       []PublicTool `json:"tools"`
	Excluded    []PublicTool `json:"excluded"`
}

// handleToolsAvailable GET /api/tools/available（登录用户，Cookie/X-Token）。
// 适用性闸门 + 能力标签二次判断 + 脱敏 + excluded 文案。
func (s *Server) handleToolsAvailable(w http.ResponseWriter, r *http.Request) {
	client := normalizeToolClient(r.URL.Query().Get("client"))
	isLocal := isServerLocalRequest(r)
	isAdmin := s.roleOf(r) == "admin"
	tools, excluded := s.tools.Available(client, isLocal, isAdmin)
	if tools == nil {
		tools = []PublicTool{}
	}
	if excluded == nil {
		excluded = []PublicTool{}
	}
	writeJSON(w, http.StatusOK, toolsAvailableResponse{
		ServerLocal: isLocal,
		Tools:       tools,
		Excluded:    excluded,
	})
}

// toolsActivateRequest POST /api/tools/activate {id, vpath, client}。
type toolsActivateRequest struct {
	ID     string `json:"id"`
	VPath  string `json:"vpath"`
	Client string `json:"client"`
}

// handleToolsActivate POST /api/tools/activate：
//   - B 类：签发短时效只读票据 ttok（60s，绑 toolID/vpath/revision/exp），
//     返回 {kind:"deeplink", url, expiresIn, launch}；
//   - C 类：校验转码档位后返回档位应用结果（同样带票据）；
//   - A 类：返回指引（不签票据，无流）。
func (s *Server) handleToolsActivate(w http.ResponseWriter, r *http.Request) {
	var req toolsActivateRequest
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, toolBodyMaxBytes)).Decode(&req); err != nil {
		writeErrCode(w, http.StatusBadRequest, "bad_request", "请求体 JSON 非法")
		return
	}
	req.ID = strings.TrimSpace(req.ID)
	if req.ID == "" {
		writeErrCode(w, http.StatusBadRequest, "tool_invalid_field", "id 必填")
		return
	}
	t, ok := s.tools.Find(req.ID)
	if !ok || !t.Enabled {
		writeErrCode(w, http.StatusNotFound, "tool_not_found", "工具不存在或已停用: "+req.ID)
		return
	}
	client := normalizeToolClient(req.Client)
	// 本机判定始终取实际来源 IP：手机在服务端本机上跑时，来源 IP 同样是回环，
	// 这时必须按「端」把它挡掉（见 clientApplies 的 A 类 android 分支）。
	isLocal := isServerLocalRequest(r)
	isAdmin := s.roleOf(r) == "admin"
	// 适用性闸门：clients 匹配 + 本机判定 + 可见性。
	if t.Visibility == "admin" && !isAdmin {
		writeErrCode(w, http.StatusForbidden, "forbidden", "该工具仅管理员可用")
		return
	}
	if hasAnyBlockingCapability(t.Capabilities) || !tagsConsistentWithType(&t) {
		writeErrCode(w, http.StatusBadRequest, "tool_invalid_capability", "工具含拦截性能力标签或标签与类型不一致")
		return
	}
	if !clientApplies(&t, client, isLocal) {
		writeErrCode(w, http.StatusBadRequest, "tool_not_applicable", ReasonFor(&t, client, isLocal))
		return
	}
	// vpath：B/C 类需要文件；A 类纯指引可无 vpath。
	switch t.Type {
	case ToolTypeA:
		writeJSON(w, http.StatusOK, map[string]any{
			"kind": "guide", "tool": s.tools.toPublicToolFor(t, "", isServerLocalRequest(r)), "guide": t.Activation.Guide,
			"hotkeys": t.Activation.Hotkeys, "popout": t.Activation.Popout,
			"note": t.Activation.Note,
		})
		return
	case ToolTypeB:
		vp, err := normalizeVPathParam(req.VPath)
		if err != nil {
			writeToolError(w, err)
			return
		}
		// 必须确认文件真实存在（Windows 对大小写不敏感，Resolve 只做词法与真实根校验，
		// 不会因为路径拼错而报错），否则会给一个打不开的深链白白签发票据。
		if err := s.requireToolTargetFile(vp); err != nil {
			writeToolError(w, err)
			return
		}
		tk := s.toolTickets.issue(t.ID, vp, t.Revision)
		writeJSON(w, http.StatusOK, map[string]any{
			"kind":      "deeplink",
			"url":       "/api/stream?vpath=" + vp + "&ttok=" + tk.Token,
			"expiresIn": int(toolTicketTTL.Seconds()),
			"launch":    t.Activation.URLTemplate,
			"note":      t.Activation.Note,
		})
		return
	case ToolTypeC:
		vp, err := normalizeVPathParam(req.VPath)
		if err != nil {
			writeToolError(w, err)
			return
		}
		if err := s.requireToolTargetFile(vp); err != nil {
			writeToolError(w, err)
			return
		}
		prof, perr := s.profiles.Resolve(t.Command.PresetID)
		if perr != nil || !prof.Enabled {
			writeErrCode(w, http.StatusBadRequest, "tool_preset_not_found",
				"转码档位不存在或已停用: "+t.Command.PresetID)
			return
		}
		tk := s.toolTickets.issue(t.ID, vp, t.Revision)
		writeJSON(w, http.StatusOK, map[string]any{
			"kind":         "transcode",
			"profileId":    prof.ID,
			"profileLabel": prof.Label,
			"url":          "/api/stream?vpath=" + vp + "&profile=" + prof.ID + "&ttok=" + tk.Token,
			"expiresIn":    int(toolTicketTTL.Seconds()),
			"note":         t.Activation.Note,
		})
		return
	}
	writeErrCode(w, http.StatusBadRequest, "tool_invalid_field", "未知工具类型")
}

// toolsToggleRequest POST /api/tools/toggle {id, enabled}。
type toolsToggleRequest struct {
	ID      string `json:"id"`
	Enabled *bool  `json:"enabled"`
}

// handleToolsList GET /api/tools（admin 全量条目）。
func (s *Server) handleToolsList(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{
		"ok":       true,
		"tools":    s.tools.ListAdmin(),
		"settings": s.tools.GetSettings(),
	})
}

// handleToolsDelete POST /api/tools/delete {id}（admin；内置条目不可删）。
func (s *Server) handleToolsDelete(w http.ResponseWriter, r *http.Request) {
	var req struct {
		ID string `json:"id"`
	}
	if err := decodeToolBody(w, r, &req); err != nil {
		return
	}
	if err := s.tools.Delete(strings.TrimSpace(req.ID)); err != nil {
		writeToolError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

// handleToolsSettingsGet GET /api/tools/settings（admin）。
func (s *Server) handleToolsSettingsGet(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "settings": s.tools.GetSettings()})
}

// handleToolsSettingsUpdate POST /api/tools/settings（admin）。
// ticketTtlSeconds 只读：票据有效期由服务端硬编码 60s，设置里给的任何值都会被覆盖。
func (s *Server) handleToolsSettingsUpdate(w http.ResponseWriter, r *http.Request) {
	cur := s.tools.GetSettings()
	var next ToolsSettings
	if err := decodeToolBody(w, r, &next); err != nil {
		return
	}
	next.TicketTtlSeconds = int(toolTicketTTL / time.Second)
	if strings.TrimSpace(next.MobileDefaultPreset) == "" {
		next.MobileDefaultPreset = cur.MobileDefaultPreset
	}
	saved, err := s.tools.SetSettings(next)
	if err != nil {
		writeToolError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "settings": saved})
}

// handleToolsCreate POST /api/tools（admin 创建，source=user）。
func (s *Server) handleToolsCreate(w http.ResponseWriter, r *http.Request) {
	var t ToolEntry
	if err := decodeToolBody(w, r, &t); err != nil {
		return
	}
	created, err := s.tools.Create(t)
	if err != nil {
		writeToolError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "tool": s.tools.toPublicTool(created, "")})
}

// handleToolsUpdate POST /api/tools/update（admin；builtin 敏感字段锁 → 409 tool_builtin_locked）。
func (s *Server) handleToolsUpdate(w http.ResponseWriter, r *http.Request) {
	var t ToolEntry
	if err := decodeToolBody(w, r, &t); err != nil {
		return
	}
	updated, err := s.tools.Update(t)
	if err != nil {
		writeToolError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "tool": s.tools.toPublicTool(updated, "")})
}

// handleToolsToggle POST /api/tools/toggle（admin；启用前再验拦截标签）。
func (s *Server) handleToolsToggle(w http.ResponseWriter, r *http.Request) {
	var req toolsToggleRequest
	if err := decodeToolBody(w, r, &req); err != nil {
		return
	}
	if req.Enabled == nil {
		writeErrCode(w, http.StatusBadRequest, "tool_invalid_field", "enabled 必填")
		return
	}
	t, err := s.tools.Toggle(req.ID, *req.Enabled)
	if err != nil {
		writeToolError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "tool": s.tools.toPublicTool(t, "")})
}

// decodeToolBody 读取并校验 JSON 请求体（≤4KB）。
// requireToolTargetFile 校验 vpath 落在某个启用的存储库里、且目标确实存在。
func (s *Server) requireToolTargetFile(vp string) error {
	_, abs, status, _ := s.resolveReadable(vp)
	if status != 0 {
		return typedToolError{status: 404, code: "not_found", msg: "文件不存在: " + vp}
	}
	if _, statErr := os.Stat(abs); statErr != nil {
		return typedToolError{status: 404, code: "not_found", msg: "文件不存在: " + vp}
	}
	return nil
}

func decodeToolBody(w http.ResponseWriter, r *http.Request, v any) error {
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, toolBodyMaxBytes)).Decode(v); err != nil {
		writeErrCode(w, http.StatusBadRequest, "bad_request", "请求体 JSON 非法")
		return err
	}
	return nil
}
