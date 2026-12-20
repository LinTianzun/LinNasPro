package main

// 能力标签体系（E02）：A/B/C 之外的第二维度。
// 设计稿 docs/EXTERNAL_TOOLS_ECOSYSTEM_ARCHITECTURE.md §4。

import (
	"fmt"
	"net/http"
	"strings"
)

// Capability 能力标签（闭合枚举，版本化；未知标签拒绝）。
type Capability string

const (
	// —— 描述性标签（非拦截）——
	CapScreenCapture  Capability = "screen-capture"   // 抓屏后处理（A 类机理）
	CapNetworkStream  Capability = "network-stream"   // 网络流播放（B 类机理）
	CapReadOnly       Capability = "read-only"        // 只读
	CapNeedsClientApp Capability = "needs-client-app" // 需客户端已安装播放器（提示不拦）
	CapNeedsAdmin     Capability = "needs-admin"      // admin only（C·exec 双闸门语义）
	CapPaidLicense    Capability = "paid-license"     // 需自备付费授权（提示）

	// —— 拦截性标签（命中即框架层拒绝）——
	CapOfflineFileProcess Capability = "offline-file-process" // 离线文件处理
	CapNewRuntimeDep      Capability = "new-runtime-dep"      // 需新运行时依赖
	CapNeedsElevation     Capability = "needs-elevation"      // 需 UAC 提权
	CapWritesRegistry     Capability = "writes-registry"      // 写系统注册表
)

// blockingCapabilities 拦截标签集合：预设库加载/创建/启用/闸门四层拦截。
var blockingCapabilities = map[Capability]bool{
	CapOfflineFileProcess: true,
	CapNewRuntimeDep:      true,
	CapNeedsElevation:     true,
	CapWritesRegistry:     true,
}

// validCapabilities 闭合枚举全集。
var validCapabilities = map[Capability]bool{
	CapScreenCapture:      true,
	CapNetworkStream:      true,
	CapReadOnly:           true,
	CapNeedsClientApp:     true,
	CapNeedsAdmin:         true,
	CapPaidLicense:        true,
	CapOfflineFileProcess: true,
	CapNewRuntimeDep:      true,
	CapNeedsElevation:     true,
	CapWritesRegistry:     true,
}

// hasAnyBlockingCapability 是否命中拦截标签。
func hasAnyBlockingCapability(caps []Capability) bool {
	for _, c := range caps {
		if blockingCapabilities[c] {
			return true
		}
	}
	return false
}

// hasCapability 是否带某个标签。
func hasCapability(caps []Capability, want Capability) bool {
	for _, c := range caps {
		if c == want {
			return true
		}
	}
	return false
}

// ValidateCapabilities 校验标签：未知 → tool_invalid_capability；
// 拦截标签 → tool_invalid_capability（不允许保存）。
// 返回 nil 表示通过。
func ValidateCapabilities(caps []Capability) error {
	for _, c := range caps {
		if !validCapabilities[c] {
			return toolMsg(http.StatusBadRequest, "tool_invalid_capability",
				fmt.Sprintf("未知能力标签 %q（闭合枚举，见 /api/tools/schema）", string(c)))
		}
		if blockingCapabilities[c] {
			return toolMsg(http.StatusBadRequest, "tool_invalid_capability",
				fmt.Sprintf("能力标签 %q 为拦截性标签，禁止保存", string(c)))
		}
	}
	return nil
}

// tagsConsistentWithType 标签 × 类型一致性（§4.4 矩阵）：
// A 必含 screen-capture；B 必含 network-stream；C·transcode 无必含标签但不得带 A/B 机理标签。
func tagsConsistentWithType(t *ToolEntry) bool {
	if hasAnyBlockingCapability(t.Capabilities) {
		return false
	}
	has := func(c Capability) bool {
		for _, x := range t.Capabilities {
			if x == c {
				return true
			}
		}
		return false
	}
	switch t.Type {
	case ToolTypeA:
		if !has(CapScreenCapture) {
			return false
		}
		if has(CapNetworkStream) {
			return false // A 类不应带 B 类机理标签
		}
		return true
	case ToolTypeB:
		if !has(CapNetworkStream) {
			return false
		}
		if has(CapScreenCapture) {
			return false
		}
		return true
	case ToolTypeC:
		// C·transcode：不得带 A/B 机理标签；needs-admin 仅 C·exec（本版本禁用）。
		if has(CapScreenCapture) || has(CapNetworkStream) {
			return false
		}
		return true
	}
	return false
}

// ReasonFor 生成 notApplicableReason（服务端唯一文案来源，前端不硬编码）。
// 场景文案（§4.3）：A 类抓屏对手机无效 / paid-license 提示 / B 类仅 PC。
func ReasonFor(t *ToolEntry, client ToolClient, isLocal bool) string {
	has := func(c Capability) bool {
		for _, x := range t.Capabilities {
			if x == c {
				return true
			}
		}
		return false
	}
	android := client == ClientAndroidTool
	applies := clientApplies(t, client, isLocal)
	switch t.Type {
	case ToolTypeA:
		// ① A 类（抓屏后处理）被手机请求：机理对手机无效（不论服务端是否本机）。
		if android {
			return "仅捕获服务端本机屏幕，手机播放画面在手机上，此工具对手机无效"
		}
		// ② 需要服务端本机但请求来自局域网 PC。
		if !applies {
			return "此工具仅对服务端本机画面生效"
		}
	case ToolTypeB:
		// ③ B 类播放器不覆盖手机端。
		if android && !applies {
			return "此播放器仅适用于 PC；手机上请用系统或已安装的播放器打开"
		}
	}
	if !applies {
		// ④ 其余不适用（clients 不匹配且没有更具体的原因）。
		return "当前端不适用此工具"
	}
	// ⑤ 适用但需要提示：付费授权 / 需已安装播放器。
	if has(CapPaidLicense) {
		return "需自备付费授权"
	}
	if has(CapNeedsClientApp) {
		return "需客户端已安装对应播放器"
	}
	return ""
}

// normalizeToolClient 客户端参数归一化。
func normalizeToolClient(c string) ToolClient {
	switch strings.ToLower(strings.TrimSpace(c)) {
	case "android", "phone", "mobile":
		return ClientAndroidTool
	case "pc", "any-pc", "anypc":
		return ClientAnyPCTool
	case "server-local-pc", "serverlocal", "local":
		return ClientAnyPCTool
	default:
		return ClientAnyPCTool
	}
}

// clientApplies 适用性闸门：clients 匹配 + 本机判定。
func clientApplies(t *ToolEntry, client ToolClient, isLocal bool) bool {
	if !isLocal && len(t.Clients) > 0 {
		onlyLocal := true
		for _, c := range t.Clients {
			if c != ScopeServerLocalPC {
				onlyLocal = false
				break
			}
		}
		if onlyLocal {
			return false
		}
	}
	if len(t.Clients) == 0 {
		return true
	}
	for _, c := range t.Clients {
		// any-pc 覆盖所有桌面请求；server-local-pc 只对「来自服务端本机的 PC 请求」
		// 成立（上面的 isLocal 判定已先挡掉非本机），因此对 PC 请求同样算适用。
		if client == ClientAnyPCTool && (c == ScopeAnyPC || c == ScopeServerLocalPC) {
			return true
		}
		if client == ClientAndroidTool && c == ScopeAndroid {
			return true
		}
	}
	return false
}
