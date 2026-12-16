# LinNasPro「外置工具框架」系统架构设计 + 任务分解

> 状态：架构设计（供工程师实现） ｜ 架构师：高见远 ｜ 依据：[EXTERNAL_TOOLS_PRD.md](EXTERNAL_TOOLS_PRD.md)（增量 PRD）
> 关联：[ARCHITECTURE.md](ARCHITECTURE.md) · [COEXISTENCE.md](COEXISTENCE.md) · [AGENTS.md](../AGENTS.md)
> 本轮只做架构与任务分解，不含实现代码；本轮**不改版本号**。

---

## 1. 设计目标与原则

### 1.1 三个正交目标（对齐 PRD §1.3）

| 目标 | 架构落点 |
|---|---|
| **可扩展** | 工具以数据条目（tools.json）注册；管理 CRUD 写内存注册表 + 原子落盘，**即时生效、无需重编译**。新增工具只改配置不改代码。 |
| **端到端可用** | PC 本机播放页提供由框架驱动的小黄鸭入口：独立窗口（popout）+ 热键/指引。小黄鸭作为**内置默认条目**预置并启用，开箱可见。 |
| **手机端可达（P1，用户已确认）** | 复用服务端**现有 ffmpeg 转码管线**提供固定"流畅档位"（降码率/分辨率/封装），让手机解码更流畅；明确"更流畅 ≠ 补帧、非小黄鸭"。零新增依赖、保持单 exe。 |
| **安全可控** | 三类工具按执行位置隔离；只有 C 类的 `exec` 后端触碰服务端命令执行，且默认关 + admin + 白名单占位符 + 不经 shell；A/B 两类与 C 类的 `transcode-preset` 后端从架构上不进 exec 路径。 |

### 1.2 安全红线（最高优先级，逐条落实 PRD §4.4）

1. **来源限定**：不扫磁盘、不接受 Web 传入的可执行路径；条目只能由 admin 在设置页登记。内置小黄鸭条目**只含指引元数据，不含任何 exe 路径**。
2. **白名单 + 参数模板**：C 类目标只能是 allowlist 中的固定 binaryKey；参数逐项传递，占位符穷举白名单，未知占位符拒绝。
3. **鉴权分级**：管理 CRUD = admin only；普通用户仅用已启用且 `userUsable` 的条目；C 类需 admin **且** 全局开关；非 admin 响应脱敏，不含绝对路径/模板内部。
4. **"本机捕获 ≠ 服务端执行"**：A 类只登记 + 指引，服务端**不提供运行任意 exe 处理视频的 API**；视频流仍走标准 `/api/stream`，小黄鸭在系统层捕获屏幕像素，不接收任何视频数据。
5. **审计留痕**：管理操作走既有 `auditLog` 中间件；激活事件（P1）写独立 `tools-usage.log`，不含视频内容与完整深链。

### 1.3 指导原则

- **复用优先**：复用现有账号/角色/鉴权/审计/`Config.Resolve` 防穿越/Range 流/单 exe embed，零新运行时依赖。
- **服务端权威**：适用性闸门、本机判定、票据校验全在服务端；前端只做二次过滤（defense in depth），不作为安全依据。
- **诚实措辞**：服务端无法回读小黄鸭是否真的捕获，因此**任何入口文案都不得程序性断言"已插帧/已生效"**；一律"按指引操作 → 请确认画面已被捕获"。手机端转码预设也要诚实标注"降低解码负担、更流畅"，**不得宣称插帧 / 小黄鸭对手机生效**。
- **共存零触碰**：配置/日志落 `linnaspro-data/`；无新端口、无 mDNS 改动、不写注册表、防火墙规则名若涉及用 `LinNasPro`。
- **P1 三项已拍板**：手机端走服务端转码预设替代增强（Q1=启用）；B 类深链端到端实现（Q2=要）；C 类权限仅管理员 + 双闸门（Q4=已确定，与默认设计一致）。约束不变：**零新增运行时依赖、不引入 AI 模型/新框架、保持单 exe**。

---

## 2. 总体架构

### 2.1 组件与数据流（A/B/C 三类执行位置区分）

```mermaid
flowchart TB
    subgraph CLIENT_PC["PC 浏览器（可能在服务端本机，也可能远程）"]
        Player["播放器页 PlayerModal.vue<br/>外置工具入口 ExternalTools.vue"]
        Popout["独立窗口 PopoutPlayer.vue<br/>仅 video + Cookie 鉴权"]
        Duck["小黄鸭 / Lossless Scaling<br/>Windows 桌面后处理（系统层）"]
        PlayerApp["本机播放器 mpv/PotPlayer/VLC（P1）"]
    end

    subgraph CLIENT_ANDROID["Android 手机（同 WiFi）"]
        APlayer["PlayerActivity<br/>适用性闸门：不显示小黄鸭<br/>显示说明文案 + 转码预设入口(P1)"]
        APlayerApp["手机播放器 Intent（P1）<br/>已装检测 + 内置播放器降级"]
        ATrans["流畅档位播放<br/>更流畅≠补帧，非小黄鸭(P1)"]
    end

    subgraph SERVER["Windows 服务端（单 exe，net/http）"]
        API["/api/tools/*<br/>CRUD + available + activate"]
        Reg["ToolRegistry（内存 COW + RWMutex）<br/>tools.json 原子落盘"]
        Gate["适用性闸门<br/>角色 + clients + isServerLocalRequest"]
        Ticket["只读票据签发/校验<br/>HMAC + exp + revision 撤销"]
        Trans["服务端转码预设(P1)<br/>复用现有 ffmpeg + transcode/ 缓存<br/>降码率/分辨率/封装，非 AI 插帧"]
        Stream["/api/stream、/api/raw<br/>Range 流（现有）"]
        Audit["audit.log + tools-usage.log"]
    end

    Player -->|"GET available / POST activate"| API
    Player -->|"window.open popout"| Popout
    Popout -->|"标准视频流（Cookie）"| Stream
    API --> Reg
    API --> Gate
    API --> Ticket
    API --> Audit

    Player -.->|"① 展示指引/独立窗口；② 用户按热键"| Duck
    Duck -.->|"③ 系统层捕获该窗口像素并后处理<br/>（不经服务端、不接收视频流）"| Popout

    API -->|"B 类：短时效只读票据流 URL（P1 已确认）"| PlayerApp
    PlayerApp -->|"Range 拉取（票据校验）"| Stream

    APlayer -->|"GET available(client=android)"| API
    API -->|"C/transcode-preset：转码预设列表（P1）"| APlayer
    APlayer -->|"流畅档位流（复用 transcode/ 缓存）"| ATrans
    ATrans -->|"转码后 Range 流"| Stream
    APlayer -.->|"B 类深链：Intent + 已装检测 + 内置降级（P1）"| APlayerApp
    APlayerApp -->|"Range 拉取（票据校验）"| Stream

    classDef nolink fill:#fff4e5,stroke:#f5a524;
    class Duck nolink;
```

> **P1 边界裁决（已确认）**：手机端转码预设**复用现有 ffmpeg 能力**做降码率/分辨率/封装（如 4K→手机可流畅解码档位），**不是 AI 插帧、不引入任何模型/新框架/新运行时依赖、保持单 exe**。它是"解码更流畅"而非"补帧"，UI 文案不得宣称插帧或小黄鸭生效。

> **关键标注**：小黄鸭（A 类）与服务端之间**只有"配置/指引"这一种数据交换**；它不接收视频流文件、服务端不执行它。视频流从服务端直达浏览器解码，小黄鸭在 Windows 桌面层捕获窗口画面。

### 2.2 三类工具对照

| 类型 | 执行位置 | 服务端职责 | 客户端职责 | 范围 |
|---|---|---|---|---|
| **A 桌面后处理**（小黄鸭） | 服务端本机屏幕（系统层） | 登记 + 适用性闸门 + 指引文案 + 本机判定 | 展示入口、打开独立窗口、展示热键指引 | **P0（首个样例）** |
| **B 外部播放器深链** | 客户端设备 | 签发短时效只读票据 + 生成流 URL | 把 URL 交给本机播放器（PC 剪贴板/唤起指引；Android Intent + 降级） | **P1（已确认，端到端实现）** |
| **C·transcode-preset 子类**（手机端替代增强） | 服务端（复用现有 ffmpeg 转码管线） | 固定档位预设（降码率/分辨率/封装）+ 复用 `transcode/` 缓存 + 适用性闸门 | 手机显示"流畅档位"入口，播放转码流；**不宣称插帧** | **P1（已确认，Q1 启用）** |
| **C·exec 子类**（服务端命令，原 C 类） | 服务端 | 固定 binary + 白名单占位符 + 无 shell exec + 审计；**仅 admin + 全局开关双闸门** | 仅 admin 触发、查看结果 | P2（可选：只定义结构/校验，默认关，不实现执行） |

> 手机端转码预设归入 C 类框架，但走**固定的 `transcode-preset` 执行后端**（复用现有转码管线与缓存），不进入通用 `exec` 后端——因此它天然受"固定档位、无 shell、无任意路径"约束，安全性远高于 C·exec，可对普通用户开放（由条目 `userUsable`/`clients` 控制）。C·exec 子类保持 admin only（Q4 已确定）。

---

## 3. 数据结构与接口契约

### 3.1 工具条目数据模型（Go struct + JSON）

```go
// ---- 枚举 ----
type ToolType string
const (
    ToolDesktop   ToolType = "A" // 桌面后处理（抓屏后处理，靠热键）
    ToolDeepLink  ToolType = "B" // 外部播放器深链（执行在客户端）
    ToolServerCmd ToolType = "C" // 服务端受限命令（默认关，P2）
)

type ClientScope string
const (
    ScopeServerLocalPC ClientScope = "server-local-pc" // 仅服务端本机 PC
    ScopeAnyPC         ClientScope = "any-pc"          // 任意 PC 浏览器，不强求本机
    ScopeAndroid       ClientScope = "android"         // Android 客户端
    ScopeAll           ClientScope = "all"             // 全部端
)

type ActivationMode string
const (
    ActGuide       ActivationMode = "guide"        // A：仅指引，不执行
    ActDeepLink    ActivationMode = "deeplink"     // B：深链 + 只读票据
    ActServerCmd   ActivationMode = "server-command" // C·exec：受限执行（admin，P2）
    ActTranscode   ActivationMode = "transcode"    // C·transcode-preset：手机流畅档位（P1，复用现有转码管线）
)

// C 类执行后端：transcode-preset 复用现有 ffmpeg 转码管线（无 shell、固定档位、可对普通用户）；
// exec 为通用受限命令（默认关、仅 admin、P2）。
type CommandBackend string
const (
    BackendTranscodePreset CommandBackend = "transcode-preset" // P1 手机替代增强
    BackendExec            CommandBackend = "exec"             // P2 可选，默认关
)

type LocalCaptureStatus string
const (
    LocalSupported     LocalCaptureStatus = "supported"      // 判定为本机
    LocalUnknown       LocalCaptureStatus = "unknown"        // 判定不可靠 → 降级：仅指引
    LocalNotApplicable LocalCaptureStatus = "not-applicable" // 非本机/不适用
)

// ---- 子结构 ----
type ToolActivation struct {
    Mode        ActivationMode `json:"mode"`
    Guide       []string       `json:"guide,omitempty"`       // A：指引步骤文案（数组，逐条展示）
    Hotkeys     []string       `json:"hotkeys,omitempty"`     // A：热键展示（管理员登记）
    Popout      bool           `json:"popout,omitempty"`      // A：是否给"独立窗口"按钮
    URLTemplate string         `json:"urlTemplate,omitempty"` // B：含 {streamUrl} 占位符，不含票据本身
    Note        string         `json:"note,omitempty"`        // 风险/说明（如"对手机无效"）
}

// ---- C·transcode-preset（P1 手机替代增强）：固定转码档位 ----
// 只含服务端已支持的档位参数，不含可执行路径、不含任意参数；执行复用现有 transcode.go 管线。
type TranscodePreset struct {
    ID         string `json:"id"`         // 档位 id，如 "mobile-lite"（稳定，进缓存 key）
    Label      string `json:"label"`      // 展示名，如"流畅档（720p）"
    MaxWidth   int    `json:"maxWidth"`   // 缩放上限，如 1280
    MaxHeight  int    `json:"maxHeight"`  // 缩放上限，如 720
    VideoBps   int    `json:"videoBps"`   // 目标视频码率，如 1_500_000
    AudioBps   int    `json:"audioBps"`   // 目标音频码率，如 96_000
    Container  string `json:"container"`  // 输出封装：现仅 "frag-mp4"（与现有转码一致）
    Note       string `json:"note"`       // 诚实文案："降低解码负担、更流畅；不是插帧，画质略降"
}

type ToolCommand struct { // 仅 C 类
    Backend   CommandBackend   `json:"backend"`             // "transcode-preset"(P1) | "exec"(P2 默认关)
    // --- backend=transcode-preset 使用（P1）---
    Presets   []TranscodePreset `json:"presets,omitempty"`  // 固定档位白名单；空则拒绝
    // --- backend=exec 使用（P2，仅 admin + 全局开关）---
    BinaryKey string           `json:"binaryKey,omitempty"` // allowlist 固定键，绝不接收路径
    Argv      []string         `json:"argv,omitempty"`      // 字面量 + 白名单占位符
    TimeoutMs int              `json:"timeoutMs,omitempty"`
}

// ---- 完整条目（仅 admin 见全字段）----
type ToolEntry struct {
    ID          string         `json:"id"`
    Name        string         `json:"name"`
    Type        ToolType       `json:"type"`
    Clients     []ClientScope  `json:"clients"`
    Enabled     bool           `json:"enabled"`
    Icon        string         `json:"icon,omitempty"`
    Description string         `json:"description,omitempty"`
    Order       int            `json:"order,omitempty"`
    Visibility  string         `json:"visibility,omitempty"` // "all" | "admin"，P1 细化
    UserUsable  bool           `json:"userUsable"`           // 普通用户是否可用
    Activation  ToolActivation `json:"activation"`
    Command     *ToolCommand   `json:"command,omitempty"`
    Revision    int            `json:"revision"`   // 任何变更 +1，用于票据失效
    UpdatedAt   int64          `json:"updatedAt"`
}

// ---- 客户端脱敏视图（绝不含 BinaryKey/Argv/绝对路径）----
type PublicTool struct {
    ID           string             `json:"id"`
    Name         string             `json:"name"`
    Type         ToolType           `json:"type"`
    Clients      []ClientScope      `json:"clients"`
    Icon         string             `json:"icon,omitempty"`
    Description  string             `json:"description,omitempty"`
    Order        int                `json:"order,omitempty"`
    Activation   ToolActivation     `json:"activation"`          // 脱敏：只留 mode/urlTemplate/note/hotkeys/guide/popout
    Transcode    []TranscodePreset  `json:"transcode,omitempty"` // C·transcode-preset：档位 id/label/note（无敏感字段）
    LocalCapture LocalCaptureStatus `json:"localCapture"`
}
```

`activation` 在 `PublicTool` 中复用同一结构，服务端输出前按后端脱敏：只保留 `mode`、`urlTemplate`（B）、`note`/`hotkeys`/`guide`/`popout`（A）；`command`（含 `binaryKey`/`argv`/`backend`）**永不出现在 PublicTool**。C·transcode-preset 只把 `presets` 的档位展示字段（id/label/note，无路径）映射到 `PublicTool.Transcode`；C·exec 的档位对非 admin 完全不可见。

### 3.2 配置落盘方案（Q-A1 结论）

- **独立文件** `linnaspro-data/tools.json`，与 `config.json` 解耦（config.json 含密码/令牌、低频改；工具条目高频 CRUD、含独立开关）。与 `organize.json`/`playback.json` 的"按领域独立 JSON"约定一致。
- 原子写：`tmp + fsync + rename`，权限 `0600`（复用 `SaveConfig` 的模式）。
- **热加载**：启动加载一次到内存 `ToolRegistry`；admin 写操作成功后原子替换内存快照并落盘。`GET /api/tools/available` 只读内存 → **新增/启停即时生效，无需重启**。手工改文件需重启（可接受）。
- 并发：`sync.RWMutex`，写时 copy-on-write 整份替换，读时取快照。
- 纳入备份：`tools.json` 属应用状态，P1 同步到 `DATA_BACKUP.md` / `scripts/backup-data.ps1`（无需改解析路径，已在 `linnaspro-data/` 内）。

`tools.json` 形状：

```json
{
  "version": 1,
  "settings": {
    "allowServerCommands": false,
    "ticketTtlSeconds": 60,
    "mobileTranscodeEnabled": true,
    "mobileDefaultPreset": "mobile-lite"
  },
  "tools": [
    {
      "id": "duckling-ls",
      "name": "小黄鸭 · Lossless Scaling",
      "type": "A",
      "clients": ["server-local-pc"],
      "enabled": true,
      "icon": "sparkles",
      "description": "本机桌面后处理：缩放与插帧，仅对服务端本机画面生效",
      "order": 10,
      "visibility": "all",
      "userUsable": true,
      "activation": {
        "mode": "guide",
        "popout": true,
        "hotkeys": ["Alt+Z", "Ctrl+Alt+Shift+S"],
        "guide": [
          "点击下方『独立窗口』打开仅含视频的窗口",
          "切到小黄鸭，对该窗口按热键开启缩放/帧生成",
          "回到视频窗口确认画面已被捕获（本工具不解码视频）"
        ],
        "note": "仅捕获服务端本机屏幕；手机播放画面在手机上，本工具对手机无效。"
      },
      "revision": 1,
      "updatedAt": 1765689600
    },
    {
      "id": "mobile-smooth",
      "name": "手机流畅播放",
      "type": "C",
      "clients": ["android"],
      "enabled": true,
      "icon": "phone",
      "description": "降低码率/分辨率，让手机解码更流畅（非插帧）",
      "order": 20,
      "visibility": "all",
      "userUsable": true,
      "activation": { "mode": "transcode" },
      "command": {
        "backend": "transcode-preset",
        "presets": [
          { "id": "mobile-lite", "label": "流畅档 (720p)", "maxWidth": 1280, "maxHeight": 720, "videoBps": 1500000, "audioBps": 96000, "container": "frag-mp4", "note": "降低解码负担、更流畅；不是插帧，画质略降。" },
          { "id": "mobile-data", "label": "省流档 (480p)", "maxWidth": 854, "maxHeight": 480, "videoBps": 800000, "audioBps": 64000, "container": "frag-mp4", "note": "更低码率，适合弱网；不是插帧。" }
        ]
      },
      "revision": 1,
      "updatedAt": 1765689600
    },
    {
      "id": "mpv-deeplink",
      "name": "用 mpv 打开",
      "type": "B",
      "clients": ["any-pc", "android"],
      "enabled": false,
      "icon": "play",
      "description": "把视频流交给本机播放器打开（短时效只读链接）",
      "order": 30,
      "visibility": "all",
      "userUsable": true,
      "activation": {
        "mode": "deeplink",
        "urlTemplate": "{streamUrl}",
        "note": "链接 60 秒有效，含只读凭据；请勿转发。"
      },
      "revision": 1,
      "updatedAt": 1765689600
    }
  ]
}
```

> 首次启动若 `tools.json` 不存在，写入上面三条模板：**小黄鸭（A，默认启用）** 保证 P0 样例开箱可见；**手机流畅播放（C/transcode-preset，默认启用，P1）** 让手机端有替代增强；**mpv 深链（B，默认停用，P1）** 供 admin 按需启用。三者都**不含 exe 路径**，不违反"来源限定"（内置模板 ≠ 扫磁盘 ≠ 登记可执行路径）。

### 3.3 REST API 设计

沿用现有鉴权边界（ARCHITECTURE.md §3.2）：写操作必须 `X-Token`；GET/HEAD 可用 `X-Token` 或 HttpOnly Cookie `linnas_media`；`?token=` 仅外部播放器只读流兼容。工具入口**不出现在**公开分享页 `/s/{id}`（available/activate 均为 accessUser，分享访客无登录会话 → 401；分享页组件亦不引入工具入口）。

所有客户端调用路径用**字面量**（`api_contract_test.go` 要求字符串字面量与服务端路由一致；不用 `${id}` 路径参数，沿用 `?id=` 风格）。

| 端点 | 方法 | 鉴权 | 请求 | 响应 | 说明 |
|---|---|---|---|---|---|
| `/api/tools` | GET | admin | — | `{tools:[ToolEntry], settings:ToolsSettings}` | 管理：含全字段（仅 admin 见绝对路径/模板） |
| `/api/tools` | POST | admin | `ToolEntry`（不含 id） | `{ok:true, tool:ToolEntry}` | 新增，校验类型/占位符/来源 |
| `/api/tools/update` | POST | admin | `{id, ...ToolEntry}` | `{ok:true, tool:ToolEntry}` | 编辑，revision++，撤销该条目票据 |
| `/api/tools/delete` | POST | admin | `{id}` | `{ok:true}` | 删除，撤销该条目票据 |
| `/api/tools/toggle` | POST | admin | `{id, enabled}` | `{ok:true, enabled}` | 启停，revision++，禁用即撤销票据 |
| `/api/tools/settings` | POST | admin | `{allowServerCommands?, ticketTtlSeconds?}` | `{ok:true, settings}` | 全局开关（C 类默认关） |
| `/api/tools/available` | GET | 任意登录角色 | `?client=pc\|android` | `{serverLocal:bool, tools:[PublicTool]}` | 客户端主查询：服务端按角色 + clients + 本机判定过滤并脱敏 |
| `/api/tools/activate` | POST | 登录（C·exec 需 admin；C·transcode / B 任意登录） | `{id, vpath, client, presetId?}` | 激活载荷（见下） | A：指引+popout；B：票据流 URL；C·transcode：转码流 URL；C·exec：受限执行结果 |
| `/api/stream?ttok=…` | GET | 只读票据 | Range 头 | 206 流 | **P1**：B 类票据只读放行，绑定 vpath/toolID/exp |
| `/api/stream?tool=<id>&preset=<presetId>&vpath=…` | GET | 登录（Cookie/X-Token） | Range 头 | 206 转码流 | **P1**：C·transcode-preset 流畅档位流；服务端校验条目启用/preset 在白名单/适用端，复用现有转码管线与 `transcode/` 缓存 |

`activate` 响应（按类型/后端）：

- A 类：`{ "kind": "guide", "tool": PublicTool, "popoutUrl": "#/popout?vpath=...", "localCapture": "supported" }` —— **无**任何命令/路径。
- B 类（P1）：`{ "kind": "deeplink", "url": "http(s)://host/api/stream?vpath=...&ttok=...", "expiresIn": 60, "launch": { "android": {"package":"is.xyz.mpv", "intentAction":"android.intent.action.VIEW"}, "pc": {"hint":"复制以下链接到 mpv / PotPlayer / VLC → 打开网络流"} } }`。
- C·transcode-preset（P1）：`{ "kind": "transcode", "url": "#/player?vpath=...&tool=mobile-smooth&preset=mobile-lite", "presets": [{"id","label","note"}], "defaultPreset": "mobile-lite" }` —— 客户端用该 URL 走**现有播放器 + 转码流**，文案"更流畅（非插帧）"。
- C·exec（P2，默认关，admin only）：`{ "kind": "command", "status": "queued|done", "resultRef": "..." }`。

错误码（沿用 `writeErr` / `{error, code}`）：`tool_not_found` / `tool_disabled` / `tool_not_applicable` / `tool_invalid_type` / `tool_invalid_placeholder` / `tool_command_disabled` / `tool_forbidden` / `tool_ticket_invalid` / `tool_ticket_expired` / `tool_ticket_revoked` / `tool_preset_not_found`（C·transcode 指定了白名单外档位）。

### 3.4 适用性闸门（服务端权威）

`GET /api/tools/available?client=…` 的过滤算法（服务端执行，前端仅二次过滤）：

```
for t in registry.tools where t.Enabled and (isAdmin or t.UserUsable) and (isAdmin or t.Visibility!="admin"):
    if t.Type == "C" and t.Command.Backend == "exec" and not (isAdmin and settings.AllowServerCommands): continue
    // C·transcode-preset 不经过 AllowServerCommands 开关（它不是通用 exec）：
    // 受条目 Enabled + settings.MobileTranscodeEnabled + clients 约束，普通用户可用（P1 已确认）
    if t.Type == "C" and t.Command.Backend == "transcode-preset" and not settings.MobileTranscodeEnabled: continue
    scopeOK =
        "all" in t.Clients
        or (client=="android" and "android" in t.Clients)
        or (client=="pc" and "any-pc" in t.Clients)
        or (client=="pc" and "server-local-pc" in t.Clients and isServerLocalRequest(r))
    if not scopeOK: continue
    p = toPublicTool(t)   // 脱敏：C·exec 完全不映射；C·transcode 只映射 presets 的展示字段
    p.LocalCapture =
        t.Type=="A" ? (isServerLocalRequest(r) ? "supported" : "unknown")   // 非本机 A 类一般已被 scopeOK 排除
                    : "not-applicable"
    emit p
```

> 手机端效果预期与限制（必须诚实写进 UI 文案，见 §3.2 的 `note`）：转码预设只是**降低码率/分辨率/封装以减轻手机解码负担**（如高码率 4K→720p/480p 手机可流畅解码档位），带来"解码更流畅、更少卡顿发热"；**帧率不变、不是补帧、不是 AI 插帧、不是小黄鸭生效**。已有 `transcode/` 缓存命中时二次播放几乎无额外等待；首次转码有 CPU 与起播延迟，画质相对原片略降。

`isServerLocalRequest(r)`：
- 取 `net.SplitHostPort(r.RemoteAddr)` 的 host → `net.ParseIP`；
- `ip.IsLoopback()`（127.0.0.1 / ::1）→ true；
- 或等于服务端启动时枚举的本机非 loopback IP 集合（`net.InterfaceAddrs`）→ true（用户用本机 LAN IP 访问）；
- **不信任 XFF**（除非 host 本身 loopback，与 `clientIP` 一致），防伪造；
- 解析失败 / Tailscale 远程地址 → false。
- 前端收到 `localCapture=="unknown"` → 只显示指引，文案用"请确认画面是否已被捕获"，**不声称已生效**。

### 3.5 短时效只读票据（Q-A6 机制）

```
ticket payload = {tid: toolID, vp: vpath, exp: now+TTL, nonce: random, rev: entry.Revision}
token = base64url(payload) + "." + base64url(HMAC_SHA256(serverSecret, payload))
```

- 校验：验签 → `exp > now` → 查 `toolID` 当前存在且 `Enabled` 且 `Revision == payload.rev` → vpath 经 `Config.Resolve` 合法。任一失败拒绝（`tool_ticket_*`）。
- 撤销：delete/update/toggle/settings 改条目 → 该条目 `Revision++`；内存票据表按 toolID 清除未过期项 → **已发深链立即失效**。TTL 默认 60s，可由 `settings.ticketTtlSeconds` 调整。`nonce` 一次性（可选单次消费）。
- 票据值写入 URL，但 `safeAuditQuery` 需把 `ttok` 加入脱敏 key 列表，防进日志。

B 类深链端到端细节（Q2 已确认，Q-A3 结论不变）：

- **协议**：B 类只使用 `http(s)` 流 URL + 短时效只读票据 `ttok`；**不引入 `linnaspro://`、不写 Windows URL Protocol 注册表、不与 LinNAS 冲突**（沿用 Q-A3）。
- **签发**：`POST /api/tools/activate`（B 类）→ 生成 `{url, expiresIn, launch}`；`url` 指向 `/api/stream?vpath=…&ttok=…`，票据绑定 toolID/vpath/Revision/exp。
- **PC 唤起**：返回 `launch.pc.hint`——在播放页提供"复制链接"按钮 + 指引文案（如"粘贴到 mpv/PotPlayer/VLC 的『打开网络流』"）；可选调用浏览器通用 `http(s)` 关联打开。**不自动写注册表、不执行本机播放器**。
- **Android 唤起**：`launch.android` 给出目标 package 与 intent action；客户端按 §5.5 做"已安装检测 → 有则 `Intent.ACTION_VIEW`+`Uri.parse(url)` 拉起；无则降级到内置 ExoPlayer 并 toast 提示"。**票据 URL 不含 X-Token**（外部播放器带不了自定义头），正是 `?ttok=` 只读兼容路径的用途。
- **有效期/撤销**：票据默认 60s（可配）；过期 → 播放器再拉流得到 `403 tool_ticket_expired`，UI 提示"链接已过期，请回到应用重新生成"。条目被删除/停用/编辑（revision 变化）或全局设置变更 → 该 toolID 票据立即失效（`tool_ticket_revoked`），即使未到 exp。票据**只读**（仅 GET/HEAD 流端点接受）、**单 vpath 绑定**（改 vpath 验签失败）、**不可用于任何写接口**。
- **凭据风险提示**：`note` 明示"链接含只读凭据、请勿转发"；`ttok` 不进审计日志、不进浏览器历史（外部播放器场景无法避免 URL 出现，故缩短 TTL 并绑定撤销）。

---

## 4. 关键流程时序图

### 4.1 PC 本机 + 小黄鸭联动（P0 首个样例）

```mermaid
sequenceDiagram
    autonumber
    participant U as 用户(服务端本机PC)
    participant PM as PlayerModal.vue
    participant ET as ExternalTools.vue
    participant API as /api/tools/*
    participant REG as ToolRegistry
    participant PO as PopoutPlayer.vue
    participant ST as /api/stream
    participant DUCK as 小黄鸭(系统层)

    U->>PM: 打开视频播放
    PM->>ET: 挂载外置工具入口
    ET->>API: GET /api/tools/available?client=pc (Cookie)
    API->>REG: 读快照 + 适用性闸门 + isServerLocalRequest
    REG-->>API: [小黄鸭 A 类, localCapture=supported]
    API-->>ET: {serverLocal:true, tools:[...]} 脱敏
    ET-->>PM: 显示"用小黄鸭增强"入口(本机)
    U->>ET: 点击入口
    ET->>API: POST /api/tools/activate {id, vpath, client:pc} (X-Token)
    API->>REG: 校验 enabled/clients/userUsable/revision
    API-->>ET: {kind:guide, popoutUrl, guide[], hotkeys[]} 无命令/路径
    ET->>PO: window.open("#/popout?vpath=...")
    PO->>ST: GET /api/stream?vpath=... (Cookie, Range)
    ST-->>PO: 206 视频流 → 浏览器解码显示
    ET-->>U: 展示热键 + 指引("请确认画面已被捕获")
    U->>DUCK: 切到独立窗口按热键
    DUCK-->>PO: 系统层捕获该窗口像素 → 缩放/插帧重显
    Note over API,DUCK: 服务端全程未执行任何 exe，未向小黄鸭传视频文件
```

### 4.2 B 类深链播放（P1，已确认）

```mermaid
sequenceDiagram
    autonumber
    participant U as 用户(PC/Android)
    participant UI as 播放器外置工具入口
    participant API as /api/tools/activate
    participant TKT as 票据模块
    participant REG as ToolRegistry
    participant PL as 客户端播放器
    participant ST as /api/stream

    U->>UI: 点击 B 类工具(如 mpv/PotPlayer/VLC)
    UI->>API: POST {id, vpath, client} (X-Token)
    API->>REG: 校验条目/适用性/userUsable/enabled
    API->>TKT: 签发票据{tid,vp,exp,rev,nonce}+HMAC
    TKT-->>API: ttok (TTL 60s, 绑定 vpath/toolID)
    API-->>UI: {kind:deeplink, url, expiresIn, launch{pc,android}}
    alt PC
        UI->>U: 显示"复制链接"按钮 + 唤起指引(粘贴到播放器打开网络流)
        U->>PL: 手动粘贴 http(s) URL 到 mpv/PotPlayer/VLC
    else Android
        UI->>UI: queryIntentActivities 已安装检测
        alt 已安装目标播放器
            UI->>PL: Intent.ACTION_VIEW + Uri(url) 拉起播放器
        else 未安装
            UI->>U: toast 提示 + 降级内置 ExoPlayer 播放
        end
    end
    PL->>ST: GET /api/stream?vpath=...&ttok=... (Range, 无 X-Token)
    ST->>TKT: 验签+exp+vpath匹配+条目enabled+revision匹配
    alt 票据无效/过期/被撤销
        TKT-->>ST: 拒绝(tool_ticket_*)
        ST-->>PL: 403 + code → UI 提示"链接已失效，请回应用重新生成"
    else 有效
        TKT-->>ST: 有效(只读, 单 vpath)
        ST-->>PL: 206 流 → 客户端播放器解码(Range 可拖动)
    end
    Note over ST: 服务端不执行播放器、不写注册表；执行在客户端设备
```

### 4.2b C·transcode-preset 手机流畅档位（P1，已确认 Q1）

```mermaid
sequenceDiagram
    autonumber
    participant U as 用户(Android)
    participant PA as PlayerActivity
    participant API as /api/tools/*
    participant REG as ToolRegistry
    participant TR as 现有转码管线(transcode.go)
    participant CS as transcode/ 缓存
    participant ST as /api/stream

    U->>PA: 打开视频，点"流畅播放"
    PA->>API: GET /api/tools/available?client=android (Cookie)
    API->>REG: 适用性闸门(C·transcode-preset + MobileTranscodeEnabled + android)
    API-->>PA: {tool: mobile-smooth, transcode:[{id:mobile-lite,...}], note:"更流畅≠插帧"}
    U->>PA: 选档位 mobile-lite
    PA->>API: POST /api/tools/activate {id,vpath,client:android,presetId:mobile-lite}
    API->>REG: 校验条目启用 + presetId 在白名单 + client 适用
    API-->>PA: {kind:transcode, url:...tool=mobile-smooth&preset=mobile-lite}
    PA->>ST: GET /api/stream?tool=mobile-smooth&preset=mobile-lite&vpath=... (Range, Cookie)
    ST->>TR: 校验档位参数 → 调用现有 ffmpeg 转码(降码率/分辨率/frag-mp4)
    TR->>CS: 查缓存 key=sha1(abs|mtime|size|presetId|v2)
    alt 缓存命中
        CS-->>TR: 复用已转码分片
    else 未命中
        TR->>TR: 边转边发(单飞),写入 transcode/
    end
    TR-->>ST: 转码后 206 流
    ST-->>PA: 206 → ExoPlayer 解码(更流畅, 非插帧)
    Note over TR,ST: 不引入 AI/新框架/新依赖；帧率不变；UI 文案不宣称插帧或小黄鸭生效
```

### 4.3 安全校验（所有工具激活的通用闸门）

```mermaid
sequenceDiagram
    autonumber
    participant C as 客户端
    participant M as withToken→auditLog→recordDevice→logRequests
    participant H as activate handler
    participant R as ToolRegistry
    participant G as 适用性/本机闸门
    participant S as 安全校验(占位符/票据)
    participant A as 审计

    C->>M: POST /api/tools/activate (X-Token)
    M->>M: 鉴权：写操作必须有 X-Token
    M->>H: 进入 handler
    H->>R: 按 id 取条目
    alt 不存在 / 未启用 / 角色不足 / userUsable=false
        R-->>H: 拒绝
        H-->>C: 403/404 + code(tool_disabled|tool_forbidden)
    else 通过
        H->>G: clients + 本机判定 + C 类 admin&开关
        alt 不适用
            G-->>H: not_applicable
            H-->>C: 403 code(tool_not_applicable)
        else 适用
            H->>S: 按 Type + Command.Backend 分派
            Note over S: A: 仅指引，无 exec<br/>B: 签票据(只读/单vpath/60s)<br/>C·transcode: 档位白名单+现有转码管线<br/>C·exec: 固定binary+白名单占位符+无shell(admin+开关)
            alt 占位符/档位非法 或 C·exec 开关关
                S-->>H: 拒绝(code=tool_invalid_placeholder|tool_preset_not_found|tool_command_disabled)
                H-->>C: 400/403
            else 合法
                S-->>H: 指引/票据/受限执行载荷
                H->>A: 记审计(管理必记；激活 P1 记 tools-usage.log)
                H-->>C: 200 载荷（脱敏，无绝对路径/视频内容）
            end
        end
    end
```

---

## 5. 文件清单及相对路径

> 约定：Go 单测与实现同目录 `*_test.go`；Web 纯逻辑补 `*.test.ts`；改 `web/` 走 `npm run build:embed` → `go build`；本轮不改版本号。

### 5.1 服务端（新增）

| 文件 | 职责 |
|---|---|
| `server/tools.go` | 枚举与 struct 定义（含 `TranscodePreset`/`CommandBackend`）；`ToolRegistry`（RWMutex + COW）；`LoadTools`/`SaveTools`（原子写 0600）；三条默认模板（小黄鸭 A / 手机流畅 C·transcode / mpv 深链 B）；CRUD 核心；`toPublicTool` 脱敏（C·exec 不映射、C·transcode 仅映射档位展示字段）；`isServerLocalRequest`；`validatePlaceholders`（C·exec）；票据签发/校验/撤销；allowlist binaryKey 校验（C·exec，P2 仅定义不执行）。 |
| `server/tools_api.go` | HTTP handlers：`handleToolsList/Create/Update/Delete/Toggle/Settings/Available/Activate`；按 `Type`/`Command.Backend` 类型分派（guide / deeplink / transcode / exec）；错误码（含 `tool_preset_not_found`）；审计埋点。 |
| `server/tools_transcode.go` | **P1（Q1）**：C·transcode-preset 支持——`resolvePreset(toolID, presetID)` 白名单校验；把档位参数（maxWidth/maxHeight/videoBps/audioBps/container）映射到现有 `transcode.go` 的转码参数；扩展缓存 key 注入 `presetId`（`transcode/` 下复用同一淘汰机制）；`/api/stream?tool=&preset=` 的转码流处理（校验条目启用/适用端/preset 白名单，再走现有转码管线）。**只调用现有 ffmpeg 能力与缓存，不引入新依赖/模型/框架**。 |
| `server/tools_test.go` | 同目录单测：load/save 往返 + 三条默认模板；CRUD + revision；脱敏（非 admin 无 BinaryKey/Argv/绝对路径、C·exec 不映射）；`isServerLocalRequest`（loopback/LAN/远程/XFF 伪造）；适用性矩阵（含手机端 C·transcode 可见、C·exec 仅 admin、B 深链适用端）；占位符注入拒绝（`;\|&$`、换行、`--`、`..`、绝对路径、未知占位符）；票据签发/过期/撤销/vpath 绑定/只读；档位白名单 `resolvePreset`（白名单外档位拒绝）。 |

### 5.2 服务端（修改）

| 文件 | 改动 |
|---|---|
| `server/main.go` | 启动时 `LoadTools(dataDir)` 注入 `Server`；tools.json 不存在则写默认模板。 |
| `server/api.go` | `Server` 增加 `tools *ToolRegistry` 字段与初始化；`clientIP` 复用（不改语义）；`nonAdminReadPaths` 加 `GET /api/tools/available`，`nonAdminWritePaths` 加 `POST /api/tools/activate`（否则 `route_test.go` 交叉校验失败）。 |
| `server/routes.go` | 在 `apiRoutes` 登记全部新路由与 access 级别：管理类 `accessAdmin`；available/activate `accessUser`。 |
| `server/security.go` | `auditActions` 加 `{"/api/tools","外置工具"}`（写操作自动审计）；`safeAuditQuery` 脱敏 key 列表加 `ttok`。 |
| `server/transcode.go`（现有，最小改动） | P1：抽取"带显式档位参数"的转码入口供 `tools_transcode.go` 复用（maxWidth/maxHeight/bps/container），缓存 key 纳入 preset id，复用现有 `transcode/` 淘汰与 `sha1(abs\|mtime\|size\|v1\|preset)` 逻辑；不新增依赖。 |

### 5.3 Web 管理端（新增）

| 文件 | 职责 |
|---|---|
| `web/src/api/modules/tools.ts` | fetch 封装：listTools/createTool/updateTool/deleteTool/toggleTool/settings/availableTools/activateTool；路径全用字面量。 |
| `web/src/lib/toolsApplicability.ts` | 纯逻辑：按 `client` + `serverLocal` + 角色过滤 PublicTool；A 类入口可见性；`popoutUrl` 生成；文案选择（本机/手机/未知）。 |
| `web/src/lib/toolsApplicability.test.ts` | 上者单测：本机显示小黄鸭、Android 不显示、unknown 不声称生效、B/C 不得出现在公开页等。 |
| `web/src/stores/tools.ts` | Pinia store：available 列表、`serverLocal`、loading、设置页条目列表。 |
| `web/src/components/settings/ToolsSettings.vue` | admin 设置页：条目 CRUD 表/表单（类型 A/B/C、名称、clients、启停、userUsable、activation 字段）；C·transcode 档位预设编辑（id/label/maxW/maxH/bps/note）；C·exec 的 binaryKey 白名单下拉（后端=exec 时显示，P2）；全局开关（含 `mobileTranscodeEnabled`）。 |
| `web/src/features/player/ExternalTools.vue` | 播放器外置工具入口组件：读 store 展示可用条目；A 类"独立窗口 + 指引 + 热键"；B 类深链按钮（PC 复制链接/唤起指引；Android Intent 检测）；C·transcode 档位选择入口（文案"更流畅（非插帧）"）。 |
| `web/src/features/player/PopoutPlayer.vue` | 极简独立播放页（hash 路由 `#/popout`）：仅 `<video>` + 标准流 + Cookie 鉴权，供本机小黄鸭捕获。 |
| `web/src/lib/toolsDeeplink.ts` + `.test.ts` | P1：B 类前端纯逻辑——Android 已安装检测（`ACTION_VIEW` + package）、Intent URI 组装、未安装降级内置播放器；PC 复制票据 URL + 唤起指引文案。单测覆盖已装/未装/票据过期提示分支。 |

### 5.4 Web 管理端（修改）

| 文件 | 改动 |
|---|---|
| `web/src/features/player/PlayerModal.vue` | "更多"菜单（`menuOpen==='more'`）加入"外置工具"入口，挂载 `ExternalTools.vue`；不改播放核心。 |
| `web/src/router.ts` | 新增 `#/popout` 路由（无侧栏壳，供独立窗口）。 |
| `web/src/features/settings/SettingsView.vue` + `settingsNav.ts` | 设置页新增"外置工具"分区，挂 `ToolsSettings.vue`（仅 admin 可见编辑）。 |

### 5.5 Android（P0 最小改动 + P1 已确认增强）

| 文件 | 职责/改动 |
|---|---|
| `android/app/src/main/java/com/linnaspro/app/Models.kt` | 增加 `PublicTool` DTO 与 `ToolsAvailable` 响应模型；补 `ActivateResponse`（deeplink/transcode 载荷 + launch 提示）。 |
| `android/app/src/main/java/com/linnaspro/app/PlayerActivity.kt` | P0：播放页读取 available(client=android)，**不显示小黄鸭入口**，按服务端下发 `note` 显示"小黄鸭对手机无效"说明；P1：①流畅档位入口（C·transcode，调 activate→用转码流 URL 播放，文案"更流畅非插帧"）；②B 类深链入口（已装检测→Intent 拉起/降级内置）。遵守行数/守卫测试约束（`PlayerControllerSplitGuardTest` 等），入口逻辑拆到新文件，主文件只加少量挂载。 |
| `android/app/src/main/java/com/linnaspro/app/ToolLauncher.kt`（新增，P1） | 纯 Kotlin 工具：B 类"已安装检测（`PackageManager`/`queryIntentActivities`）→ 有则构造 `ACTION_VIEW`+`Uri` Intent、无则返回降级标志"；返回 `sealed class LaunchResult{Installed(intent)/Fallback}`。配 JVM 单测，不依赖 Android 视图（符合分层约定）。 |
| `android/app/src/test/java/com/linnaspro/app/ToolLauncherTest.kt`（新增，P1） | 已装/未装/票据过期提示分流单测；遵循 `TokenUrlTest`（票据不得进日志）、`PairErrorMessageGuardTest`（按 5xx/403/其余分流）等护栏。 |

### 5.6 文档（P0/P1）

| 文件 | 职责 |
|---|---|
| `docs/EXTERNAL_TOOLS_ARCHITECTURE.md` | 本文。 |
| `DATA_BACKUP.md` | P1：补 tools.json/tools-usage.log 纳入备份说明。 |
| `CHANGELOG.md` / `PLAN.md` | P1：发布时按约定补记录（本轮不改）。 |

---

## 6. 共享知识 / 跨文件约定

- **命名**：Go 类型大驼峰（`ToolEntry`/`ToolRegistry`/`PublicTool`）；JSON 小驼峰；工具 ID 用 kebab-case 稳定串（`duckling-ls`），ID 一旦发布不再改（票据绑定）。
- **错误码**：写接口失败一律 `writeErr(w, status, msg)` + `code`；客户端 `ApiError.code` 分流（参照 `PairErrorMessageGuardTest` 按 code 分流的做法）。票据类 code `tool_ticket_invalid/expired/revoked` 统一触发"回应用重新生成链接"提示。
- **鉴权头**：写 `X-Token`；GET 可用 HttpOnly Cookie `linnas_media`；`ttok` 仅只读流，TTL 默认 60s（可配），`safeAuditQuery` 脱敏；C·transcode 档位流走正常登录 Cookie（外部播放器才用 `ttok`）。
- **占位符语法**：仅整串 `{name}` 占位符，白名单 `{vpath}`/`{src}`/`{name}`/`{out}`（C·exec）；B 类 `{streamUrl}`；未知占位符 → `tool_invalid_placeholder`。禁止部分插值（如 `x{vpath}y` 视为非法）。`{src}` 服务端内部使用，绝不回传客户端。C·transcode **不使用占位符**，档位是 `TranscodePreset` 结构字段 → 转成现有 ffmpeg 命令行参数，不经 Web 传参拼接。
- **C·transcode 执行约束**（P1）：只调用现有转码管线，档位字段有类型与取值上限（`maxWidth/maxHeight ≤ 3840`，bps 有上下限，`container` 白名单仅当前支持值）；**不引入 AI 模型/新框架/新运行时依赖**；缓存 key 纳入 preset id（复用 `transcode/` 与淘汰机制）；文案只说"更流畅、非插帧"。
- **C·exec 执行约束**（P2 可选）：`exec.CommandContext(ctx, allowlist[binaryKey], argv...)`，不经 shell；argv 每项先净化：禁 shell 元字符 `; | & < > $ \` \n \r ( ) ' " \\`、禁 `..`、禁绝对/UNC 路径、`--` 后不接受用户值；单项 ≤512B、总 ≤4096B；**仅 admin + 全局开关双闸门**（Q4 已确定）。
- **审计事件名**：管理 `tool.create/update/delete/toggle/configure`（走既有 audit.log）；激活 `tool.activate`（P1 写 `tools-usage.log`，字段 time/user/ip/toolID/client/kind/result，不含视频内容与完整票据 URL）；B 类深链签发记 toolID/client/exp（不记完整 URL）。
- **路由注册三处同步**：`routes.go`(apiRoutes) + `api.go`(nonAdmin 名单) + 前端字面量路径；`route_test.go` 与 `api_contract_test.go` 会交叉校验，漏一处 `go test ./...` 失败。
- **aces 级别**：管理 accessAdmin；available/activate accessUser（C·exec 在 handler 内再校验 admin + 开关）；`/api/stream?tool=&preset=` accessUser；无 accessPublic（工具入口不进公开页、不进 publicPaths/设备门禁白名单）。
- **共存**：不新增端口/mDNS/魔数；不写注册表/系统服务/同名自启；图标沿用 `linNasPro.ico`，不复用 LinNAS；防火墙规则名若涉及固定为 `LinNasPro`。
- **构建**：改 `web/` → `npm run build:embed` → `go build`；Go 1.27 纯标准库；无 CGO；产物仍为单 exe + 内嵌 UI。
- **B 类唤起约定**（P1）：Android 用 `LaunchResult{Installed(intent)/Fallback}` 分流，Intent 用 `Uri.parse(票据 URL)`，**URL 不含 X-Token**；PC 只做"复制 URL + 指引"，不写注册表、不执行本机 exe。任何分支票据过期/撤销统一提示"回应用重新生成"。
- **手机流畅档文案红线**（P1）：所有 UI（Web/Android）对 C·transcode 只能说"降低码率/分辨率、解码更流畅、更省电省流"，**严禁**"插帧""补帧""AI 增强""小黄鸭生效"等字样；服务端条目 `note` 为唯一文案来源，前端不硬编码承诺。

---

## 7. 任务列表（按依赖顺序，5 个顶层任务；T05 拆为三个子任务）

> 顶层仍为 T01–T05 五个任务；T05 按已拍板结果拆成 T05a/T05b（P1 纳入）与 T05c（P2 可选）三个可并行子任务，不增加顶层任务数。

| 任务ID | 标题 | 涉及文件 | 依赖 | 优先级 | 验收要点 |
|---|---|---|---|---|---|
| **T01** | 框架基础设施：数据模型 + 落盘 + 内存注册表 | `server/tools.go`、`server/tools_test.go`（初版）、`server/main.go`、`server/routes.go`（骨架）、`server/api.go`（字段/初始化） | — | **P0** | `LoadTools` 原子读写往返；默认小黄鸭模板存在且启用（零 exe 路径）；RWMutex 并发无竞态（`go test -race`）；revision 语义正确。 |
| **T02** | 服务端 API + 安全闸门 + 审计 | `server/tools_api.go`、`server/tools_test.go`（补全）、`server/security.go`、`server/api.go`（nonAdmin 名单） | T01 | **P0** | CRUD/启停 admin only；available 过滤 + 脱敏（非 admin 无 BinaryKey/Argv/绝对路径）；`isServerLocalRequest` 四场景；占位符注入全部拒绝；票据签发/过期/撤销；路由三处同步使 `route_test.go`/`api_contract_test.go` 通过。 |
| **T03** | Web 管理设置页（配置 CRUD UI） | `web/src/api/modules/tools.ts`、`web/src/lib/toolsApplicability.ts`(+`.test.ts`)、`web/src/stores/tools.ts`、`web/src/features/settings/SettingsView.vue`、`settingsNav.ts`、`web/src/components/settings/ToolsSettings.vue` | T02 | **P0** | admin 可增删改启停、改全局开关；非 admin 不见编辑入口；纯逻辑单测覆盖适用性矩阵；新增工具无需重编译即出现在端上。 |
| **T04** | PC 播放页入口 + 小黄鸭样例 + 独立窗口 | `web/src/features/player/ExternalTools.vue`、`PopoutPlayer.vue`、`web/src/features/player/PlayerModal.vue`、`web/src/router.ts` | T02,T03 | **P0** | 本机 PC 播放页显示框架驱动的小黄鸭入口；可一键打开独立窗口并展示热键/指引；文案无"已插帧"断言；Android/非本机不显示入口；`npm run build:embed` + `go build` 通过。 |
| **T05a** | 手机流畅档位（C·transcode-preset）**P1 纳入** | `server/tools_transcode.go`、`server/transcode.go`(最小改)、`server/tools_api.go`(transcode 分派)、`web/src/features/player/ExternalTools.vue`、`android/.../PlayerActivity.kt`、`DATA_BACKUP.md` | T04 | **P1（Q1 已确认纳入）** | Android 播放页显示"流畅播放"入口；选档位后走转码流 URL，复用 `transcode/` 缓存（key 含 presetId）；档位白名单校验；**零新增依赖、单 exe 不变**；UI 文案"更流畅、非插帧"，无插帧/小黄鸭承诺；单测覆盖档位白名单与缓存 key。 |
| **T05b** | B 类深链端到端**P1 纳入** | `server/tools_api.go`(deeplink 分派)、`server/tools.go`(票据)、`web/src/lib/toolsDeeplink.ts`(+`.test.ts`)、`web/src/features/player/ExternalTools.vue`、`android/.../ToolLauncher.kt`(+Test)、`Models.kt`、`PlayerActivity.kt` | T04 | **P1（Q2 已确认纳入）** | PC 复制链接+唤起指引；Android 已装检测→Intent 拉起/未装降级内置；票据 60s 有效、过期/撤销提示重新生成、只读+单 vpath；不引入 `linnaspro://`、不写注册表、不与 LinNAS 冲突；`tools-usage.log` 可查签发事件（不含完整 URL）。 |
| **T05c** | C·exec 受限执行（可选） | `server/tools.go`(exec 后端)、`server/tools_api.go`(exec 分派)、`web/src/components/settings/ToolsSettings.vue`(binaryKey 下拉) | T04 | **P2（可选，默认关）** | 仅 admin + 全局开关双闸门；allowlist binaryKey + 白名单占位符 + 无 shell + 逐项净化；注入单测；不实现也可交付 P0/P1。 |

### 7.1 任务依赖图

```mermaid
graph LR
    T01["T01 基础设施<br/>模型+落盘+注册表"] --> T02["T02 API+安全闸门+审计"]
    T02 --> T03["T03 Web 管理设置页"]
    T02 --> T04["T04 PC 入口+小黄鸭+独立窗口"]
    T03 --> T04
    T04 --> T05a["T05a 手机流畅档<br/>P1 纳入(Q1)"]
    T04 --> T05b["T05b B 类深链<br/>P1 纳入(Q2)"]
    T04 --> T05c["T05c C·exec<br/>P2 可选，默认关"]
    classDef p0 fill:#e8f5e9,stroke:#2e7d32;
    classDef p1 fill:#e3f2fd,stroke:#1565c0;
    classDef opt fill:#fff4e5,stroke:#f5a524;
    class T01,T02,T03,T04 p0;
    class T05a,T05b p1;
    class T05c opt;
```

> 依赖链保持 **T01→T02→T03→T04→T05(a/b/c)**：T01–T04 为 P0 主线；**T05a（手机流畅档）、T05b（B 类深链）为 P1 已确认纳入**；T05c（C·exec）为 P2 可选、默认关。T05a 与 T05b 彼此独立，均只依赖 T04，可并行实现。

---

## 8. 依赖包列表

**无新增运行时依赖**（本设计的关键约束）：

- 服务端：仅用 Go 标准库（`net/http`、`encoding/json`、`os`、`sync`、`net`、`crypto/hmac`、`crypto/sha256`、`encoding/base64`、`strconv`）；**P1 的 C·transcode 复用现有 ffmpeg 转码能力与 `transcode/` 缓存，无新库、无 AI 模型/框架**；P2 的 C·exec 用 `os/exec` + `context`。仍为单 exe + `//go:embed` UI + `modernc.org/sqlite`，无 CGO。
- Web：复用现有 Vue 3 + Pinia + fetch 封装，无新 npm 包。
- Android：复用现有 OkHttp/Kotlin + Media3/ExoPlayer（降级播放），B 类 Intent 用系统 `PackageManager`，无新依赖（Q1/Q2 边界裁决）。
- 测试：复用 `go test` / Vitest / 现有守卫测试体系。

---

## 9. 风险与缓解

| # | 风险 | 缓解 |
|---|---|---|
| 1 | **手机端误解**（以为手机也插帧） | 服务端适用性闸门使小黄鸭（`clients=["server-local-pc"]`）在 `client=android` 永不返回；Android 显示服务端下发 `note`："仅捕获服务端本机屏幕，对手机无效"。P1 替代增强（Q1 已启用）是**转码预设**——只降码率/分辨率让解码更流畅，UI 文案统一"更流畅、非插帧"，与小黄鸭严格区分，服务端 `note` 为唯一文案来源、前端不硬编码承诺。 |
| 2 | **安全后门**（Web 触发服务端任意命令） | A/B 与 C·transcode 架构上不进通用 exec（转码走固定档位 + 现有管线）；C·exec 默认关 + admin + allowlist binaryKey + 白名单占位符 + 无 shell exec + 逐项净化；不扫磁盘、不接 Web 路径；注入单测覆盖 `--`/元字符/路径穿越/未知占位符。 |
| 3 | **小黄鸭捕获判定不可靠** | `isServerLocalRequest` 保守判定（loopback 或本机 IP，不信 XFF）；unknown → 降级"仅指引"；服务端永不程序性断言生效，措辞统一"请确认画面已被捕获"。 |
| 4 | **共存冲突** | 配置/日志全落 `linnaspro-data/`；不新增端口/mDNS/魔数；不写注册表/系统服务/同名自启；防火墙规则名 `LinNasPro`；`coexistence_test.go` 门禁回归。 |
| 5 | **鉴权/凭据泄露** | 写走 `X-Token`、GET 走 Cookie；票据短时效只读、绑定 vpath/toolID/revision；`ttok` 进 `safeAuditQuery` 脱敏；响应脱敏无绝对路径；公开分享页不引入工具入口。 |
| 6 | **单 exe / 构建回归** | 无新依赖；改 UI 走 `npm run build:embed` → `go build`；本轮不改版本号；`platform_guard_test.go` 不引入 Windows 符号到跨平台文件（票据/校验用纯标准库跨平台实现）。 |
| 7 | **热加载一致性** | 内存 COW + RWMutex，写后原子替换再落盘；崩溃时以磁盘为准重启恢复；多人并发编辑以最后写入为准（P0 可接受，P1 可加版本号乐观锁）。 |

---

## 10. 待明确事项

### 10.1 Q-A1 ~ Q-A8 结论（逐条，不留空）

| 问题 | 结论 |
|---|---|
| **Q-A1** 配置落盘 + 热加载 | **独立 `linnaspro-data/tools.json`**（不塞 config.json）；**热加载 = 内存注册表 + 写后原子替换**，新增/启停即时生效无需重启；手工改文件重启生效。 |
| **Q-A2** 本机捕获判定 | `isServerLocalRequest(r)`：`RemoteAddr` host 为 loopback 或启动枚举的本机非 loopback IP → 本机；不信 XFF；解析失败/远程 → 非本机。判定不可靠一律**降级为"仅指引、不声称生效"**（`localCapture=unknown`）。服务端无法回读小黄鸭，任何成功措辞都由用户确认。 |
| **Q-A3** 深链协议 | **默认 http(s) 流直链 + 短时效只读票据**，不引入 `linnaspro://`。自定义 scheme 需写注册表（违反共存 C6 精神、可能与 LinNAS 冲突），本轮**不注册、不纳入**。若 P1 要本机一键唤起，用带 Pro 区分的 `linnaspro-open`，仅用户显式启用时给注册指引，不自动写注册表。 |
| **Q-A4** C 类参数模板边界 | 目标只能是 allowlist 固定 `binaryKey`（不接 Web 路径）；占位符穷举白名单 `{vpath}/{src}/{name}/{out}`，未知/部分插值拒绝；禁 shell 元字符、`--` 后用户值、`..`、绝对路径；单项 ≤512B、总 ≤4096B；`exec.CommandContext` 逐项传参、**不经 shell**；C 类默认关 + admin 双闸门；本轮只定义结构与校验，不实现执行。 |
| **Q-A5** 审计粒度 | **分级**：管理 CRUD/启停/开关必记（走既有 audit.log 中间件，P0）；工具激活事件记 `tool.activate` 到独立 `tools-usage.log`（P1），字段不含视频内容与完整票据 URL。A 类"仅指引"激活默认不逐次记（无服务端副作用、避免噪声），P1 可低频记录。 |
| **Q-A6** 删除/禁用后票据失效 | **立即失效**：条目任何变更 `Revision++`，内存票据按 toolID 清除未过期项；校验时比对 `Revision` 与 `Enabled`；已发深链即时作废。TTL 默认 60s（可配），`safeAuditQuery` 脱敏 `ttok`；PC/Android 过期或撤销统一提示"回应用重新生成"。 |
| **Q-A7**（新增，Q1 落地）手机转码预设边界 | 归 C 类但走 `transcode-preset` 后端，复用现有 ffmpeg 转码管线 + `transcode/` 缓存（key 注入 presetId）；固定档位结构、无 shell、无任意路径；零新增依赖/无 AI/单 exe 不变。效果=解码更流畅（降码率/分辨率/封装），**非补帧**；UI 不得宣称插帧或小黄鸭对手机生效。配置字段 `mobileTranscodeEnabled`/`mobileDefaultPreset`/`presets`，触发=`activate`→转码流 URL。 |
| **Q-A8**（新增，Q2 落地）B 类唤起边界 | http(s) 票据 URL；PC=复制 URL + 指引（不写注册表、不执行本机 exe）；Android=已装检测→Intent/未装降级内置；票据只读、单 vpath、60s、随条目 revision 撤销；沿用 Q-A3 不引入 `linnaspro://`、不与 LinNAS 冲突。 |

### 10.2 用户决策状态（Q1/Q2/Q4 已拍板；Q3/Q5 待确认）

**已拍板（本次回填）：**

- **Q1 手机端增强 = 启用 P1 替代增强（服务端转码预设）**。边界裁决（必须遵守）：零新增运行时依赖、保持单 exe、不引入 AI 模型/新框架，只用服务端现有 ffmpeg 能力做转码预设（降码率/分辨率/封装，如高码率 4K→720p/480p 手机可流畅解码档位）。诚实效果预期：**"解码更流畅"而非"补帧"**；手机端 UI 文案不得宣称插帧/小黄鸭生效。已展开为实现任务 **T05a**（配置字段、触发方式、复用 `transcode/` 缓存、任务拆分见 §7）。
- **Q2 B 类深链 = 要**。任务 **T05b** 启动端到端：mpv/PotPlayer/VLC 唤起方式（Android Intent + 已装检测 + 未装降级；PC 票据 URL + 复制/唤起指引）；票据端到端（签发/60s 有效/vpath 绑定/revision 撤销/只读）。Q-A3 结论不变：不引入 `linnaspro://`、不写注册表、不与 LinNAS 冲突。
- **Q4 C 类权限 = 仅管理员**（与原默认设计一致，无需改设计）：C·exec 保持 admin only + 全局开关双闸门，此条从"待拍板"改为**已确定**，见 §2.2 / §6。

**仍需用户确认（保留为待确认，不阻塞 P0/P1 主线）：**

- **Q3 小黄鸭全局热键具体值**：当前默认模板给了示例值（`Alt+Z` / `Ctrl+Alt+Shift+S`），需用户确认真实热键，或由用户自行在设置页登记（仅影响指引文案，不影响框架）。
- **Q5 是否默认开启"一键把视频置于独立窗口"**：本设计默认开启 `popout:true`；若用户习惯固定窗口循环播放可调整。

---

> 本文为架构与任务分解，工程师按 T01→T04 实现 P0；**T05a/T05b 为 P1 已确认纳入**；T05c（C·exec）P2 可选、默认关。实现时若发现本文与既有代码约定冲突，以 `AGENTS.md` 与 CI 守卫测试为准并回告架构师。
