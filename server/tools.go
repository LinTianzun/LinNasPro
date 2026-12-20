package main

// 外置工具数据层（E01 自洽基线 + 生态层增量字段）。
// 设计稿 docs/EXTERNAL_TOOLS_ECOSYSTEM_ARCHITECTURE.md §1.4/§3.5/§7。
// 结构先例：server/quality_profile.go 的 ProfileRegistry（COW + RWMutex + 原子落盘）。

import (
	"encoding/json"
	"errors"
	"fmt"
	"log"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"sync"
	"time"
	"unicode/utf8"
)

// ---- 类型 ----

// ToolType 工具类别：A 桌面后处理 / B 外部播放器深链 / C 服务端侧。
type ToolType string

const (
	ToolTypeA ToolType = "A"
	ToolTypeB ToolType = "B"
	ToolTypeC ToolType = "C"
)

// ActivationMode 四种激活模式。
type ActivationMode string

const (
	ModeGuide         ActivationMode = "guide"
	ModeDeeplink      ActivationMode = "deeplink"
	ModeTranscode     ActivationMode = "transcode"
	ModeServerCommand ActivationMode = "server-command"
)

// CommandBackend 命令后端：transcode-preset（唯一实现）/ exec（结构保留、永不启用）。
type CommandBackend string

const (
	BackendTranscodePreset CommandBackend = "transcode-preset"
	BackendExec            CommandBackend = "exec"
)

// ClientScope 适用端。类型与 Scope* 常量都已在 quality_profile.go 定义，
// 工具域复用同一套字符串值（any-pc / android / server-local-pc），保证前端口径一致。

// ToolClient 请求方的客户端参数（available/activate 的 ?client=）。
type ToolClient string

const (
	ClientAnyPCTool   ToolClient = "pc"
	ClientAndroidTool ToolClient = "android"
)

// 条目来源：builtin = 预设种子/预设库生成（敏感字段锁定、不可删）；
// user = 管理员手工创建。缺省按 user 处理（向后兼容早期 tools.json）。
const (
	sourceBuiltin = "builtin"
	sourceUser    = "user"
)

// ToolActivation 激活模板（guide/deeplink/transcode 共用）。
type ToolActivation struct {
	Mode        ActivationMode `json:"mode"`
	Guide       []string       `json:"guide,omitempty"`
	Hotkeys     []string       `json:"hotkeys,omitempty"`
	Popout      bool           `json:"popout,omitempty"`
	URLTemplate string         `json:"urlTemplate,omitempty"`
	Note        string         `json:"note,omitempty"`
}

// ToolCommand 服务端侧执行参数（C 类）。exec 后端本版本禁用。
type ToolCommand struct {
	Backend   CommandBackend `json:"backend,omitempty"`
	PresetID  string         `json:"presetId,omitempty"` // transcode 档位（复用 ProfileRegistry id）
	BinaryKey string         `json:"binaryKey,omitempty"`
	Argv      []string       `json:"argv,omitempty"`
	TimeoutMs int            `json:"timeoutMs,omitempty"`
}

// TranscodePreset C·transcode 档位视图（引用现有 ProfileRegistry 的档位）。
type TranscodePreset struct {
	ID        string `json:"id"`
	Label     string `json:"label"`
	MaxWidth  int    `json:"maxWidth"`
	MaxHeight int    `json:"maxHeight"`
	VideoBps  int    `json:"videoBps"`
	AudioBps  int    `json:"audioBps"`
	Container string `json:"container"`
	Note      string `json:"note,omitempty"`
}

// ToolsSettings 工具域全局设置（tools.json 根 settings）。
// TicketTtlSeconds 固定只读回显（票据有效期由 toolTicketTTL 硬编码 60s，
// 不允许通过设置放宽）；其余字段供 Web/Android 端读取。
type ToolsSettings struct {
	AllowServerCommands    bool   `json:"allowServerCommands"`
	TicketTtlSeconds       int    `json:"ticketTtlSeconds"`
	MobileTranscodeEnabled bool   `json:"mobileTranscodeEnabled"`
	MobileDefaultPreset    string `json:"mobileDefaultPreset,omitempty"`
}

// ToolEntry 一条工具条目。
type ToolEntry struct {
	ID          string         `json:"id"`
	Name        string         `json:"name"`
	Type        ToolType       `json:"type"`
	Clients     []ClientScope  `json:"clients"`
	Icon        string         `json:"icon,omitempty"`
	Description string         `json:"description,omitempty"`
	Order       int            `json:"order,omitempty"`
	Enabled     bool           `json:"enabled"`
	Visibility  string         `json:"visibility,omitempty"` // all | admin
	UserUsable  bool           `json:"userUsable"`
	Activation  ToolActivation `json:"activation"`
	Command     ToolCommand    `json:"command"`
	// —— 生态层增量字段（§7.1）——
	Source        string       `json:"source"`                  // "builtin" | "user"
	PresetID      string       `json:"presetId,omitempty"`      // 来源预设 id（builtin 时）
	PresetVersion int          `json:"presetVersion,omitempty"` // 生成时预设版本
	Capabilities  []Capability `json:"capabilities,omitempty"`  // 能力标签（第二维度）
	Revision      int          `json:"revision"`
	UpdatedAt     int64        `json:"updatedAt"`
}

// PublicTool 脱敏视图（客户端可见，不含命令底层）。
type PublicTool struct {
	ID           string            `json:"id"`
	Name         string            `json:"name"`
	Type         ToolType          `json:"type"`
	Clients      []ClientScope     `json:"clients"`
	Icon         string            `json:"icon,omitempty"`
	Description  string            `json:"description,omitempty"`
	Order        int               `json:"order,omitempty"`
	Activation   ToolActivation    `json:"activation"`
	Transcode    []TranscodePreset `json:"transcode,omitempty"`
	Capabilities []Capability      `json:"capabilities,omitempty"`
	// Source 来源标记（builtin/user）：admin 侧据此置灰敏感字段。
	Source string `json:"source,omitempty"`
	// NotApplicableReason 不适用原因（服务端唯一文案来源）。
	NotApplicableReason string `json:"notApplicableReason,omitempty"`
	// LocalCapture 本机抓屏可用性（A 类）：supported / unknown / not-applicable。
	// 服务端按「当前请求是否来自服务端本机」判定，客户端只负责按值渲染提示，
	// 不自行推断「本机能不能用」（避免手机在服务端本机运行时误判）。
	LocalCapture string `json:"localCapture,omitempty"`
	// 以下只在 admin 视图下发（toPublicTool 不填）：预设来源与版本。
	PresetID      string `json:"presetId,omitempty"`
	PresetVersion int    `json:"presetVersion,omitempty"`
}

// （ToolsSettings 定义见上方；AllowServerCommands 是 C·exec 全局开关，
// 本版本恒 false：exec 永不执行。）

// serverCommandEnabled 是本版本 exec 后端的执行开关：恒 false。
// 字段契约（schema）保留以便后续版本排期，但加载/创建校验阶段就拒绝 exec，
// 所以这里的值不会让任何命令真正落地执行（§4.3 / §7 / §10.1）。
const serverCommandEnabled = false

// toolsDoc tools.json 根结构 {version, settings, tools[]}。
type toolsDoc struct {
	Version  int           `json:"version"`
	Settings ToolsSettings `json:"settings"`
	Tools    []ToolEntry   `json:"tools"`
}

const (
	toolsFileName      = "tools.json"
	toolsDocVersion    = 1
	toolsMaxEntries    = 64
	toolsMaxIDRunes    = 64
	toolsMaxLabelRunes = 40
	toolBodyMaxBytes   = 4 << 10
)

var toolIDRe = regexp.MustCompile(`^[a-z0-9][a-z0-9-]{0,63}$`)

// ---- 错误 ----

// typedToolError 带 HTTP 状态与错误码的工具域错误。
type typedToolError struct {
	status int
	code   string
	msg    string
}

func (e typedToolError) Error() string { return e.msg }

func errToolCode(status int, code, format string, args ...any) error {
	return typedToolError{status: status, code: code, msg: fmt.Sprintf(format, args...)}
}

func invalidToolField(format string, args ...any) error {
	return errToolCode(http.StatusBadRequest, "tool_invalid_field", format, args...)
}

func writeToolError(w http.ResponseWriter, err error) {
	var te typedToolError
	if errors.As(err, &te) {
		writeErrCode(w, te.status, te.code, te.msg)
		return
	}
	writeErrCode(w, http.StatusInternalServerError, "tool_internal", err.Error())
}

// toolMsg 生成非格式化错误（把外部字符串当消息，不走 fmt 解释）。
func toolMsg(status int, code, msg string) error {
	return typedToolError{status: status, code: code, msg: msg}
}

// ---- Registry ----

// ToolRegistry 工具条目唯一权威表（COW + RWMutex），先例 ProfileRegistry。
type ToolRegistry struct {
	mu         sync.RWMutex
	path       string
	settings   ToolsSettings
	tools      []ToolEntry
	presetFile PresetFile
	// resolveProfileFn C 类档位解析回调（NewServer 时注入 s.profiles.Resolve 的包装），
	// 避免 Registry 反向依赖 Server。
	resolveProfileFn func(id string) (TranscodePreset, bool)
}

// LoadTools 读 linnaspro-data/tools.json；首次启动为空则用内嵌预设种子生成默认条目
// （builtinEnabled=true 启用：小黄鸭+手机流畅档；mpv 预置停用写入）。
func LoadTools(dataDir string) *ToolRegistry {
	pf, err := loadEmbeddedPresets()
	if err != nil {
		// 预设库是编译期常量：加载失败等价于代码缺陷，启动即暴露。
		panic(fmt.Sprintf("内置工具预设库加载失败: %v", err))
	}
	r := &ToolRegistry{presetFile: pf}
	if strings.TrimSpace(dataDir) != "" {
		r.path = filepath.Join(dataDir, toolsFileName)
	}
	if r.path == "" {
		r.tools = seedToolsFromPresets(pf)
		return r
	}
	if raw, err := os.ReadFile(r.path); err == nil {
		var doc toolsDoc
		if json.Unmarshal(raw, &doc) != nil {
			log.Printf("tools.json 解析失败，改用预设种子: %s", r.path)
			doc = toolsDoc{}
		}
		r.settings = doc.Settings
		r.tools = normalizeLoadedTools(doc.Tools)
		if r.mergeMissingSeedTools(&doc) {
			if err := r.saveLocked(); err != nil {
				log.Printf("重写 tools.json 失败: %v", err)
			}
		}
		return r
	}
	// 首次启动：种子生成（启用 2 条 + mpv 停用），落盘。
	r.tools = seedToolsFromPresets(pf)
	if err := r.saveLocked(); err != nil {
		log.Printf("写入默认 tools.json 失败: %v", err)
	}
	return r
}

// seedToolsFromPresets 从预设 builtinEnabled 生成种子（替代旧硬编码三条）。
func seedToolsFromPresets(pf PresetFile) []ToolEntry {
	now := time.Now().Unix()
	var out []ToolEntry
	for _, p := range pf.Presets {
		if !p.BuiltinEnabled && p.ID != "preset-mpv" {
			continue // 非种子候选（PotPlayer/VLC/Magpie）不自动写入
		}
		out = append(out, toolEntryFromPreset(p, now))
	}
	return out
}

// toolEntryFromPreset 预设 → 条目（source=builtin，revision=1）。
func toolEntryFromPreset(p ToolPreset, now int64) ToolEntry {
	e := ToolEntry{
		ID:            toolEntryIDFromPreset(p.ID),
		Name:          p.Name,
		Type:          p.Type,
		Clients:       append([]ClientScope(nil), p.Clients...),
		Icon:          p.Icon,
		Description:   p.Description,
		Order:         p.Order,
		Enabled:       p.BuiltinEnabled,
		Visibility:    "all",
		UserUsable:    true,
		Activation:    p.ActivationTemplate,
		Source:        sourceBuiltin,
		PresetID:      p.ID,
		PresetVersion: p.PresetVersion,
		Capabilities:  append([]Capability(nil), p.Capabilities...),
		Revision:      1,
		UpdatedAt:     now,
	}
	if p.Type == ToolTypeC {
		e.Command = ToolCommand{Backend: BackendTranscodePreset, PresetID: p.TranscodePresetID}
	}
	// mpv 预置停用：预设 builtinEnabled=false 但仍要求写入条目。
	if p.ID == "preset-mpv" {
		e.Enabled = false
	}
	return e
}

// toolEntryIDFromPreset 预设 id → 条目 id（"preset-duckling-ls" → "duckling-ls"）。
func toolEntryIDFromPreset(presetID string) string {
	id := strings.TrimPrefix(presetID, "preset-")
	if id == "" {
		id = presetID
	}
	return id
}

// mergeMissingSeedTools 补齐缺失的种子条目（只补缺失 id，不覆盖用户改动）。
// 返回是否发生变更（需要落盘）。
func (r *ToolRegistry) mergeMissingSeedTools(doc *toolsDoc) bool {
	added := false
	for _, sp := range seedToolsFromPresets(r.presetFile) {
		if toolExists(r.tools, sp.ID) {
			continue
		}
		r.tools = append(r.tools, sp)
		added = true
	}
	return added
}

func toolExists(list []ToolEntry, id string) bool {
	for _, t := range list {
		if t.ID == id {
			return true
		}
	}
	return false
}

// normalizeLoadedTools 载入归一：去重、缺 source 默认 user、revision>=1。
func normalizeLoadedTools(in []ToolEntry) []ToolEntry {
	out := make([]ToolEntry, 0, len(in))
	seen := map[string]bool{}
	now := time.Now().Unix()
	for i := range in {
		t := in[i]
		t.ID = strings.TrimSpace(t.ID)
		if !toolIDRe.MatchString(t.ID) || seen[t.ID] {
			continue
		}
		seen[t.ID] = true
		if t.Source != "builtin" {
			t.Source = sourceUser
		}
		if t.Revision <= 0 {
			t.Revision = 1
		}
		if t.UpdatedAt == 0 {
			t.UpdatedAt = now
		}
		if t.Visibility == "" {
			t.Visibility = "all"
		}
		out = append(out, t)
		if len(out) >= toolsMaxEntries {
			break
		}
	}
	return out
}

// saveLocked 原子写 tools.json（调用方持写锁）。
func (r *ToolRegistry) saveLocked() error {
	if r.path == "" {
		return nil
	}
	doc := toolsDoc{Version: toolsDocVersion, Settings: r.settings, Tools: r.tools}
	raw, err := json.MarshalIndent(doc, "", "  ")
	if err != nil {
		return err
	}
	if err := os.MkdirAll(filepath.Dir(r.path), 0o755); err != nil {
		return err
	}
	tmp := r.path + ".tmp"
	if err := os.WriteFile(tmp, raw, 0o600); err != nil {
		return err
	}
	if err := os.Rename(tmp, r.path); err != nil {
		_ = os.Remove(tmp)
		return err
	}
	return nil
}

// SetProfileResolver 注入 C 类档位解析回调（NewServer 时调用）。
func (r *ToolRegistry) SetProfileResolver(fn func(id string) (TranscodePreset, bool)) {
	r.mu.Lock()
	r.resolveProfileFn = fn
	r.mu.Unlock()
}

// snapshot 拷贝一份条目快照（COW 读）。
func (r *ToolRegistry) snapshot() []ToolEntry {
	r.mu.RLock()
	defer r.mu.RUnlock()
	out := make([]ToolEntry, len(r.tools))
	copy(out, r.tools)
	return out
}

// Find 按 id 取条目。
func (r *ToolRegistry) Find(id string) (ToolEntry, bool) {
	r.mu.RLock()
	defer r.mu.RUnlock()
	for _, t := range r.tools {
		if t.ID == id {
			return t, true
		}
	}
	return ToolEntry{}, false
}

// Presets 内嵌预设库。
func (r *ToolRegistry) Presets() PresetFile { return r.presetFile }

// normalizeEntry 校验并归一化条目（strict=true admin 保存；先验 schema 再验字段）。
func normalizeEntry(t *ToolEntry, strict bool) error {
	t.ID = strings.TrimSpace(t.ID)
	t.Name = strings.TrimSpace(t.Name)
	t.Description = strings.TrimSpace(t.Description)
	if t.ID == "" {
		return invalidToolField("工具 id 不能为空")
	}
	if !toolIDRe.MatchString(t.ID) {
		return invalidToolField("工具 id 须为小写 kebab-case（字母/数字/短横线）")
	}
	if t.Type != ToolTypeA && t.Type != ToolTypeB && t.Type != ToolTypeC {
		return invalidToolField("工具类型非法: %q（只允许 A/B/C）", string(t.Type))
	}
	if t.Name == "" {
		t.Name = t.ID
	}
	if utf8.RuneCountInString(t.Name) > toolsMaxLabelRunes {
		return invalidToolField("工具名称过长（≤%d 字）", toolsMaxLabelRunes)
	}
	if err := normalizeClients(t); err != nil {
		return err
	}
	if t.Visibility == "" {
		t.Visibility = "all"
	}
	if t.Visibility != "all" && t.Visibility != "admin" {
		return invalidToolField("visibility 只能是 all 或 admin")
	}
	// 能力标签：未知/拦截标签直接拒绝（创建/更新均不允许保存）。
	if err := ValidateCapabilities(t.Capabilities); err != nil {
		return err
	}
	// C·exec 本版本禁用：任何 exec/argv/binaryKey/server-command → 拒绝。
	if t.Activation.Mode == ModeServerCommand || t.Command.Backend == BackendExec ||
		t.Command.BinaryKey != "" || len(t.Command.Argv) > 0 {
		return errToolCode(http.StatusBadRequest, "tool_exec_disabled",
			"服务端命令（exec）后端本版本禁用：不接受 binaryKey/argv/backend=exec")
	}
	// 按类型校验 schema。
	if t.Activation.Mode == "" {
		switch t.Type {
		case ToolTypeA:
			t.Activation.Mode = ModeGuide
		case ToolTypeB:
			t.Activation.Mode = ModeDeeplink
		case ToolTypeC:
			t.Activation.Mode = ModeTranscode
		}
	}
	if err := validateEntryBySchema(t); err != nil {
		return err
	}
	// 标签 × 类型一致性。
	if !tagsConsistentWithType(t) {
		return errToolCode(http.StatusBadRequest, "tool_invalid_capability",
			"能力标签与工具类型不一致（A 类须含 screen-capture；B 类须含 network-stream）")
	}
	return nil
}

// normalizeClients 归一化 clients（缺省按类型给默认：A=server-local-pc，B=any-pc，C=android）。
func normalizeClients(t *ToolEntry) error {
	if len(t.Clients) == 0 {
		switch t.Type {
		case ToolTypeA:
			t.Clients = []ClientScope{ScopeServerLocalPC}
		case ToolTypeB:
			t.Clients = []ClientScope{ScopeAnyPC, ScopeAndroid}
		default:
			t.Clients = []ClientScope{ScopeAndroid}
		}
	}
	for _, c := range t.Clients {
		switch c {
		case ScopeAnyPC, ScopeAndroid, ScopeServerLocalPC:
		default:
			return invalidToolField("clients 非法取值: %q", string(c))
		}
	}
	return nil
}

// builtinLockedField 判断更新是否改动了 builtin 敏感字段（§3.5）。
// 敏感字段：type / activation.mode / activation.urlTemplate /
// command.backend / command.binaryKey / command.argv / command.presets(presetId)。
func builtinLockedField(old, neu ToolEntry) string {
	if old.Type != neu.Type {
		return "type"
	}
	if old.Activation.Mode != neu.Activation.Mode {
		return "activation.mode"
	}
	if old.Activation.URLTemplate != neu.Activation.URLTemplate {
		return "activation.urlTemplate"
	}
	if old.Command.Backend != neu.Command.Backend {
		return "command.backend"
	}
	if old.Command.BinaryKey != neu.Command.BinaryKey {
		return "command.binaryKey"
	}
	if old.Command.PresetID != neu.Command.PresetID {
		return "command.presets"
	}
	if strings.Join(old.Command.Argv, "\x00") != strings.Join(neu.Command.Argv, "\x00") {
		return "command.argv"
	}
	return ""
}

// toolEntryEqual 判断两条目实质相同（忽略 revision/updatedAt）。
func toolEntryEqual(a, b ToolEntry) bool {
	a.Revision, a.UpdatedAt = 0, 0
	b.Revision, b.UpdatedAt = 0, 0
	x, _ := json.Marshal(a)
	y, _ := json.Marshal(b)
	return string(x) == string(y)
}

// Create admin 创建条目（source 强制 user）。
func (r *ToolRegistry) Create(t ToolEntry) (ToolEntry, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	return r.createLocked(t)
}

func (r *ToolRegistry) createLocked(t ToolEntry) (ToolEntry, error) {
	t.Source = sourceUser
	t.PresetID = ""
	t.PresetVersion = 0
	if err := normalizeEntry(&t, true); err != nil {
		return ToolEntry{}, err
	}
	if toolExists(r.tools, t.ID) {
		return ToolEntry{}, toolMsg(http.StatusConflict, "tool_exists", "工具 id 已存在: "+t.ID)
	}
	if len(r.tools) >= toolsMaxEntries {
		return ToolEntry{}, errToolCode(http.StatusBadRequest, "tool_limit", "工具数量已达上限 %d", toolsMaxEntries)
	}
	t.Revision = 1
	t.UpdatedAt = time.Now().Unix()
	next := append(append([]ToolEntry(nil), r.tools...), t)
	if err := r.commitLocked(next); err != nil {
		return ToolEntry{}, err
	}
	return t, nil
}

// Update admin 更新条目：builtin 敏感字段锁定（改则 409 tool_builtin_locked）；
// 任何实质变更 → revision++（旧票据失效）。
func (r *ToolRegistry) Update(t ToolEntry) (ToolEntry, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	idx := -1
	for i := range r.tools {
		if r.tools[i].ID == t.ID {
			idx = i
			break
		}
	}
	if idx < 0 {
		return ToolEntry{}, toolMsg(http.StatusNotFound, "tool_not_found", "工具不存在: "+t.ID)
	}
	old := r.tools[idx]
	if old.Source == sourceBuiltin {
		if f := builtinLockedField(old, t); f != "" {
			return ToolEntry{}, toolMsg(http.StatusConflict, "tool_builtin_locked",
				"内置条目敏感字段不可改: "+f)
		}
	}
	// 来源与预设绑定不允许通过 update 改。
	t.Source = old.Source
	t.PresetID = old.PresetID
	t.PresetVersion = old.PresetVersion
	if err := normalizeEntry(&t, true); err != nil {
		return ToolEntry{}, err
	}
	if !toolEntryEqual(old, t) {
		t.Revision = old.Revision + 1
	} else {
		t.Revision = old.Revision
	}
	t.UpdatedAt = time.Now().Unix()
	next := append([]ToolEntry(nil), r.tools...)
	next[idx] = t
	if err := r.commitLocked(next); err != nil {
		return ToolEntry{}, err
	}
	return t, nil
}

// Toggle 启用/停用；启用前再验拦截标签与类型一致性（双保险）。变更 → revision++。
func (r *ToolRegistry) Toggle(id string, enabled bool) (ToolEntry, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	idx := -1
	for i := range r.tools {
		if r.tools[i].ID == id {
			idx = i
			break
		}
	}
	if idx < 0 {
		return ToolEntry{}, toolMsg(http.StatusNotFound, "tool_not_found", "工具不存在: "+id)
	}
	t := r.tools[idx]
	if enabled {
		if hasAnyBlockingCapability(t.Capabilities) {
			return ToolEntry{}, errToolCode(http.StatusBadRequest, "tool_invalid_capability",
				"含拦截性能力标签，禁止启用")
		}
		if !tagsConsistentWithType(&t) {
			return ToolEntry{}, errToolCode(http.StatusBadRequest, "tool_invalid_capability",
				"能力标签与类型不一致，禁止启用")
		}
	}
	if t.Enabled != enabled {
		t.Enabled = enabled
		t.Revision++
		t.UpdatedAt = time.Now().Unix()
	}
	next := append([]ToolEntry(nil), r.tools...)
	next[idx] = t
	if err := r.commitLocked(next); err != nil {
		return ToolEntry{}, err
	}
	return t, nil
}

// Delete 删除条目（仅 source=user；内置条目不可删 → 409 tool_builtin_locked）。
// 删除同样让该 id 的旧票据失效（Find 找不到 → 票据兑换失败）。
func (r *ToolRegistry) Delete(id string) error {
	r.mu.Lock()
	defer r.mu.Unlock()
	idx := -1
	for i := range r.tools {
		if r.tools[i].ID == id {
			idx = i
			break
		}
	}
	if idx < 0 {
		return toolMsg(http.StatusNotFound, "tool_not_found", "工具不存在: "+id)
	}
	if r.tools[idx].Source == sourceBuiltin {
		return toolMsg(http.StatusConflict, "tool_builtin_locked", "内置条目不可删除")
	}
	next := make([]ToolEntry, 0, len(r.tools)-1)
	next = append(next, r.tools[:idx]...)
	next = append(next, r.tools[idx+1:]...)
	return r.commitLocked(next)
}

// GetSettings 读全局工具设置。
func (r *ToolRegistry) GetSettings() ToolsSettings {
	r.mu.RLock()
	defer r.mu.RUnlock()
	return r.settings
}

// SetSettings 改全局工具设置（COW 落盘）。
func (r *ToolRegistry) SetSettings(s ToolsSettings) (ToolsSettings, error) {
	r.mu.Lock()
	defer r.mu.Unlock()
	prev := r.settings
	r.settings = s
	if err := r.saveLocked(); err != nil {
		r.settings = prev
		return prev, err
	}
	return s, nil
}

// commitLocked 原子替换内存表并落盘（落盘失败回滚）。
func (r *ToolRegistry) commitLocked(next []ToolEntry) error {
	prev := r.tools
	r.tools = next
	if err := r.saveLocked(); err != nil {
		r.tools = prev
		return err
	}
	return nil
}

// FromPreset 从预设生成条目（source=builtin，默认停用待验证后启用）。
// 重复 id → 409 presetlib_already_added。
func (r *ToolRegistry) FromPreset(p *ToolPreset) (ToolEntry, error) {
	if p == nil {
		return ToolEntry{}, toolMsg(http.StatusNotFound, errCodePresetNotFound, "预设不存在")
	}
	r.mu.Lock()
	defer r.mu.Unlock()
	e := toolEntryFromPreset(*p, time.Now().Unix())
	e.Enabled = false // 一键添加后默认停用，待 admin 验证后启用
	if toolExists(r.tools, e.ID) {
		return ToolEntry{}, toolMsg(http.StatusConflict, errCodePresetAlreadyAdd,
			"该预设已添加: "+p.ID)
	}
	if len(r.tools) >= toolsMaxEntries {
		return ToolEntry{}, errToolCode(http.StatusBadRequest, "tool_limit", "工具数量已达上限 %d", toolsMaxEntries)
	}
	next := append(append([]ToolEntry(nil), r.tools...), e)
	if err := r.commitLocked(next); err != nil {
		return ToolEntry{}, err
	}
	return e, nil
}

// toPublicTool 脱敏：C 类不下发原始终端细节，B 类仅下发模板形态。
// localCaptureFor 计算 A 类（抓屏后处理）工具在当前请求端是否可用：
// 只有「来源确实是服务端本机」才算 supported，否则 not-applicable 之外的端一律 unknown，
// 让客户端如实显示「无法确认本机」而不是暗示可用。
func localCaptureFor(t ToolEntry, isLocal bool) string {
	if t.Type != ToolTypeA {
		return ""
	}
	if !hasCapability(t.Capabilities, CapScreenCapture) {
		return ""
	}
	if isLocal {
		return "supported"
	}
	return "unknown"
}

func (r *ToolRegistry) toPublicTool(t ToolEntry, notApplicable string) PublicTool {
	return r.toPublicToolFor(t, notApplicable, false)
}

// toPublicToolFor 同 toPublicTool，额外按请求端填充 localCapture（available/activate 用）。
func (r *ToolRegistry) toPublicToolFor(t ToolEntry, notApplicable string, isLocal bool) PublicTool {
	pub := PublicTool{
		ID:                  t.ID,
		Name:                t.Name,
		Type:                t.Type,
		Clients:             append([]ClientScope(nil), t.Clients...),
		Icon:                t.Icon,
		Description:         t.Description,
		Order:               t.Order,
		Activation:          t.Activation,
		Capabilities:        append([]Capability(nil), t.Capabilities...),
		Source:              t.Source,
		NotApplicableReason: notApplicable,
		LocalCapture:        localCaptureFor(t, isLocal),
	}
	if t.Type == ToolTypeC {
		pub.Activation.URLTemplate = ""
		pub.Transcode = r.transcodeView(t)
	}
	return pub
}

// transcodeView C 类档位视图：引用现有 ProfileRegistry 的档位。
func (r *ToolRegistry) transcodeView(t ToolEntry) []TranscodePreset {
	if r.resolveProfileFn == nil {
		return []TranscodePreset{{ID: t.Command.PresetID, Label: "档位未知"}}
	}
	prof, ok := r.resolveProfileFn(t.Command.PresetID)
	if !ok {
		return []TranscodePreset{{ID: t.Command.PresetID, Label: "档位缺失", Note: "原档位已被删除，请管理员重新配置"}}
	}
	return []TranscodePreset{prof}
}

// Available 适用条目 + excluded（不适用但需向用户解释原因）：
// 闸门 = enabled → 拦截标签二次判断 → 标签一致性 → visibility → clients+本机判定。
func (r *ToolRegistry) Available(client ToolClient, isLocal bool, isAdmin bool) (tools []PublicTool, excluded []PublicTool) {
	for _, t := range r.snapshot() {
		if !t.Enabled || !t.UserUsable {
			continue
		}
		// ① 拦截标签：框架层拒绝，任何端都不出现（手工改文件塞进来也过滤）。
		if hasAnyBlockingCapability(t.Capabilities) {
			continue
		}
		// ② 类型-标签一致性：不一致视为非法配置，不出现。
		if !tagsConsistentWithType(&t) {
			continue
		}
		// ③ admin 可见性。
		if t.Visibility == "admin" && !isAdmin {
			continue
		}
		// ④ 适用性闸门：clients 匹配 + 本机判定。
		if clientApplies(&t, client, isLocal) {
			tools = append(tools, r.toPublicToolFor(t, "", isLocal))
			continue
		}
		// ⑤ 不适用：只有「该端能理解的原因」才放进 excluded。
		if reason := ReasonFor(&t, client, isLocal); reason != "" {
			excluded = append(excluded, r.toPublicToolFor(t, reason, isLocal))
		}
	}
	return tools, excluded
}

// normalizeVPathParam 校验 vpath：必须以 / 开头、不含 ..、长度受限。
func normalizeVPathParam(v string) (string, error) {
	v = strings.TrimSpace(v)
	if v == "" {
		return "", invalidToolField("vpath 必填")
	}
	if len(v) > 1024 {
		return "", invalidToolField("vpath 过长")
	}
	if strings.Contains(v, "..") {
		return "", invalidToolField("vpath 不得含 ..")
	}
	if !strings.HasPrefix(v, "/") {
		return "", invalidToolField("vpath 必须是虚拟路径（/libN/...）")
	}
	return v, nil
}

// ---- 票据 ----

// 票据实现见 tools_ticket.go（ToolTicket / toolTicketTTL / toolTicketStore，
// s.toolTickets 挂 Server）：绑 toolID/vpath/revision/exp，60 秒过期，
// 60 秒内可重复用于 Range 请求，条目 revision++ 即失效。

// ---- Admin 视图 ----

// PublicForAdmin admin 侧单条目视图。
func (r *ToolRegistry) PublicForAdmin(id string) PublicTool {
	t, ok := r.Find(id)
	if !ok {
		return PublicTool{}
	}
	return r.toAdminTool(t)
}

// ListAdmin admin 全量条目列表。
func (r *ToolRegistry) ListAdmin() []PublicTool {
	var out []PublicTool
	for _, t := range r.snapshot() {
		out = append(out, r.toAdminTool(t))
	}
	return out
}

// toAdminTool admin 视图：在脱敏视图基础上补预设来源（前端据此渲染「来自预设」与锁图标）。
func (r *ToolRegistry) toAdminTool(t ToolEntry) PublicTool {
	pub := r.toPublicTool(t, "")
	pub.PresetID = t.PresetID
	pub.PresetVersion = t.PresetVersion
	return pub
}

// isServerLocalRequest 判定请求是否来自服务端本机（回环地址）。
// 复用 clientIP 的口径：仅当解析出的 IP 是回环时才算本机。
func isServerLocalRequest(r *http.Request) bool {
	host := clientIP(r)
	ip := net.ParseIP(host)
	return ip != nil && ip.IsLoopback()
}
