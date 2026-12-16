# LinNasPro「外置工具生态」插件化演进架构设计 + 任务分解

> 状态：架构设计（供工程师实现，**设计态**）｜架构师：高见远（Gao）
> 依据：[EXTERNAL_TOOLS_CATALOG.md](EXTERNAL_TOOLS_CATALOG.md)（产品调研/工具目录）、[EXTERNAL_TOOLS_PRD.md](EXTERNAL_TOOLS_PRD.md)
> 承接：[EXTERNAL_TOOLS_ARCHITECTURE.md](EXTERNAL_TOOLS_ARCHITECTURE.md)（上一轮「外置工具框架」定稿设计，**本轮在其上增量，不推翻**）
> 关联：[ARCHITECTURE.md](ARCHITECTURE.md) · [COEXISTENCE.md](COEXISTENCE.md) · [AGENTS.md](../AGENTS.md)
> 本轮只做架构与任务分解，不含实现代码；**不改版本号**。

---

## 1. 现状与目标

### 1.1 事实澄清：上一轮框架是「设计态、未落地」

在动手前先对齐一个**关键事实**（本轮所有决策都建立在它之上）：

- 上一轮 `EXTERNAL_TOOLS_ARCHITECTURE.md`（723 行）是**架构设计稿**，尚未进入实现。经核对真实仓库：**不存在** `server/tools*.go`、不存在 `/api/tools` 路由、不存在 `linnaspro-data/tools.json`、Web 端**不存在** `ExternalTools.vue` / `ToolsSettings.vue`。`server/profile.go` 是「用户资料」域，与外置工具无关，**切勿混淆**。
- 因此上一轮定稿的 **ToolEntry 数据模型、`tools.json` 独立落盘、三类 A/B/C、四种激活模式（guide/deeplink/transcode/server-command）、适用性闸门、短时效只读票据、C·exec 的 admin 双闸门、Q-A1~A8 结论** 都是**契约**，不是既成代码。

**本设计的立场：一脉相承、只做增量，绝不推翻上一轮契约。** 本轮解决的新问题是用户提出的——**「工具肯定不止一个，以后还要引入其他工具，应该怎么办？」**——核心诉求是让框架能**持续、低成本、安全**地吃进新工具。

### 1.2 本轮目标（在上一轮契约之上加一层「生态层」）

| 目标 | 架构落点（本轮增量） | 承接上一轮什么 |
|---|---|---|
| **零代码接入** | 新增**内置只读预设库** `tool-presets.json`（随 exe 内嵌）+ **类型化 schema**：同类型新工具只填模板字段、不改前端、不重编译 | 承接 ToolEntry / 四种激活模式；预设「一键生成条目」直接产出 ToolEntry |
| **安全不腐化** | 新增**能力标签**（第二维度）驱动闸门**二次判断**：拦截标签命中即框架层拒绝，不靠 admin 自觉 | 承接适用性闸门 / 双闸门 / 来源限定；闸门多一道标签过滤 |
| **多端一致** | `PublicTool` 新增 `notApplicableReason`；服务端**唯一文案来源**，前端不硬编码 | 承接 `note` 唯一文案来源、服务端权威 |
| **可溯源、可覆盖** | `ToolEntry` 新增 `source(builtin/user)` + `presetId`；builtin 敏感字段只读 | 承接 `tools.json` 与 CRUD；新增「来源」维度 |
| **安全红线不破** | 预设库**只读、无 exe、不下载不安装**；**C·exec 永不进预设**；通用命令/AI 超分/下载器/提权一律框架层拒绝 | 承接 PRD §4.4 五条 + 单 exe + 共存 |

### 1.3 明确不做（Non-goals，延续并收窄）

- **不做「工具商店 / 自动安装器」**：预设库**只含元数据模板，绝不含可执行文件、不自动下载/安装任何软件**。一旦自动下载安装 exe，就破坏「单 exe 零依赖 + 来源限定 + 供应链安全」——**这条线不能越**。
- **不做外部工具包 / 第三方 manifest 分发**（演进阶梯的 L3，列为 **P2 储备，本轮不实现**）。
- **C·exec 永不进预设库**（只在 admin 显式配置 + 全局开关下可用，本轮只定义结构与校验、不实现执行）。
- 不扫描磁盘自动登记 exe、不读注册表、不写注册表、不占端口、不碰 LinNAS 目录/图标。

### 1.4 前置依赖与「若上一轮未落地，本轮如何自洽」

本轮增量天然依赖上一轮的**数据层与闸门骨架**。为防「两张皮」，给出**双轨自洽方案**：

| 上一轮状态 | 本轮 E01 的处理 |
|---|---|
| **已落地** T01（模型+落盘+注册表）/T02（API+闸门+审计） | E01 只做**字段增量**（source/capabilities/presetId/presetVersion）+ 预设库 embed 加载 + `PublicTool.notApplicableReason`。 |
| **未落地**（当前仓库即此状态） | **E01 内置「自洽基线」**：把上一轮 T01 的**最小子集**一并落地——`ToolEntry`/`ToolActivation`/`ToolCommand`/`TranscodePreset`/`PublicTool` 基础结构、`tools.json` 原子落盘、内存 `ToolRegistry`(COW+RWMutex)、`toPublicTool` 脱敏、`isServerLocalRequest`、三条种子条目；**并在此基线上直接叠加本轮增量字段**。E02/E03 再补闸门、票据、审计、CRUD（上一轮 T02 子集）与本轮新 API。 |

> 结论：**本轮是自洽可交付的**——即便上一轮代码尚未落地，按 E01→E05 顺序也能一次把「上一轮契约骨架 + 本轮生态层」建成；若上一轮已落地，则本轮退化为纯增量，不返工。

---

## 2. 演进路径全景（成熟度阶梯）

```mermaid
flowchart LR
    L0["L0 硬编码工具<br/>小黄鸭写死在播放页<br/>接入=改代码+重编译"]
    L1["L1 数据驱动注册<br/>ToolEntry + tools.json<br/>(上一轮定稿·设计态)"]
    L2["L2 内置预设库 + 能力标签<br/>tool-presets.json + 类型化 schema<br/>(本轮目标·落地)"]
    L3["L3 外部工具包/manifest 分发<br/>第三方 manifest 导入<br/>(P2 储备·本轮不实现)"]

    L0 -->|"配置化"| L1
    L1 -->|"预设化 + 标签化"| L2
    L2 -->|"分发化(需签名/白名单/沙箱)"| L3

    classDef cur fill:#e8f5e9,stroke:#2e7d32,stroke-width:2px;
    classDef next fill:#fff4e5,stroke:#f5a524;
    class L2 cur;
    class L3 next;
```

| 级别 | 接入一个新工具的成本 | 安全面 | 适用阶段 | 本轮定位 |
|---|---|---|---|---|
| **L0 硬编码** | 改前端/后端代码 + 重编译 exe | 小但僵化，每加一个工具都改代码，容易埋后门 | 仅早期 | 已淘汰 |
| **L1 数据驱动注册** | admin 在设置页**手填**全部字段（type/clients/activation/模板） | 受控但**依赖 admin 懂字段**：手填错字段或选了危险工具就可能配出危险项 | 上一轮 | 承接（契约） |
| **L2 内置预设库 + 能力标签** | 从预设库**一键添加**；同类型工具只填模板字段，**零代码** | **预设经项目方审定**（来源限定/无 exe/安全基线）+ **能力标签闸门自动拦截**危险工具 | **本轮** | **本轮做到这一级** |
| **L3 外部工具包 / manifest 分发** | 导入第三方 manifest | **引入供应链风险**：第三方可写 manifest，需签名、白名单、沙箱、审核，否则等于开放后门 | 未来（P2 储备） | **本轮不实现**，仅预留演进接口 |

**本轮边界一句话**：做到 **L2**（只读内嵌预设库 + 能力标签 + 类型化 schema + 来源标记 + 一键添加），**L3（外部工具包/manifest 分发）作为 P2 储备、明确不实现**。

---

## 3. 内置预设库设计（`tool-presets.json`）

### 3.1 定位与红线

- **轻量只读模板库**：随 exe 内嵌、**不接 Web 写入**、随应用版本升级。
- **只含元数据模板**：名称/类型/适用端/激活模板/诚实文案/风险等级/前置条件/能力标签/默认启用位——**绝不含任何可执行文件、不自动下载/安装**。
- **默认启用 2 条 + 预置停用 1 条**：小黄鸭（A，默认启用）、手机流畅档（C·transcode，默认启用）、mpv（B，预置停用待启用）。
- **C·exec 永不进预设库**（代码层强制，见 §6）。

### 3.2 Go struct（`ToolPreset` / `PresetFile`）

```go
// RiskLevel 驱动 UI 警示色。
type RiskLevel string
const (
    RiskLow    RiskLevel = "low"
    RiskMedium RiskLevel = "medium"
    RiskHigh   RiskLevel = "high"
)

// ToolPreset 是一条只读预设模板（元数据，不含 exe、不含 exec 后端）。
type ToolPreset struct {
    ID                 string            `json:"id"`                 // 稳定 kebab-case，如 "preset-duckling-ls"
    PresetVersion      int               `json:"presetVersion"`      // 预设自身版本，用于升级比对
    Name               string            `json:"name"`
    Type               ToolType          `json:"type"`               // A | B | C（C 仅允许 transcode-preset）
    Clients            []ClientScope     `json:"clients"`
    Icon               string            `json:"icon,omitempty"`
    Description        string            `json:"description,omitempty"`
    Order              int               `json:"order,omitempty"`
    ActivationTemplate ToolActivation    `json:"activationTemplate"` // 按类型的激活模板（复用上一轮结构）
    TranscodePresets   []TranscodePreset `json:"transcodePresets,omitempty"` // 仅 type=C 时携带固定档位
    DefaultNote        string            `json:"defaultNote"`        // 添加前确认对话框的诚实提示（预设专用）
    RiskLevel          RiskLevel         `json:"riskLevel"`
    Prerequisites      []string          `json:"prerequisites,omitempty"` // 如 ["paid-license","windows-only"]
    Capabilities       []Capability      `json:"capabilities"`       // 能力标签（见 §4）
    BuiltinEnabled     bool              `json:"builtinEnabled"`     // 首次启动是否自动写入 tools.json 并启用
}

// PresetFile 是 tool-presets.json 的根结构。
type PresetFile struct {
    PresetVersion int          `json:"presetVersion"` // 整份预设库版本
    MinAppVersion string       `json:"minAppVersion"` // 兼容下限（预留，字符串比较）
    Presets       []ToolPreset `json:"presets"`
}
```

> `defaultNote` 与 `activationTemplate.note` 的分工：`activationTemplate.note` 会写进条目的 `Activation.Note`（激活时展示给用户）；`defaultNote` 仅用于「一键添加」前的确认对话框（admin 侧），提示风险/前置条件，**不进条目**。

### 3.3 JSON 形状（内嵌种子 + P1 候选）

内嵌 `server/assets/tool-presets.json`（**只读**）：

```json
{
  "presetVersion": 1,
  "minAppVersion": "1.0.0",
  "presets": [
    {
      "id": "preset-duckling-ls",
      "presetVersion": 1,
      "name": "小黄鸭 · Lossless Scaling",
      "type": "A",
      "clients": ["server-local-pc"],
      "icon": "sparkles",
      "description": "本机桌面后处理：缩放与插帧，仅对服务端本机画面生效",
      "order": 10,
      "activationTemplate": {
        "mode": "guide",
        "popout": true,
        "hotkeys": ["Alt+Z", "Ctrl+Alt+Shift+S"],
        "guide": [
          "点击『独立窗口』打开仅含视频的窗口",
          "切到小黄鸭，对该窗口按热键开启缩放/帧生成",
          "回到视频窗口确认画面已被捕获（本工具不解码视频）"
        ],
        "note": "仅捕获服务端本机屏幕；手机播放画面在手机上，本工具对手机无效。"
      },
      "defaultNote": "需自备 Steam 付费授权；仅服务端本机 PC 生效，对手机无效。",
      "riskLevel": "low",
      "prerequisites": ["paid-license", "windows-only"],
      "capabilities": ["screen-capture", "read-only"],
      "builtinEnabled": true
    },
    {
      "id": "preset-mobile-smooth",
      "presetVersion": 1,
      "name": "手机流畅播放",
      "type": "C",
      "clients": ["android"],
      "icon": "phone",
      "description": "降低码率/分辨率，让手机解码更流畅（非插帧）",
      "order": 20,
      "activationTemplate": { "mode": "transcode" },
      "transcodePresets": [
        { "id": "mobile-lite", "label": "流畅档 (720p)", "maxWidth": 1280, "maxHeight": 720, "videoBps": 1500000, "audioBps": 96000, "container": "frag-mp4", "note": "降低解码负担、更流畅；不是插帧，画质略降。" },
        { "id": "mobile-data", "label": "省流档 (480p)", "maxWidth": 854, "maxHeight": 480, "videoBps": 800000, "audioBps": 64000, "container": "frag-mp4", "note": "更低码率，适合弱网；不是插帧。" }
      ],
      "defaultNote": "复用服务端现有 ffmpeg 转码，只降码率/分辨率，不是插帧、不是 AI 增强。",
      "riskLevel": "low",
      "prerequisites": ["offline-file-process=false"],
      "capabilities": ["read-only"],
      "builtinEnabled": true
    },
    {
      "id": "preset-mpv",
      "presetVersion": 1,
      "name": "用 mpv 打开",
      "type": "B",
      "clients": ["any-pc", "android"],
      "icon": "play",
      "description": "把视频流交给本机播放器打开（短时效只读链接）",
      "order": 30,
      "activationTemplate": {
        "mode": "deeplink",
        "urlTemplate": "{streamUrl}",
        "note": "链接 60 秒有效，含只读凭据；请勿转发。"
      },
      "defaultNote": "需客户端已安装 mpv；链接含只读凭据、60 秒过期。",
      "riskLevel": "low",
      "prerequisites": ["needs-client-app:mpv"],
      "capabilities": ["network-stream", "read-only", "needs-client-app"],
      "builtinEnabled": false
    },
    {
      "id": "preset-potplayer",
      "presetVersion": 1,
      "name": "用 PotPlayer 打开",
      "type": "B",
      "clients": ["any-pc"],
      "icon": "play",
      "description": "Windows 播放器，把视频流交给本机 PotPlayer 打开",
      "order": 40,
      "activationTemplate": {
        "mode": "deeplink",
        "urlTemplate": "{streamUrl}",
        "note": "链接 60 秒有效，含只读凭据；请勿转发。"
      },
      "defaultNote": "需本机已安装 PotPlayer；闭源免费软件，仅传只读链接、不捆绑分发。",
      "riskLevel": "low",
      "prerequisites": ["needs-client-app:PotPlayer", "windows-only"],
      "capabilities": ["network-stream", "read-only", "needs-client-app"],
      "builtinEnabled": false
    },
    {
      "id": "preset-vlc",
      "presetVersion": 1,
      "name": "用 VLC 打开",
      "type": "B",
      "clients": ["any-pc", "android"],
      "icon": "play",
      "description": "跨平台开源播放器，桌面与手机都可打开视频流",
      "order": 50,
      "activationTemplate": {
        "mode": "deeplink",
        "urlTemplate": "{streamUrl}",
        "note": "链接 60 秒有效，含只读凭据；请勿转发。"
      },
      "defaultNote": "需客户端已安装 VLC；Android 需已装检测。",
      "riskLevel": "low",
      "prerequisites": ["needs-client-app:VLC"],
      "capabilities": ["network-stream", "read-only", "needs-client-app"],
      "builtinEnabled": false
    },
    {
      "id": "preset-magpie",
      "presetVersion": 1,
      "name": "Magpie 超分",
      "type": "A",
      "clients": ["server-local-pc"],
      "icon": "sparkles",
      "description": "开源免费的本机窗口超分（抓屏后处理，仅指引）",
      "order": 60,
      "activationTemplate": {
        "mode": "guide",
        "popout": true,
        "hotkeys": ["Ctrl+Shift+A"],
        "guide": [
          "点击『独立窗口』打开仅含视频的窗口",
          "切到 Magpie 选择该窗口并按热键超分",
          "回到视频窗口确认画面已被处理（本工具不解码视频）"
        ],
        "note": "仅捕获服务端本机屏幕；与同类抓屏工具（小黄鸭）二选一，对手机无效。"
      },
      "defaultNote": "开源免费；与小黄鸭同为本机抓屏后处理，二者对同一窗口会冲突，二选一。",
      "riskLevel": "low",
      "prerequisites": ["windows-only"],
      "capabilities": ["screen-capture", "read-only"],
      "builtinEnabled": false
    }
  ]
}
```

> **种子 vs 候选**：`builtinEnabled=true` 的 2 条（小黄鸭、手机流畅档）首次启动自动写入并启用；`preset-mpv` 虽在库中但 `builtinEnabled=false`，**首次启动也会作为「停用条目」写入**（与上一轮 mpv 预置停用一致）；P1 候选（PotPlayer/VLC/Magpie）**不自动写入**，仅在预设库列表里供 admin 一键添加。
> **诚实说明**：上一轮 §3.2 硬编码的三条默认模板，本轮改为**从 `tool-presets.json` 的种子生成**（同三条、同字段、同默认启用位），不推翻、只是把「硬编码」升级为「预设驱动」。

### 3.4 随 exe 内嵌方式

沿用上一轮 `//go:embed` 模式，新增一个**独立 embed 声明**（不挤进 `main.go` 的 UI embed）：

```go
// server/tools_presets.go
//go:embed assets/tool-presets.json
var presetBytes []byte

func loadEmbeddedPresets() (PresetFile, error) {
    var pf PresetFile
    if err := json.Unmarshal(presetBytes, &pf); err != nil {
        return PresetFile{}, err
    }
    return pf, validatePresetFile(&pf) // 见 §3.6 校验
}
```

- 位置：`server/assets/tool-presets.json`（与 `server/assets/linNasPro.ico` 同目录，符合现有 assets 约定）。
- 产物仍是**单 exe**，零新增运行时依赖、零外部文件。

### 3.5 预设库 ↔ 用户态 `tools.json` 的关系（只读 → 可覆盖哪些字段）

| 维度 | 预设库 `tool-presets.json`（内嵌） | 用户态 `tools.json`（`linnaspro-data/`） |
|---|---|---|
| 可写性 | **只读**，不接 Web 写入，随版本升级 | 可写，admin CRUD |
| 内容 | 元数据模板 | 实际条目（`ToolEntry`） |
| 生命周期 | 随 exe 替换 | 用户数据，持久化、进备份 |
| 来源标记 | 无（模板） | `source=builtin`（由预设生成）或 `source=user`（admin 自建） |

**builtin 条目可覆盖字段（admin 可改）**：`name`、`description`、`icon`、`order`、`enabled`、`visibility`、`userUsable`、A 类文案（`guide`/`hotkeys`/`note`）。
**builtin 条目只读字段（敏感，代码层锁定，admin 改会被拒 `tool_builtin_locked`）**：`type`、`activation.mode`、`activation.urlTemplate`、`command.backend`、`command.binaryKey`、`command.argv`、`command.presets`（C·transcode 档位白名单）。
**若 admin 想自定义这些敏感字段** → 走「自建条目」（`source=user`），不受 builtin 锁；但同样受 §6 能力标签闸门与 schema 校验约束。

### 3.6 版本兼容与升级策略（预设更新不影响用户已改条目）

- `ToolEntry` 记录 `presetId` 与 `presetVersion`（生成时的预设版本）。
- 升级时**只替换内嵌预设文件**，`tools.json` 中已有条目**原样保留**，**绝不自动覆盖**用户对 `enabled`/展示字段的改动。
- 启动时比对：若内嵌预设 `presetVersion` > 条目记录的 `presetVersion`，仅打一条「预设可更新」标记（P2 可在 UI 展示差异），**不自动改条目、不自动改 enabled**。
- 预设内条目 `id` 一旦发布不改（票据/引用绑定）；新增预设用新 `id`。
- 校验（`validatePresetFile`，加载即失败则 panic 并给出明确错误）：
  1. `presets[].id` 唯一；`type ∈ {A,B,C}`；`type=C` 时 `activationTemplate.mode` 必须是 `transcode` 且 `backend` 隐式 `transcode-preset`（**预设不允许 exec**）。
  2. 任一预设的 `capabilities` **命中拦截标签**（`offline-file-process`/`new-runtime-dep`/`needs-elevation`/`writes-registry`）→ **加载失败**（预设库本身不得含危险工具）。
  3. B 类 `urlTemplate` 仅允许 `{streamUrl}`；A 类模板纯文案不含路径。
  4. C·transcode 档位字段在取值上限内（见 §5）。

---

## 4. 能力标签体系（A/B/C 之外的第二维度）

### 4.1 标签枚举（闭合集合，版本化）

```go
type Capability string
const (
    // —— 描述性标签（非拦截；用于 UI 提示、闸门分类、文案生成）——
    CapScreenCapture  Capability = "screen-capture"   // 抓屏后处理（A 类机理）
    CapNetworkStream  Capability = "network-stream"   // 网络流播放（B 类机理）
    CapReadOnly       Capability = "read-only"        // 只读（票据/指引，无写副作用）
    CapNeedsClientApp Capability = "needs-client-app" // 需客户端已安装播放器（温和提示，不拦）
    CapNeedsAdmin     Capability = "needs-admin"      // admin only（C·exec 双闸门语义）
    CapPaidLicense    Capability = "paid-license"     // 需用户自备付费授权（提示）

    // —— 拦截性标签（命中即框架层拒绝，永不进预设、不可启用）——
    CapOfflineFileProcess Capability = "offline-file-process" // 离线文件处理（非抓屏，违反 A 语义 / 需新依赖）
    CapNewRuntimeDep      Capability = "new-runtime-dep"      // 需新运行时依赖（破坏单 exe）
    CapNeedsElevation     Capability = "needs-elevation"      // 需操作系统提权（UAC）——对应产品 §8 红线
    CapWritesRegistry     Capability = "writes-registry"      // 需写系统注册表——对应产品 §8 红线
)

var blockingCapabilities = map[Capability]bool{
    CapOfflineFileProcess: true,
    CapNewRuntimeDep:      true,
    CapNeedsElevation:     true,
    CapWritesRegistry:     true,
}
```

> **对产品 8 标签的说明**：`screen-capture / network-stream / read-only / needs-client-app / needs-admin / paid-license / offline-file-process / new-runtime-dep` 为产品原列 8 个，**全部保留**；另按产品 §8「需 UAC 提权」「需写注册表」两条硬红线，**补 2 个拦截标签** `needs-elevation` / `writes-registry`，把「提权/写注册表」从口头规则变成**框架层可自动拦截**的标签。
> **反膨胀治理**：标签是**闭合枚举**（校验时不在枚举内 → `tool_invalid_capability`）；新增标签必须同步更新「枚举 + 闸门表 + 文档」三处，**不允许自由字符串**。

### 4.2 标签驱动闸门「二次判断」（把类别判断/红线拦截部分自动化）

在上一轮适用性闸门（角色 + clients + 本机判定）**之后**追加一道**标签闸门**：

```
for t in registry.tools where 基础可见性通过（上一轮闸门 §3.4）:
    // ① 拦截标签：框架层拒绝，任何端都不出现
    if hasAny(t.Capabilities, blockingCapabilities): continue
    // ② 类型-标签一致性：A 类必须含 screen-capture；B 类必须含 network-stream；
    //    C·exec 必须含 needs-admin；不一致则视为非法配置（创建/更新时已拒）
    if not tagsConsistentWithType(t): continue
    // ③ 其余描述性标签仅驱动 UI 提示，不参与过滤
    emit toPublicTool(t)
```

- **创建/更新时**（`POST /api/tools`、`POST /api/tools/update`）：若声明了拦截标签 → 直接 `400 tool_invalid_capability`（**不允许保存**）；若类型与标签不一致 → 拒绝。
- **预设库加载时**：命中拦截标签 → 加载失败（§3.6）。
- **闸门运行时**：命中拦截标签 → 跳过（双保险：即使数据被手工改文件塞进危险标签，运行时也过滤）。

### 4.3 服务端唯一文案来源：`PublicTool.notApplicableReason`

产品诉求：多端一致提示、服务端统一下发、前端不硬编码。做法：

- `PublicTool` 新增 `NotApplicableReason string`（`json:"notApplicableReason,omitempty"`）。
- `GET /api/tools/available` 响应**新增** `excluded []PublicTool` 数组：放「**因不适用当前端而被过滤、但需要向用户解释原因**」的条目（如 Android 端收到「小黄鸭对手机无效」）。**主 `tools[]` 数组语义不变**（仍只含适用条目），`excluded[]` 是纯增量。
- 原因文案由**服务端按能力标签 + clients + client 参数**统一生成（`CapabilityService.ReasonFor`），前端只渲染不硬编码：

| 场景 | 生成规则 | 文案（服务端唯一来源） |
|---|---|---|
| A 类 `server-local-pc` 被 Android 端请求 | type=A ∧ screen-capture ∧ client=android | 「仅捕获服务端本机屏幕，手机播放画面在手机上，此工具对手机无效」 |
| 工具 `paid-license` | 含 paid-license | 「需自备付费授权」 |
| 工具 `needs-client-app` 且当前端未装（仅提示，不拦） | 含 needs-client-app | 「需客户端已安装对应播放器」 |
| B 类仅 `any-pc` 被 Android 请求 | type=B ∧ client=android ∧ 不含 android | 「此播放器仅适用于 PC」 |
| 其余不适用 | 兜底 | 「当前端不适用」 |

> 这与上一轮「`note` 为唯一文案来源」一致：`note` 用于适用条目的激活文案，`notApplicableReason` 用于不适用条目的解释文案，**二者都由服务端下发，前端不写死承诺**。

### 4.4 标签 × 类型组合矩阵

| 能力标签 | A（桌面后处理） | B（外部播放器深链） | C·transcode（固定档位） | C·exec（受限命令） | 语义 |
|---|---|---|---|---|---|
| `screen-capture` | ✅ 必含 | — | — | — | A 类机理 |
| `network-stream` | — | ✅ 必含 | — | — | B 类机理 |
| `read-only` | ✅ | ✅ | ✅ | — | 只读、无写副作用 |
| `needs-client-app` | — | ✅（可选） | — | — | 需客户端装播放器 |
| `needs-admin` | — | — | — | ✅ 必含 | admin only（双闸门） |
| `paid-license` | ✅（小黄鸭） | ✅（nPlayer） | — | — | 需自备授权（UI 提示） |
| `offline-file-process` | ⛔ 拦截 | ⛔ 拦截 | ⛔ 拦截 | ⛔ 拦截 | 离线文件处理（违反 A 语义/需依赖） |
| `new-runtime-dep` | ⛔ 拦截 | ⛔ 拦截 | ⛔ 拦截 | ⛔ 拦截 | 需新运行时依赖（破坏单 exe） |
| `needs-elevation` | ⛔ 拦截 | ⛔ 拦截 | ⛔ 拦截 | ⛔ 拦截 | 需 UAC 提权 |
| `writes-registry` | ⛔ 拦截 | ⛔ 拦截 | ⛔ 拦截 | ⛔ 拦截 | 需写系统注册表 |

> 「必含」标签在创建/更新/加载时做一致性校验；「—」表示该类型不应带此标签（带了不拦，但不建议，UI 不展示）；「⛔ 拦截」表示命中即框架层拒绝。

---

## 5. 参数 schema 类型化（四种激活模式）

目标：**同类型新工具只填模板字段、不改前端**。做法：把四种激活模式的字段契约**声明化**，服务端据此校验 + 下发动态表单契约，Web 端据此**自动渲染 admin 表单**。

### 5.1 四种模式固定 schema

| 模式 | 归属 | 结构字段 | 校验规则 |
|---|---|---|---|
| **guide** | A | `guide[]`（步骤文案）、`hotkeys[]`、`popout`(bool)、`note` | 纯文案，**不含路径/exe**；单项 ≤ 512B、数组 ≤ 16 项；`guide` 非空；`note` 必填（诚实文案） |
| **deeplink** | B | `urlTemplate`、`note` | `urlTemplate` **仅允许整串 `{streamUrl}` 占位符**（或无占位符直接等于流地址前缀）；**禁止其他插值**、禁止 `; | & < > $ \` 换行 `..`、禁绝对路径；`note` 必填（凭据提示） |
| **transcode** | C·transcode | `presets[]`：`id/label/maxWidth/maxHeight/videoBps/audioBps/container/note` | **无占位符、无路径**；`maxWidth/maxHeight ≤ 3840`、`>0`；`videoBps ∈ [100_000, 20_000_000]`、`audioBps ∈ [16_000, 512_000]`；`container ∈ {"frag-mp4"}`（当前唯一支持）；`id` 稳定进缓存 key；`presets` 非空 |
| **server-command(exec)** | C·exec | `binaryKey`、`argv[]`、`timeoutMs` | `binaryKey ∈ 服务端 allowlist`（**绝不接收路径**）；`argv` 每项=字面量 或 白名单占位符 `{vpath}/{src}/{name}/{out}`；禁 shell 元字符 `; | & < > $ \` \n \r ( ) ' " \\`；禁 `..`、禁绝对/UNC 路径；`--` 后不接受用户值；单项 ≤ 512B、总 ≤ 4096B；**此模式不从预设一键放行** |

> 上一轮已定占位符语法（整串 `{name}`、白名单、未知即 `tool_invalid_placeholder`）与 C·exec 净化规则，本轮**完全沿用**，只是把「校验」升级为「**schema 声明 + 统一校验函数**」，让前端表单也能从同一份契约自动生成。

### 5.2 动态表单契约（`GET /api/tools/schema`）

服务端下发**表单 schema 描述**（只读元数据，不含任何密钥/路径），Web 端据此渲染 admin 配置表单：

```go
type FieldSchema struct {
    Key      string   `json:"key"`      // 对应 ToolActivation / ToolCommand 字段名
    Label    string   `json:"label"`    // UI 标签
    Kind     string   `json:"kind"`     // text|textarea|int|bool|string-array|enum|preset-list
    Required bool     `json:"required"`
    Min      *int     `json:"min,omitempty"`
    Max      *int     `json:"max,omitempty"`
    MaxLen   *int     `json:"maxLen,omitempty"`
    Pattern  string   `json:"pattern,omitempty"` // 如 B 类 urlTemplate 的占位符白名单正则
    Options  []string `json:"options,omitempty"` // enum 候选（如 container=frag-mp4）
    Help     string   `json:"help,omitempty"`    // 字段级帮助/红线提示
}

type ActivationSchema struct {
    Mode   ActivationMode `json:"mode"` // guide|deeplink|transcode|server-command
    Fields []FieldSchema  `json:"fields"`
}

// GET /api/tools/schema 响应
type ToolsSchemaResponse struct {
    Schemas      []ActivationSchema `json:"schemas"`
    Capabilities []CapabilityInfo   `json:"capabilities"` // {value,label,blocking,hint}
    RiskLevels   []string           `json:"riskLevels"`   // ["low","medium","high"]
    Placeholders map[string][]string `json:"placeholders"` // 各模式占位符白名单（B:{streamUrl} / exec:{vpath,src,name,out}）
}
```

Web 端 `kind → 组件` 映射（`toolsSchema.ts`，纯逻辑可测）：

| kind | 渲染组件 | 说明 |
|---|---|---|
| `text` | `<input type="text">` | 受 `maxLen`/`pattern` 约束 |
| `textarea` | `<textarea>` | guide 步骤、note 等长文案 |
| `int` | `<input type="number">` | 受 `min`/`max` 约束 |
| `bool` | `<switch>` | popout 等开关 |
| `string-array` | 标签列表输入 | guide/hotkeys/argv |
| `enum` | `<select>` | container/binaryKey 等 |
| `preset-list` | 结构化档位编辑器（TranscodePreset 重复项） | C·transcode 档位 |

> **效果**：以后新增一个 B 类播放器（如 nPlayer），只要它在预设库里是 `type=B`，admin 一键添加后，表单会**按 deeplink schema 自动渲染**，admin 只需微调 `name`/`note`——**Web 端一行代码不改**。C·exec 的 `binaryKey` 下拉来自服务端 allowlist，用户层**不可改底层白名单**（只能从下拉选，不能填路径）。

### 5.3 校验落点（服务端权威）

- **创建/更新**：`validateEntryBySchema(entry)` 用同一份 schema 校验字段（占位符、危险字符、档位上限、类型一致性、能力标签）。
- **预设加载**：`validatePresetFile` 用同一份 schema 校验每个预设模板。
- **前端**：仅做「镜像校验」提示（defense in depth），**不作为安全依据**；最终以服务端校验为准。

---

## 6. 能力边界与安全（框架层自动拒绝，不只靠 admin 自觉）

### 6.1 拒绝清单（看着能加、实则必须拒绝）

| 工具 / 做法 | 为什么拒绝 | 触发标签/规则 | 拦截落点 |
|---|---|---|---|
| 通用命令执行（任意 exe） | Web 触发服务端任意命令 = 后门 | 需 `server-command` 后端 + 全局开关 + admin 双闸门 | C·exec 默认关；不在预设；`binaryKey` 仅 allowlist |
| Real-ESRGAN / Video2X / waifu2x 离线 AI 超分 | 需 AI 模型/新运行时依赖；离线文件处理非抓屏 | `new-runtime-dep` + `offline-file-process` | 创建/预设加载/闸门三重拒绝 |
| aria2c 等通用下载器 | 通用命令 + 网络出网 + 写存储库 + 版权风险 | `new-runtime-dep`；且需 exec | 不进预设；C·exec 需 allowlist+双闸门 |
| 需 UAC 提权 / 管理员权限运行 | Web 触发提权进程 = 本地提权后门 | `needs-elevation` | 创建/加载/闸门三重拒绝 |
| 需写 Windows URL Protocol 注册表 | 写系统注册表、可能与 LinNAS 冲突 | `writes-registry` | 创建/加载/闸门三重拒绝 |
| 闭源商业授权工具的捆绑/分发 | 授权合规、破坏单 exe | 仅传只读链接、不捆绑（来源限定） | 预设只含元数据、无 exe |
| 关闭鉴权 / 票据写死进公开页 | 绕过 X-Token/Cookie 边界 | 沿用鉴权边界 | 公开页无工具入口；票据短时效只读 |

### 6.2 三条硬红线在代码层的强制

1. **预设库只读无 exe**：`tool-presets.json` 是 `//go:embed` 常量，**无任何 Web 写入路径**（不存在 POST 预设的端点）；结构里**根本没有 exe/路径字段**；加载时校验「不含拦截标签 + 不含 exec 后端」。
2. **C·exec 永不进预设**：`validatePresetFile` 强制 `type=C` 预设的 `mode` 只能是 `transcode`；任何 `binaryKey`/`argv`/`backend=exec` 出现在预设里 → **加载失败**。C·exec 只能由 admin 在设置页显式配置 + 全局开关（`allowServerCommands`）+ 双闸门。
3. **来源限定**：`source=builtin` 条目的敏感字段代码层锁定（§3.5），admin 改不动；`source=user` 自建条目也受同一套 schema + 能力标签闸门约束；**系统从不扫描磁盘、从不接受 Web 传入的可执行路径**（`binaryKey` 只能从 allowlist 下拉选）。

> **安全「被预设洗白」的防线**：预设库是**只读内嵌 + 加载即校验**的，项目方审定的预设天然满足安全基线；用户无法通过 Web 往预设库塞东西；即使有人手工改内嵌文件（需重编译 exe，等价于改代码），加载校验 + 运行时闸门仍会拦截危险标签。**「预设」不是绕过红线的捷径，而是把安全基线固化下来。**

---

## 7. 数据模型增量（在上一轮 ToolEntry 基础上）

### 7.1 Go struct diff

**`ToolEntry` 新增字段**（不改已有字段语义）：

```go
type ToolEntry struct {
    // ... 上一轮已有字段全部保留 ...
    Source        string       `json:"source"`                  // 新增： "builtin" | "user"
    PresetID      string       `json:"presetId,omitempty"`      // 新增： 来源预设 id（builtin 时）
    PresetVersion int          `json:"presetVersion,omitempty"` // 新增： 生成时预设版本（升级比对）
    Capabilities  []Capability `json:"capabilities,omitempty"`  // 新增： 能力标签（第二维度）
}
```

**`PublicTool` 新增字段**（脱敏视图，不含敏感字段）：

```go
type PublicTool struct {
    // ... 上一轮已有字段全部保留 ...
    Capabilities        []Capability `json:"capabilities,omitempty"`        // 新增： 能力标签（驱动 UI 提示）
    NotApplicableReason string       `json:"notApplicableReason,omitempty"` // 新增： 不适用原因（多端一致文案）
}
```

**新增类型**：`Capability`（枚举，§4.1）、`RiskLevel`（枚举）、`ToolPreset`/`PresetFile`（§3.2）、`FieldSchema`/`ActivationSchema`/`ToolsSchemaResponse`（§5.2）。

### 7.2 双文件关系

| 文件 | 位置 | 性质 | 说明 |
|---|---|---|---|
| `tool-presets.json` | `server/assets/`（内嵌） | 只读模板 | 随 exe，随版本升级 |
| `tools.json` | `linnaspro-data/`（数据目录） | 可写条目 | admin CRUD，进备份 |

`tools.json` 根结构沿用上一轮（`version`/`settings`/`tools[]`）；条目多出 `source`/`presetId`/`presetVersion`/`capabilities` 字段，**向后兼容**（旧文件缺这些字段 → 读时 `source` 默认 `user`、`capabilities` 空）。

### 7.3 revision / 票据是否受影响

- **不影响**：票据绑定 `toolID/vpath/revision/exp`，本轮字段增量不改票据结构。
- 条目任何变更（含 capabilities/presetId 变化）→ `revision++` → 该条目已发票据失效（沿用上一轮 Q-A6 机制）。
- 新增「从预设创建」= 新条目 `revision=1`，不影响其他条目票据。
- 预设库升级**不自动改条目** → 不触发 revision++、不撤销票据。

---

## 8. REST API 增量

沿用上一轮鉴权边界（写操作必须 `X-Token`；GET 可用 Cookie；`?token=` 仅只读流兼容；工具入口不进公开分享页）。新增端点**全部 `accessAdmin`**（预设/schema 属管理配置元数据，非敏感但只供 admin 配置 UI 使用）：

| 端点 | 方法 | 鉴权 | 请求 | 响应 | 说明 |
|---|---|---|---|---|---|
| `/api/tools/presets` | GET | admin | — | `{presetVersion, presets:[ToolPreset]}` | 只读预设库列表（内嵌） |
| `/api/tools/from-preset` | POST | admin | `{presetId}` | `{ok, tool:ToolEntry}` | 从预设一键生成条目；重复 id → `409 presetlib_already_added` |
| `/api/tools/schema` | GET | admin | — | `ToolsSchemaResponse` | 类型化 schema（动态表单契约）+ 能力标签目录 |

**对已有端点的增量修改**：

| 端点 | 增量 |
|---|---|
| `GET /api/tools/available` | 响应新增 `excluded: []PublicTool`（含 `notApplicableReason`）；主 `tools[]` 语义不变 |
| `POST /api/tools`（创建） | 接受 `source=user` + `capabilities`；校验拦截标签/类型一致性/schema；`builtin` 由 from-preset 生成不允许直接 POST 伪造 |
| `POST /api/tools/update` | 校验 builtin 敏感字段锁（改则 `tool_builtin_locked`）；capabilities 变更触发 revision++ |
| `POST /api/tools/toggle` | 启用前再做一次拦截标签校验（双保险） |

**新增错误码**：`presetlib_not_found`、`presetlib_already_added`、`presetlib_invalid`、`tool_invalid_capability`、`tool_builtin_locked`。（与上一轮 `tool_preset_not_found`（C·transcode 档位白名单）**命名分离、不冲突**。）

**路由三处同步**（沿用上一轮约定）：`routes.go`(apiRoutes 登记 3 条新路由，accessAdmin) + `api.go`(nonAdmin 名单，新路由均 admin 无需加) + 前端字面量路径；`route_test.go`/`api_contract_test.go` 交叉校验。

---

## 9. 关键流程时序图

### 9.1 从预设一键添加工具

```mermaid
sequenceDiagram
    autonumber
    participant A as 管理员
    participant UI as ToolsPresets.vue
    participant API as /api/tools/*
    participant REG as ToolRegistry
    participant PF as 内嵌 tool-presets.json
    participant AUD as 审计

    A->>UI: 打开"外置工具预设库"
    UI->>API: GET /api/tools/presets (X-Token, admin)
    API->>PF: 读取内嵌预设（只读）
    PF-->>API: [ToolPreset...]
    API-->>UI: {presetVersion, presets:[...]}
    UI-->>A: 展示预设卡片（风险等级/能力标签/默认启用）
    A->>UI: 点击"一键添加"(presetId=preset-potplayer)
    UI->>UI: 展示 defaultNote 确认对话框
    A->>UI: 确认
    UI->>API: POST /api/tools/from-preset {presetId} (X-Token)
    API->>REG: FromPreset(presetId)
    REG->>PF: 查预设是否存在
    alt 预设不存在
        REG-->>API: presetlib_not_found
        API-->>UI: 404 + code
    else id 已存在
        REG-->>API: presetlib_already_added
        API-->>UI: 409 + code（提示"已添加"）
    else 可创建
        REG->>REG: 用模板生成 ToolEntry(source=builtin, presetId, presetVersion, revision=1)
        REG->>REG: 校验能力标签/占位符/schema
        REG-->>API: 新 ToolEntry
        API->>AUD: 记 tool.fromPreset
        API-->>UI: {ok:true, tool}
        UI-->>A: 条目已加入（默认停用，待验证后启用）
    end
```

### 9.2 新工具（B 类 PotPlayer 为例）零代码接入全流程（五步）

```mermaid
sequenceDiagram
    autonumber
    participant A as 管理员
    participant UI as 设置页(预设库+动态表单)
    participant API as /api/tools/*
    participant CAP as 能力标签/闸门
    participant REG as ToolRegistry
    participant C as 客户端(PC/Android)
    participant ST as /api/stream

    Note over A,ST: ① 发现
    A->>UI: 浏览预设库，选 PotPlayer(B)
    Note over A,ST: ② 判断类别（自动）
    UI->>API: GET /api/tools/schema (admin)
    API-->>UI: 四种激活模式 schema + 能力标签目录
    UI->>CAP: 按标签判定：network-stream+read-only+needs-client-app，无拦截标签 → 可接入
    Note over A,ST: ③ 配置（套模板，零代码）
    A->>UI: 一键添加 → 动态表单按 deeplink schema 预填 urlTemplate={streamUrl}
    A->>UI: 微调名称/文案（不可改底层白名单/模式）
    UI->>API: POST /api/tools/from-preset 或 POST /api/tools/update
    API->>REG: 校验 schema：urlTemplate 仅含 {streamUrl}；能力标签合法
    REG-->>API: 保存，revision++
    Note over A,ST: ④ 验证
    A->>UI: 用测试视频点激活，核对票据 URL 可打开/Range/过期提示
    Note over A,ST: ⑤ 启用（热加载）
    A->>UI: 打开 enabled 开关
    UI->>API: POST /api/tools/toggle {id, enabled:true}
    API->>REG: enabled=true, revision++（旧票据失效）
    C->>API: GET /api/tools/available?client=pc (Cookie)
    API->>CAP: 适用性闸门 + 能力标签二次判断 + 脱敏
    CAP-->>API: [PublicTool: PotPlayer]
    API-->>C: {tools:[PotPlayer], excluded:[...]}
    C->>API: POST /api/tools/activate {id, vpath, client:pc}
    API-->>C: {kind:deeplink, url(ttok), expiresIn, launch}
    C->>ST: GET /api/stream?vpath=...&ttok=... (Range)
    ST-->>C: 206 流（只读票据）
```

### 9.3 能力标签驱动闸门二次判断 + notApplicableReason 生成

```mermaid
sequenceDiagram
    autonumber
    participant C as 客户端
    participant API as /api/tools/available
    participant REG as ToolRegistry
    participant CAP as CapabilityService
    participant G as 适用性闸门

    C->>API: GET /api/tools/available?client=android (Cookie)
    API->>REG: 取快照
    loop 每个已启用条目
        API->>G: clients 匹配 + 本机判定 + 角色
        alt 不适用当前端
            API->>CAP: ReasonFor(entry, client, isLocal)
            CAP-->>API: notApplicableReason（如"小黄鸭仅服务端本机屏幕，对手机无效"）
            API->>API: 放入 excluded[]
        else 适用
            API->>CAP: IsBlocking(caps)? 二次判断
            alt 命中拦截标签(offline-file-process/new-runtime-dep/needs-elevation/writes-registry)
                API->>API: 跳过（框架层拒绝，不出现在任何端）
            else 无拦截
                API->>API: toPublicTool 脱敏 → tools[]
            end
        end
    end
    API-->>C: {serverLocal, tools:[...], excluded:[{id,notApplicableReason}]}
```

---

## 10. 文件清单

> 约定：Go 单测与实现同目录 `*_test.go`；Web 纯逻辑补 `*.test.ts`；改 `web/` 走 `npm run build:embed` → `go build`；本轮不改版本号。

### 10.1 服务端（新增）

| 文件 | 职责 |
|---|---|
| `server/tools_presets.go` | `ToolPreset`/`PresetFile`/`RiskLevel` 结构；`//go:embed assets/tool-presets.json`；`loadEmbeddedPresets()`；`validatePresetFile()`（唯一 id、type 合法、**预设禁 exec**、**禁拦截标签**、占位符/schema 校验）。 |
| `server/tools_presets_test.go` | 内嵌加载往返；种子数量（2 启用+1 停用）；预设含 exec 后端被拒；预设含拦截标签被拒；id 唯一；schema 一致性。 |
| `server/tools_capabilities.go` | `Capability` 枚举；`blockingCapabilities`；`ValidateCapabilities()`；`tagsConsistentWithType()`；`CapabilityService.ReasonFor()`（notApplicableReason 生成）；闸门二次判断辅助。 |
| `server/tools_capabilities_test.go` | 拦截标签拒绝；标签×类型矩阵；`ReasonFor` 各分支文案；未知标签 `tool_invalid_capability`。 |
| `server/tools_schema.go` | `FieldSchema`/`ActivationSchema`/`ToolsSchemaResponse`；`buildActivationSchemas()`（四种模式表单契约，服务端权威）；`validateEntryBySchema()`（占位符白名单/危险字符/档位上限）。 |
| `server/tools_schema_test.go` | 四模式 schema 覆盖；B 类 `{streamUrl}` 单占位符；exec 占位符/元字符/`..`/`--`/长度拒绝；transcode 档位上限与 container 白名单。 |
| `server/tools_presets_api.go` | handlers：`handleToolsPresets`、`handleToolsFromPreset`、`handleToolsSchema`；错误码 `presetlib_*`/`tool_builtin_locked`；审计埋点 `tool.fromPreset`。 |
| `server/tools_presets_api_test.go` | from-preset 生成、重复 id `presetlib_already_added`、presets/schema 仅 admin、审计记录。 |
| `server/assets/tool-presets.json` | 内嵌只读预设库（§3.3：6 条，种子 3 + P1 候选 3）。 |

### 10.2 服务端（修改）

| 文件 | 改动 |
|---|---|
| `server/tools.go` | `ToolEntry` 加 `Source/PresetID/PresetVersion/Capabilities`；`PublicTool` 加 `Capabilities/NotApplicableReason`；`toPublicTool` 映射新字段；`FromPreset(presetId)`；首次启动种子改为**从预设 `builtinEnabled` 生成**（替代上一轮硬编码三条）；builtin 敏感字段锁校验。 |
| `server/tools_api.go` | `available` 响应加 `excluded[]`；`create/update` 接 `capabilities`+`source` 并调 schema/能力校验；`toggle` 启用前再校验拦截标签。 |
| `server/routes.go` | `apiRoutes` 登记 3 条新路由（`GET /api/tools/presets`、`POST /api/tools/from-preset`、`GET /api/tools/schema`，均 `accessAdmin`）。 |
| `server/api.go` | 若上一轮未落地：补 `nonAdminReadPaths`/`nonAdminWritePaths` 的 `available`/`activate` 项（沿用上一轮约定）；本轮新路由均 admin，无需加 nonAdmin。 |
| `server/security.go` | `auditActions` 加 `{"/api/tools/from-preset","外置工具"}` 等（若上一轮已加 `/api/tools` 前缀则自动覆盖）。 |
| `server/main.go` | 启动顺序：`loadEmbeddedPresets()` → `LoadTools(dataDir)` → 首次启动用预设种子生成默认条目。 |

### 10.3 Web（新增）

| 文件 | 职责 |
|---|---|
| `web/src/components/settings/ToolsPresets.vue` | 预设库浏览卡片（风险等级色/能力标签徽章/默认启用位）+ 一键添加按钮 + `defaultNote` 确认框 + 「已添加」态。 |
| `web/src/components/settings/ToolsDynamicForm.vue` | **schema 驱动动态表单**：按 `FieldSchema.kind` 渲染对应控件（§5.2 映射表）；用于创建/编辑条目。 |
| `web/src/lib/toolsSchema.ts` | 纯逻辑：schema → 表单字段映射；前端镜像校验；能力标签 → 文案/警示色/拦截提示。 |
| `web/src/lib/toolsSchema.test.ts` | 上者单测：kind 映射、拦截标签提示、builtin 锁字段禁用态、占位符校验镜像。 |
| `web/src/lib/toolsCapabilities.ts` (+`.test.ts`) | 能力标签展示助手（label/color/blocking hint）；`notApplicableReason` 渲染分支单测。 |

### 10.4 Web（修改）

| 文件 | 改动 |
|---|---|
| `web/src/api/modules/tools.ts` | 新增 `listPresets`/`fromPreset`/`getSchema`；类型补 `ToolPreset`/`Capability`/`FieldSchema`/`ToolsSchemaResponse`；`available` 类型加 `excluded`。 |
| `web/src/stores/tools.ts` | 新增 presets/schema 状态；`fromPreset` action；`excluded` 状态。 |
| `web/src/components/settings/ToolsSettings.vue` | 挂载 `ToolsPresets.vue`；条目创建/编辑改用 `ToolsDynamicForm.vue`；builtin 敏感字段置灰只读。 |
| `web/src/features/player/ExternalTools.vue` | 渲染 `excluded[].notApplicableReason`（多端一致提示，不硬编码文案）。 |

### 10.5 文档

| 文件 | 职责 |
|---|---|
| `docs/EXTERNAL_TOOLS_ECOSYSTEM_ARCHITECTURE.md` | 本文。 |
| `docs/DATA_BACKUP.md` | 备注 `tool-presets.json` 为内嵌资源（非用户数据、无需备份）；`tools.json` 已在上一轮纳入备份。 |
| `docs/CHANGELOG.md` / `PLAN.md` | 按发布约定补记录（本轮不改版本号）。 |
| `docs/class-diagram.mermaid` / `docs/sequence-diagram.mermaid` | 抽取的类图/时序图（见 §附录）。 |

---

## 11. 任务列表（本轮增量，有序 + 依赖）

> 顶层 5 个任务（E01–E05），按功能模块分组、每组 ≥3 文件、首任务含基础设施与自洽基线。**与上一轮 T01–T05 的关系**：本轮依赖上一轮 T01（模型+落盘+注册表）/T02（API+闸门+审计）的契约；**若上一轮未落地，E01 内置「自洽基线」把上一轮 T01 最小子集一并落地**，E02/E03 补 T02 子集。

| 任务ID | 标题 | 涉及文件 | 依赖 | 优先级 | 验收要点 |
|---|---|---|---|---|---|
| **E01** | 数据层增量 + 预设库 embed + 自洽基线 | `server/tools_presets.go`、`server/tools.go`(增量字段+种子)、`server/main.go`、`server/assets/tool-presets.json`、`server/tools_presets_test.go` | —（若上一轮未落地则自带 T01 最小子集） | **P0** | 内嵌预设加载往返；预设禁 exec/禁拦截标签加载即拒；`ToolEntry` 新增 source/presetId/presetVersion/capabilities；首次启动从预设种子生成（小黄鸭/流畅档启用、mpv 停用）；旧 `tools.json` 向后兼容。 |
| **E02** | 能力标签体系 + 闸门二次判断 + notApplicableReason | `server/tools_capabilities.go`、`server/tools_capabilities_test.go`、`server/tools.go`(闸门/ReasonFor 接线) | E01 | **P0** | 拦截标签创建/加载/闸门三重拒绝；标签×类型一致性校验；`ReasonFor` 各分支文案正确（Android 端得"小黄鸭对手机无效"）；未知标签 `tool_invalid_capability`。 |
| **E03** | 类型化 schema + REST API 增量 + 审计 | `server/tools_schema.go`、`server/tools_schema_test.go`、`server/tools_presets_api.go`、`server/tools_presets_api_test.go`、`server/routes.go`、`server/tools_api.go`、`server/security.go` | E01、E02 | **P0** | 四模式 schema 覆盖；`/api/tools/presets`、`/api/tools/from-preset`、`/api/tools/schema` 仅 admin；from-preset 生成条目、重复 id `presetlib_already_added`；`available` 返回 `excluded[]`；builtin 敏感字段锁 `tool_builtin_locked`；`route_test.go`/`api_contract_test.go` 通过。 |
| **E04** | Web：预设库浏览 + 一键添加 + schema 动态表单 | `web/src/components/settings/ToolsPresets.vue`、`web/src/components/settings/ToolsDynamicForm.vue`、`web/src/lib/toolsSchema.ts`(+`.test.ts`)、`web/src/lib/toolsCapabilities.ts`(+`.test.ts`)、`web/src/api/modules/tools.ts`、`web/src/stores/tools.ts`、`web/src/components/settings/ToolsSettings.vue`、`web/src/features/player/ExternalTools.vue` | E03 | **P0** | admin 可浏览预设库并一键添加；表单按 schema 自动渲染（新增同类型工具不改前端）；builtin 敏感字段只读；`excluded[].notApplicableReason` 正确展示；`npm run build:embed` + `go build` 通过。 |
| **E05** | 预设数据完善 + 升级策略 + 文档 + 端到端联调 | `server/assets/tool-presets.json`(P1 候选 PotPlayer/VLC/Magpie)、`server/tools_presets_e2e_test.go`、`docs/DATA_BACKUP.md`、`docs/CHANGELOG.md`/`PLAN.md` | E01、E03 | **P1** | 6 条预设（种子 3 + 候选 3）；预设升级不覆盖用户已改条目；端到端：从预设添加 PotPlayer(B) → 启用 → 客户端可用；文档更新；单 exe 构建产物不变。 |

### 11.1 任务依赖图

```mermaid
graph LR
    E01["E01 数据层增量<br/>预设库embed+模型字段+自洽基线"] --> E02["E02 能力标签+闸门二次判断"]
    E01 --> E03["E03 schema+REST API 增量+审计"]
    E02 --> E03
    E03 --> E04["E04 Web 预设库+一键添加+动态表单"]
    E01 --> E05["E05 预设数据+升级策略+文档+联调"]
    E03 --> E05
    classDef p0 fill:#e8f5e9,stroke:#2e7d32;
    classDef p1 fill:#e3f2fd,stroke:#1565c0;
    class E01,E02,E03,E04 p0;
    class E05 p1;
```

> 主线 E01→E02→E03→E04（P0）；E05 为 P1（数据/文档/联调），可与 E04 并行。若上一轮未落地，E01 已含上一轮 T01 最小子集，E03 含 T02 子集（闸门/票据/审计/CRUD 的最小闭环），保证本轮自洽交付。

---

## 12. 依赖包 / 单 exe / 共存

- **零新增运行时依赖**：服务端仅用 Go 标准库（`embed`/`encoding/json`/`os`/`sync`/`net`/`crypto/*`）；`tool-presets.json` 通过 `//go:embed` 随 exe 内嵌（与 `ui` embed 同机制）；Web 复用现有 Vue3+Pinia，无新 npm 包；Android 无改动。
- **单 exe 不变**：`server/assets/tool-presets.json` 内嵌 → 产物仍是单 exe + 内嵌 UI，无外部文件、无 CGO。
- **共存零触碰**：不新增端口 / 不改 mDNS / 不动发现魔数 / 不写注册表 / 不碰 LinNAS 数据目录（`linnas-data/`）/ 图标沿用 `linNasPro.ico`。`tools.json` 落 `linnaspro-data/`（沿用上一轮）。
- **不引入 AI 模型 / 新框架 / 新运行时**：`new-runtime-dep` 是拦截标签，框架层拒绝这类工具。

---

## 13. 风险与缓解

| # | 风险 | 缓解 |
|---|---|---|
| 1 | **设计态未落地导致「两张皮」**（上一轮是设计稿，本轮增量悬空） | §1.4 双轨自洽：E01 内置上一轮 T01 最小子集，E03 含 T02 子集；若上一轮已落地则本轮退化为纯增量，不返工。验收以「能否从零按 E01–E05 一次建成」为准。 |
| 2 | **预设与用户条目冲突**（预设升级覆盖用户已改条目） | 条目记录 `presetId`+`presetVersion`；升级只替换内嵌预设、**绝不自动改条目**；仅打「可更新」标记；builtin 敏感字段锁，用户展示字段改动保留。 |
| 3 | **能力标签膨胀**（标签越加越多、语义漂移） | 标签是**闭合枚举**，未知标签 `tool_invalid_capability`；新增标签必须同步「枚举+闸门表+文档」三处；拦截标签固定为小集合（4 个），描述性标签按需、可测。 |
| 4 | **表单 schema 过于复杂**（动态表单反成负担） | schema 只覆盖 4 种固定模式、字段集有限；`kind` 仅 7 种、映射表固定；Web 端 `toolsSchema.ts` 纯逻辑可测；宁可「少而稳」也不做通用 JSON-Schema 引擎。 |
| 5 | **安全后门被预设「洗白」**（有人借预设塞危险工具） | 预设库**只读内嵌 + 加载即校验**（禁 exec、禁拦截标签）；无 Web 写预设端点；运行时闸门二次过滤；手工改内嵌需重编译 exe（等价改代码）。 |
| 6 | **多端文案不一致**（前端硬编码承诺） | `notApplicableReason` 由服务端按标签+clients 统一生成，前端只渲染；与 `note` 唯一文案来源一致。 |
| 7 | **向后兼容**（旧 `tools.json` 缺新字段） | 读时 `source` 默认 `user`、`capabilities` 空；写时补齐；不破坏上一轮已落盘文件。 |

---

## 14. 待明确事项（给用户 / 后续）

1. **是否要做真正的「外部工具包 / manifest 分发」（L3）**：本轮明确不做（供应链风险）。若未来要做，需先定「manifest 签名 + 白名单 + 沙箱 + 审核流程」，作为 P2 独立评估。
2. **预设库更新节奏**：预设随 exe 版本升级；是否需要「预设库独立于 exe 更新」（如从官方源拉取预设）？当前为**内嵌只读**，若未来要独立更新需引入下载+校验，触碰「零依赖/供应链」红线，需谨慎评估。
3. **是否接受「验证过的第三方工具」进入官方预设**：当前预设由项目方审定（小黄鸭/流畅档/mpv + P1 候选 PotPlayer/VLC/Magpie）；是否开放社区贡献预设、由谁审核？
4. **Q3（承接上一轮）小黄鸭真实热键**：预设默认给了示例值（`Alt+Z`/`Ctrl+Alt+Shift+S`），需用户确认或自行登记（仅影响指引文案）。
5. **Q5（承接上一轮）是否默认开启「一键独立窗口」**：预设默认 `popout:true`。

---

## 附录：类图（Class Diagram）

```mermaid
classDiagram
    class ToolRegistry {
        +tools map
        +settings ToolsSettings
        +presets PresetFile
        +Load(dataDir)
        +Create(entry) error
        +Update(entry) error
        +Toggle(id, enabled) error
        +FromPreset(presetId) ToolEntry
        +Available(req) AvailableResult
        +toPublicTool(entry) PublicTool
    }
    class ToolEntry {
        +string id
        +string name
        +ToolType type
        +ClientScope[] clients
        +bool enabled
        +string source
        +string presetId
        +int presetVersion
        +Capability[] capabilities
        +string visibility
        +bool userUsable
        +ToolActivation activation
        +ToolCommand command
        +int revision
        +int64 updatedAt
    }
    class PublicTool {
        +string id
        +string name
        +ToolType type
        +ClientScope[] clients
        +Capability[] capabilities
        +ToolActivation activation
        +TranscodePreset[] transcode
        +LocalCaptureStatus localCapture
        +string notApplicableReason
    }
    class ToolPreset {
        +string id
        +int presetVersion
        +string name
        +ToolType type
        +ClientScope[] clients
        +ToolActivation activationTemplate
        +TranscodePreset[] transcodePresets
        +string defaultNote
        +RiskLevel riskLevel
        +string[] prerequisites
        +Capability[] capabilities
        +bool builtinEnabled
    }
    class PresetFile {
        +int presetVersion
        +string minAppVersion
        +ToolPreset[] presets
    }
    class ToolActivation {
        +ActivationMode mode
        +string[] guide
        +string[] hotkeys
        +bool popout
        +string urlTemplate
        +string note
    }
    class ToolCommand {
        +CommandBackend backend
        +TranscodePreset[] presets
        +string binaryKey
        +string[] argv
        +int timeoutMs
    }
    class TranscodePreset {
        +string id
        +string label
        +int maxWidth
        +int maxHeight
        +int videoBps
        +int audioBps
        +string container
        +string note
    }
    class ActivationSchema {
        +ActivationMode mode
        +FieldSchema[] fields
    }
    class FieldSchema {
        +string key
        +string label
        +string kind
        +bool required
        +int min
        +int max
        +int maxLen
        +string pattern
        +string[] options
        +string help
    }
    class CapabilityService {
        +Validate(caps, type) error
        +IsBlocking(cap) bool
        +TagsConsistentWithType(entry) bool
        +ReasonFor(entry, client, isLocal) string
    }
    ToolRegistry "1" *-- "many" ToolEntry
    ToolRegistry "1" o-- "1" PresetFile
    PresetFile "1" *-- "many" ToolPreset
    ToolEntry "1" *-- "1" ToolActivation
    ToolEntry "1" o-- "0..1" ToolCommand
    ToolCommand "1" *-- "many" TranscodePreset
    ToolPreset "1" *-- "1" ToolActivation
    ToolPreset "1" *-- "0..*" TranscodePreset
    ActivationSchema "1" *-- "many" FieldSchema
    ToolRegistry ..> PublicTool : toPublicTool()
    ToolRegistry ..> CapabilityService
```

---

> 本文为「外置工具生态」插件化演进架构与任务分解。工程师按 **E01→E04（P0）** 实现本轮目标，**E05（P1）** 补数据/文档/联调。若上一轮已落地则本轮为纯增量；若未落地则 E01/E03 自带自洽基线。实现中若与 `AGENTS.md` 或 CI 守卫测试冲突，以 `AGENTS.md` 与守卫测试为准并回告架构师。
