package main

// 工具管理 API（E03）：预设库 / from-preset / schema（均 admin）。
// 设计稿 docs/EXTERNAL_TOOLS_ECOSYSTEM_ARCHITECTURE.md §8。

import (
	"encoding/json"
	"net/http"
	"strings"
)

// toolsPresetsRequest POST /api/tools/from-preset。
type toolsPresetsRequest struct {
	PresetID string `json:"presetId"`
}

// handleToolsFromPreset POST /api/tools/from-preset {presetId}（admin）。
// 一键生成条目：source=builtin、presetId/presetVersion 记录、revision=1、默认停用。
// 404 presetlib_not_found / 409 presetlib_already_added。
func (s *Server) handleToolsFromPreset(w http.ResponseWriter, r *http.Request) {
	var req toolsPresetsRequest
	if err := json.NewDecoder(http.MaxBytesReader(w, r.Body, toolBodyMaxBytes)).Decode(&req); err != nil {
		writeErrCode(w, http.StatusBadRequest, "bad_request", "请求体 JSON 非法")
		return
	}
	req.PresetID = strings.TrimSpace(req.PresetID)
	if req.PresetID == "" {
		writeErrCode(w, http.StatusBadRequest, "presetlib_invalid", "presetId 必填")
		return
	}
	pf, err := loadEmbeddedPresets()
	if err != nil {
		writeErrCode(w, http.StatusInternalServerError, errCodePresetInvalid, err.Error())
		return
	}
	var preset *ToolPreset
	for i := range pf.Presets {
		if pf.Presets[i].ID == req.PresetID {
			preset = &pf.Presets[i]
			break
		}
	}
	if preset == nil {
		writeErrCode(w, http.StatusNotFound, errCodePresetNotFound, "预设不存在: "+req.PresetID)
		return
	}
	entry, err := s.tools.FromPreset(preset)
	if err != nil {
		writeToolError(w, err)
		return
	}
	s.addAudit(r, "tool.fromPreset", http.StatusOK, preset.ID)
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "tool": s.tools.PublicForAdmin(entry.ID)})
}

// handleToolsSchema GET /api/tools/schema（admin）。
func (s *Server) handleToolsSchema(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, buildToolsSchemaResponse())
}
