# LinNasPro「视频画质增强」系统架构设计 + 任务分解

> 状态：架构设计（供工程师实现，P0-6 决策项已交付；**Q8~Q11 已拍板，Q8 决定不做 AI 超分**） ｜ 架构师：高见远（Gao） ｜ 依据：[VIDEO_QUALITY_PRD.md](VIDEO_QUALITY_PRD.md)（增量 PRD，260 行）
> 关联：[README.md](../README.md) · [ARCHITECTURE.md](ARCHITECTURE.md) · [COEXISTENCE.md](COEXISTENCE.md) · [EXTERNAL_TOOLS_ARCHITECTURE.md](EXTERNAL_TOOLS_ARCHITECTURE.md) · [AGENTS.md](../AGENTS.md)
> 本轮只做架构与任务分解，**不写实现代码、不改版本号**。

---

## 0. 代码核对结论（设计基于现实，不是凭空）

设计前逐文件核对了真实代码，以下事实是后续所有决策的地基：

| 事实 | 代码位置 | 对设计的影响 |
|---|---|---|
| 缓存 key 现为 `sha1(lower(abs)\|mtimeUnixNano\|size\|v3[\|t=seek])` | `server/transcode.go` `streamVideo` L439-470 | 扩展 key 必须**保留 v3 旧路径**，否则老格式转码缓存全失效（Q1 零回退） |
| `pickVideoEncoder` 硬编 NVENC→QSV→AMF + libx264 回退，`LINNAS_TRANSCODE_ENCODER` 可强制；`encoderWorks` 实测 1s 图案 | `transcode.go` L142-203 | 参数化**不得替换编码器选择逻辑**，只在 enc.args 之后追加 `-vf/-s/-b:v` 等 |
| `transcodeMapArgs`（`0:V:0?` 大写 V 排封面、多音轨、文本字幕 `mov_text`） | `transcode.go` L296-317 | 滤镜/超分的 `-vf` 必须与原 map 参数共存，不破坏封面排除与字幕 |
| `transcodeOutputIntact`（结构+时长 0.6s 容差）、`transcodeOutputHasVideo` 守卫缓存 | `transcode.go` L322-407 | 新增档位/滤镜/超分产物沿用同一守卫，防止坏文件进缓存 |
| 单飞 `transcodeInflight[key]` + `transcodeWaitMax=30s` + `acquireIOSlot()` 限并发 | `transcode.go` L205-277、L560 | 复用现成单飞，**同一 profile 多设备自动合并**；无需新建并发机制（Q2） |
| `trimTranscodeCache(maxMB)` 按 mtime LRU 淘汰 `transcode/*.mp4`，默认 `transcodeCacheMB=2048` | `transcode.go` L637-683、`config.go` L53-54,L148 | 超分缓存必须**独立预算**，否则耗尽普通播放缓存（Q7） |
| `handleStream`：原生格式 → `handleRaw` 直出；非原生或 `force=1` → `streamVideo`；`?t=` 仅转码用 | `server/media.go` L485-514 | “原画档直出”= 保持现有 `nativePlayable` 分支；低码率档对 MP4 = 显式走转码分支 |
| 原生 MP4 **不走 ffmpeg** | 同上 + README L41 | 低码率档必须**新增**服务端转码路径（PRD §4.1 已确认） |
| 鉴权一致性三处同步：`routes.go`(access) + `api.go`(nonAdminRead*/Write*) + 前端字面量，双测试交叉校验 | `routes.go` L100-170、`api.go` L440-499、`route_test.go`、`api_contract_test.go` | 所有新 API 必须三处登记，否则 `go test ./...` 失败；路径用字面量 + `?id=` 风格 |
| **前序外置工具框架是“设计态”：仓库中无 `server/tools*.go`、无 `/api/tools` 路由、无 `tools.json`、无 `ExternalTools.vue`** | 全仓 grep 确认 | **重要风险/决策**：本设计不能假设框架已落地。P0 自带独立 `ProfileRegistry`（同款 COW+RWMutex+原子落盘+闸门），并预留对 T05a 的**导入/引用适配层**；与工具框架实现顺序解耦 |
| `server/profile.go` 已存在，但内容是**用户头像/个人资料**，与转码无关 | `profile.go` L1-30 | 新模型命名 **`QualityProfile` / `ProfileRegistry`**，避免与现有 `profile.go` 概念混淆（文件名用 `quality_profile*.go`） |
| Web 播放器 `src` 由 `streamUrl('/api/stream?vpath=…')` 构造；“更多”菜单 `menuOpen==='more'`；无清晰度/滤镜概念 | `PlayerModal.vue` L161-166、L711-806 | 切档入口挂“更多”菜单；**切档只换 src、不动 `currentTime`** 即可保进度（进度存 vpath，与档位无关） |
| Android `PlayerActivity` 已是薄壳，逻辑在 `PlayerController.kt`（≤1150 行守卫）+ `ui/player/PlayerRoot.kt`；流地址在 `ClientFiles.kt` `streamUrl(vpath,startSec,forceTranscode)` | 各文件 + `AGENTS.md` L158 | Android 入口逻辑**拆到新文件**（如 `QualityMenu.kt`），主文件只加少量挂载，守住 `PlayerControllerSplitGuardTest` |
| 进度按 `vpath` 存 `playback.json`，与档位无关 | `ARCHITECTURE.md` L69、`playback.go` | **切档不重置进度的架构保证**：档位维度根本不进进度 key；切档后前端 seek 到原 `currentTime` |

---

## 1. 设计目标与原则

### 1.1 三个正交目标（对齐 PRD §1.4）

| 目标 | 架构落点 |
|---|---|
| **一个模型** | 单一 `QualityProfile`（清晰度档位 + 滤镜 + 超分占位/可选维度），三诉求共用 `transcode.go` 的单飞 / 缓存 / Range；唯一例外是 Web CSS 预览（客户端零成本、不进管线）。**禁止三套独立功能。** |
| **手动可控、零依赖优先** | P0（档位 / 切档 / Web 预览）只用 Go 标准库 + 现有 ffmpeg，**零新增运行时依赖、保持单 exe、共存身份不变**；原画直出与老格式转码行为零回退。 |
| **破例透明、可降级** | AI 超分作为**独立可选后端**，默认关、admin 启用、缺依赖/无 GPU 自动隐藏并说明、可回退传统锐化 / 原画；任何失败不阻断播放、不拖累主程序启动。 |

### 1.2 指导原则

1. **复用优先、最小改动**：`transcode.go` 只在“参数拼装 + key 生成”两处开小口子；编码器探测、map/字幕、输出完整性守卫、单飞、LRU 全部复用。
2. **服务端权威**：档位/滤镜/超分白名单、适用性闸门、硬件探测、票据校验全在服务端；前端只做二次过滤（defense in depth）。
3. **白名单枚举、无 shell、无任意路径**：Web 传来的任何字符串都不能变成 ffmpeg 参数或命令；档位/滤镜/模型只用结构字段与预定义枚举。
4. **诚实措辞**：滤镜预览只说“仅本网页预览、不影响文件/手机/下载”；超分未启用/不可用不宣称“已增强”；首播转码提示“首次稍慢”；不宣称 ABR 自动切档。
5. **progress 与 profile 解耦**：进度 key 仅 `vpath`，切档换 src 不换进度——这是“切档不重置进度”的最强架构保证（不靠前端记得保存）。
6. **共存零触碰**：配置/日志/模型落 `linnaspro-data/`；端口 `52780/52781/52782`、魔数 `LINNASPRO_DISCOVER`、mDNS `_linnaspro._tcp.`、图标、自启、包名全部不变；`COEXISTENCE.md §8` 全通过。

### 1.3 与前序外置工具框架（T05a）的衔接策略（防两套）

- T05a 的 `TranscodePreset`（`id/label/maxWidth/maxHeight/videoBps/audioBps/container/note`）**升格为 `QualityProfile.Clarity` 子结构**——字段一一对应，不另起一套。
- **唯一权威档位表** = `linnaspro-data/profiles.json`（由 `ProfileRegistry` 管理）。理由见 Q5（§4.3）：`tools.json` 是“工具条目”领域，`profiles.json` 是“画质档位”领域；两者通过 **profile id 引用**而非复制。
- 兼容迁移：首次加载若 `profiles.json` 不存在，`ProfileRegistry` 尝试从 `tools.json` 的 `mobile-smooth.command.presets` 导入 `mobile-lite`/`mobile-data` 为 legacy profile（`origin:"tool-import"`）；即便工具框架尚未实现，也有内置默认档位种子（见 §4.2），P0 不阻塞。
- 前序的 `tools.json`/`ToolRegistry`/适用性闸门/短时效票据/审计/诚实文案红线**机制全部沿用**（同样的 COW+RWMutex、原子写 0600、`X-Token` 写 / Cookie 读、`userUsable`/`clients` 闸门、audit 事件风格）；本轮只是把“档位”这一维度收敛到 `profiles.json`，不是推翻框架。
- 小黄鸭（A 类桌面后处理）与本轮 AI 超分是**两件事**，不得混为一谈：前者本机屏幕、不碰文件；后者服务端改文件、全端受益（PRD §4.4.5）。

---

## 2. 总体架构

### 2.1 组件与数据流图

```mermaid
flowchart TB
    subgraph CLIENT_WEB["浏览器(Web UI,内嵌 exe)"]
        PM["PlayerModal.vue<br/>更多菜单: 清晰度/滤镜入口"]
        QM["QualityMenu.vue<br/>手动切档(原画/720p/480p)"]
        FP["FilterPanel.vue<br/>CSS filter 实时预览 ★例外路径"]
        QS["QualitySettings.vue<br/>admin 配置 profile/白名单/超分"]
    end
    subgraph CLIENT_ANDROID["Android(同 WiFi)"]
        PA["PlayerRoot/QualityMenu.kt<br/>手动切档(拆文件,不进 PlayerController)"]
    end
    subgraph SERVER["Windows 服务端(单 exe, net/http)"]
        API["/api/quality/*<br/>profiles/available/settings/activate/superres"]
        REG["ProfileRegistry(内存 COW + RWMutex)<br/>profiles.json 原子落盘"]
        GATE["适用性闸门<br/>admin + clients + userUsable + 启用"]
        STREAM["/api/stream?vpath=&profile=&t=<br/>handleStream 分流"]
        PIPE["★三诉求统一 profile 管线<br/>transcode.go: 参数化 + 单飞 + 缓存 + Range"]
        CORE["原画直出 handleRaw<br/>(零 ffmpeg,行为不变)"]
        CACHE["transcode/ LRU 缓存<br/>key 含 profile/filter/sr 维度"]
        SR["AI 超分独立可选后端(P1,默认关)<br/>外部推理 exe + 模型外挂<br/>C·exec 双闸门 + 硬件探测"]
        AUDIT["audit.log + quality-usage.log"]
    end
    subgraph STORE["linnaspro-data/"]
        PJ["profiles.json (档位唯一权威)"]
        TJ["tools.json (T05a 兼容导入源,可选)"]
        TC["transcode/ + transcode/sr/"]
        MD["superres/models/ + bin/ (P1)"]
    end

    QS -->|"admin CRUD (X-Token)"| API
    PM --> QM
    PM --> FP
    QM -->|"GET available + POST activate"| API
    PA -->|"GET available + POST activate"| API
    API --> REG
    API --> GATE
    API --> AUDIT
    REG <-->|"原子读写"| PJ
    REG -.->|"首次导入 legacy"| TJ
    QM -->|"原画"| CORE
    QM -->|"720p/480p/mobile-lite"| STREAM
    PA -->|"档位流"| STREAM
    STREAM -->|"非原画/老格式"| PIPE
    PIPE --> CACHE
    PIPE -->|"P1 sr=on"| SR
    SR --> MD
    SR -->|"产物写 sr/ 独立预算"| CACHE
    FP -.->|"CSS filter 客户端实时,不落盘<br/>★唯一不进管线的例外"| PM
    CORE -->|"206 直出"| PM
    CACHE -->|"206 Range"| PM
    CACHE -->|"206 Range"| PA

    classDef nolink fill:#fff4e5,stroke:#f5a524;
    classDef star fill:#e8f5e9,stroke:#2e7d32;
    class FP,SR nolink;
    class PIPE,CACHE star;
```

> **图例**：★绿框 = 三诉求统一管线（唯一核心）；★橙框 = 两个“例外/隔离”——Web CSS 预览（客户端零成本，不进管线）与 AI 超分（独立可选后端，默认关、可降级）。
> 三诉求在服务端**收敛为同一条 `transcode.go` 管线**：清晰度档位（分辨率/码率）、滤镜烧录（`-vf`）、超分（P1，外部后端产出后同样进缓存 + Range）；差异只是 profile 字段组合与 key 维度。

### 2.2 三种形态对照（生效范围，必须诚实标注）

| 形态 | 生效范围 | 落盘/缓存 | 成本 | 进管线? |
|---|---|---|---|---|
| 原画直出 | 全端 | 否 | 零 | 否（走 `handleRaw`） |
| 清晰度档位（720p/480p/mobile-*） | Web + Android + 外部播放器 + 下载 | 是，`transcode/` | 首次转码 | **是** |
| 滤镜·服务端烧录（P1） | 全端一致、下载带效果 | 是，`transcode/` | 首次转码 | **是** |
| 滤镜·Web CSS 预览（P0） | **仅当前网页** | 否 | 零 | **否（唯一例外）** |
| AI 超分（P1，可选） | 全端（改文件） | 是，`transcode/sr/` | 极慢、吃 GPU | **是（独立后端）** |
| 传统锐化（纯 ffmpeg） | 全端 | 是，`transcode/` | 快、零新依赖 | 是（超分降级路径） |

---

## 3. ★ AI 超分可行性专章（P0-6 决策项交付）

> 本章是本轮最关键产出：给真实路径、量化代价、诚实推荐。**用户已据本章拍板 Q8：不做 AI 超分（选传统锐化），T07 不启动，本章与超分设计保留为 P2 备选，不实现。** 不承诺“集成 AI 超分”这种含糊说法。
> 数字来源为公开仓库 release/文档（已注明）；涉及具体机器性能的一律标注“**需实测**”，不编造精确数字。

### 3.1 技术现实（为什么这是破例）

Real-ESRGAN 等模型需要**模型文件 + 推理引擎**；Go 服务端纯标准库**无法直接推理**。这与“单 exe 零依赖”根本冲突。经调研，能落地的方式只有三类，外加一条“ONNX 外部引擎”变体。四种路径逐条对比如下。

### 3.2 路径对比表（4 条，含量化代价）

| 路径 | 依赖 / 组件 | 体积（有出处） | GPU 门槛 | 画质与耗时 | 对单 exe 的影响 | 可行性结论 |
|---|---|---|---|---|---|---|
| **① ffmpeg 内置 dnn_processing / sr 滤镜** | 需**定制编译** ffmpeg：`--enable-libtensorflow` 或 `--enable-libopenvino`；后端仅 native/tensorflow/openvino（**无 ONNX 后端**）；模型 `.pb` / `.xml`+`.bin`（官方示例是轻量 ESPCN，非 Real-ESRGAN） | 常规 ffmpeg 0（但不可用）；定制版 + libtensorflow/OpenVINO 运行库（数十 MB 级，**需实测**） | TF 路径需 CUDA/cuDNN（文中 TF1.15 + cuDNN7.4 + CUDA10.0）；OpenVINO 走 Intel GPU/OpenCL | ESPCN 960×540→1080p 可跑；已知问题：**显存占用异常（轻量模型占 90%+ 显存）、首次推理十多分钟乃至数十分钟**、OpenVINO 输入尺寸固定 | **破坏“通用 ffmpeg”假设**：要随包定制 ffmpeg + 运行库，可能仍需外挂；不保单 exe | ❌ **不推荐**：模型不对（无官方 Real-ESRGAN ONNX/ffmpeg 模型）、构建复杂、稳定性差、首次推理极慢 |
| **② 外部推理 exe + 模型外挂**（`realesrgan-ncnn-vulkan`） | ncnn/Vulkan 便携 exe + ncnn 模型；Windows 包从 GitHub release 下载；**不需要 CUDA/PyTorch**（官方语："portable … for Intel/AMD/Nvidia GPU"） | Windows zip **45,474,481 B ≈ 43.4 MiB**（含 exe+模型，v0.2.5.0 release，GitHub API 实测）；`realesr-animevideov3.pth` **2,504,012 B ≈2.4MB**、`realesr-general-x4v3.pth` **4,885,111 B ≈4.7MB**；Python 版 `RealESRGAN_x4plus.pth` 常见量级数十 MB（**需实测确认**） | **Vulkan**（Intel/AMD/NVIDIA 均可，无需 CUDA）；独显推荐；最低显存/核显可用性**需实测** | 真·Real-ESRGAN 画质；**但 exe 只接受图片/图片目录**（jpg/png/webp），**不支持视频/stdin 管道**——视频须“拆帧→目录批量超分→重新编码”，**只能离线整片生成，不能实时流式/Range 逐段**。1080p→4K 耗时**需实测**（社区口径从每帧零点几秒到数秒，1 分钟 24/30fps ≈1440–1800 帧 → 量级为**数分钟到数十分钟**） | **破坏单 exe**：外挂 exe+模型；主程序可独立运行（缺依赖仅禁用该增强） | ✅ **推荐（有条件）**：唯一能拿到官方 Real-ESRGAN 画质、且不改 ffmpeg 的路径；代价是**离线预生成 + 多文件分发**。必须纳入 C·exec 双闸门 |
| **③ 仅 PC 本机侧**（类小黄鸭桌面后处理） | 本机屏幕捕获 + 系统层缩放/超分软件 | 随第三方软件，服务端零新增 | 同小黄鸭 | 只对服务端这台 PC 的屏幕生效，不覆盖手机/下载、**不改文件** | 不碰服务端依赖 | ❌ **不满足需求**：不是“服务端超分”，全端一致性做不到；只能作为互补，不得宣称等同超分 |
| **④ ONNX Runtime 外部引擎 + 自研 Go 侧车**（变体） | Go 侧车进程 + `onnxruntime.dll` + Real-ESRGAN ONNX 模型（需自行从 `.pth` 导出/第三方转换） | ONNX Runtime 运行库数十 MB 级 + 模型（**需实测**）；Go 无原生 ORT 绑定（cgo 会破纯 Go 约束） | CPU/CUDA/DirectML 取决于 ORT 构建 | 理论上可做帧管道；但模型转换链路、版本兼容、图像前后处理全自研，**工程量大** | 破坏单 exe + 引入 cgo 或第二进程 | ⚠️ **不推荐（本轮）**：比路径②更复杂且模型来源不确定；可作 P2 研究储备 |

### 3.3 推荐路径与量化代价（诚实版）

**推荐：P0 不上 AI 超分（用纯 ffmpeg 传统锐化作为“轻量增强”）；P1-2 若用户拍板通过，走路径②（外部 `realesrgan-ncnn-vulkan` exe + 模型外挂），且必须是“离线整片预生成 + 常规 Range 播放”，不是实时流式超分。**

量化代价（用户拍板 Q8 的依据）：

| 维度 | 代价（有出处/注明需实测） |
|---|---|
| 分发形态 | **大概率不再是单 exe**：主程序 exe 可独立运行，但超分能力需要额外 `linnaspro-data/superres/bin/`（Windows ncnn 包 ≈43.4 MiB）+ `models/`（数 MB~数十 MB/模型）。缺这些时主程序照常启动、普通播放正常，仅超分入口隐藏。 |
| 模型/引擎体积 | 便携包 43.4 MiB（实测）；模型 2.4–4.7 MB（animevideov3/general-x4v3，实测）/ `x4plus` 数十 MB（需实测）；多模型叠加。 |
| GPU 门槛 | 需 Vulkan（Intel/AMD/NVIDIA）；独显推荐；核显/无独显是否可用与速度**需实测**，不满足则隐藏入口。 |
| 转码耗时 | **非常慢**：视频须拆帧批量处理再编码；1080p→4K 时间**需实测**，量级“数分钟到数十分钟/分钟片”。必须后台任务 + 进度提示 + 一次性预生成，不能首播实时等。 |
| 缓存膨胀 | 4K 产物远大于 720p/原画；`transcodeCacheMB` 默认 2048MB 会被迅速吃满 → **超分走独立预算 `superResCacheMB`（建议默认 512MB）+ 硬上限输出分辨率/倍数**（Q7）。 |
| 安全/审计 | 外部 exe 必须走 C·exec 双闸门（admin + 全局开关）、固定 `binaryKey`、白名单参数、无 shell、模型 SHA-256 校验、审计留痕——**不开任意命令后门**（Q4）。 |
| 工程复杂度 | 拆帧/合帧管道、任务进度、失败清理、模型校验、硬件探测，均需新代码；建议 P1-2 单独立项、king 受控落地。 |

> **一句话给用户**：AI 超分能做到，但代价是“多带 ~50–100MB 模型/引擎、要 Vulkan GPU、看一分钟视频可能要等它生成好几分钟到几十分钟、不再是纯单 exe”。若不接受，P0/P1 的传统锐化（纯 ffmpeg、快、零依赖）是更好的默认。

### 3.4 降级链（任何一层不满足都不阻断播放）

```
用户开超分
  → ① 探测：admin 启用? 全局开关开? 引擎/模型文件存在且 SHA 校验通过? Vulkan/GPU 可用?
     不满足 → 隐藏/禁用入口 + 说明原因(缺模型/缺引擎/无 GPU) → 回退②
  → ② 传统锐化(纯 ffmpeg unsharp,零新依赖,快) → 用户仍可一键回③
  → ③ 原画直出(永远可用)
  → 任何异常(超时/产物损坏/进程崩溃) → 不写缓存、不阻断、回退原画 + 提示"增强未生效，播放原画"
```
UI 文案如实标注当前档位是“原画 / 传统锐化 / AI 超分”，**不夸大效果**。

### 3.5 双闸门 + 模型校验（Q4 方案）

- **双闸门**：C·exec 同款——`admin` 角色 **且** 全局开关 `settings.allowSuperRes=true`（独立于 `allowServerCommands`），再加“硬件/依赖探测通过”第三重适用性闸门。
- **固定 binaryKey**：allowlist 只允许 `realesrgan-ncnn-vulkan` 一个键，路径由服务端在 `linnaspro-data/superres/bin/` 内解析，**绝不接收 Web 传入路径**。
- **参数白名单**：仅 `-i/-o/-n/-s/-t/-g/-j` 等固定选项，值为枚举/上限内的结构字段；无 shell（`exec.CommandContext` 逐项传参）、逐项净化（禁 `;|&$`、换行、`..`、绝对/UNC 路径）、超时、单项≤512B。
- **模型/引擎校验**：`superres/manifest.json` 记录每个模型与 exe 的 `sha256 + size + version`；启用时与每次执行前校验，缺失/不匹配 → `superres_unavailable` → 降级；`safeAuditQuery` 脱敏路径。
- **审计**：管理配置写 `audit.log`（`superres.configure/enable`）；每次生成写 `quality-usage.log`（`superres.run`，字段 time/user/ip/model/scale/duration/result，**不含视频内容与完整路径**）。

---

## 4. 数据结构与接口契约

### 4.1 `QualityProfile` 数据模型（Go struct + JSON）

> 命名：`QualityProfile`（避免与现有 `profile.go` 用户资料混淆）；文件 `server/quality_profile.go`。

```go
// ---- 枚举 ----
type ClarityMode string
const (
    ClarityDirect    ClarityMode = "direct"    // 原画:handleRaw 直出,零 ffmpeg
    ClarityTranscode ClarityMode = "transcode" // 720p/480p/mobile-*:走 transcode.go
)

type FilterKind string // 白名单滤镜名,见 §7.1 映射表
const (
    FilterBrightness FilterKind = "brightness"
    FilterContrast   FilterKind = "contrast"
    FilterSaturate   FilterKind = "saturate"
    FilterGrayscale  FilterKind = "grayscale"
    FilterSepia      FilterKind = "sepia"
    FilterHue        FilterKind = "hue"
    FilterBlur       FilterKind = "blur"
    FilterVignette   FilterKind = "vignette"
    FilterSharpen    FilterKind = "sharpen" // 传统锐化(超分降级路径)
)

type SuperResMode string
const (
    SRModeOff        SuperResMode = "off"         // 默认
    SRModeSharpen    SuperResMode = "sharpen"     // 传统锐化(纯 ffmpeg,零依赖)
    SRModeAI         SuperResMode = "ai"          // P1,条件触发
)

// ---- 子结构 ----
// Clarity 与前序 T05a TranscodePreset 字段一一对应(向下兼容)
type ClaritySpec struct {
    Mode      ClarityMode `json:"mode"`                 // direct|transcode
    MaxWidth  int         `json:"maxWidth,omitempty"`   // 0=沿用源
    MaxHeight int         `json:"maxHeight,omitempty"`
    VideoBps  int         `json:"videoBps,omitempty"`
    AudioBps  int         `json:"audioBps,omitempty"`
    Container string      `json:"container"`            // 现仅 "frag-mp4"
}

type FilterSpec struct {
    Kind  FilterKind `json:"kind"` // 白名单枚举
    Value float64    `json:"value"` // 服务端按 §7.1 表 clamp 到合法区间
}

type SuperResSpec struct {
    Mode    SuperResMode `json:"mode"`              // off|sharpen|ai
    ModelID string       `json:"modelId,omitempty"` // ai 时引用 manifest 中的模型键
    Scale   int          `json:"scale,omitempty"`   // 2|3|4,硬上限≤4
}

// ---- 完整 profile(仅 admin 见全字段) ----
type QualityProfile struct {
    ID          string        `json:"id"`          // 稳定 kebab-case,进缓存 key,发布后不改
    Label       string        `json:"label"`
    Enabled     bool          `json:"enabled"`
    UserUsable  bool          `json:"userUsable"`  // 普通用户是否可选
    Clients     []ClientScope `json:"clients"`     // 复用前序 ClientScope 枚举
    Clarity     ClaritySpec   `json:"clarity"`
    Filters     []FilterSpec  `json:"filters,omitempty"` // 烧录滤镜(P1),空=无
    SuperRes    SuperResSpec  `json:"superRes"`
    Note        string        `json:"note"`        // 唯一诚实文案来源(前端不硬编码承诺)
    Origin      string        `json:"origin,omitempty"` // "tool-import"|"seed"|"admin"
    Revision    int           `json:"revision"`    // 变更 +1,用于缓存失效与审计
    UpdatedAt   int64         `json:"updatedAt"`
}

// ---- 客户端脱敏视图 ----
type PublicProfile struct {
    ID        string        `json:"id"`
    Label     string        `json:"label"`
    Clarity   ClaritySpec   `json:"clarity"`
    Filters   []FilterSpec  `json:"filters,omitempty"` // 预览用;烧录是否可用看 BurnEnabled
    SuperRes  SuperResSpec  `json:"superRes"`
    BurnEnabled bool        `json:"burnEnabled"` // 服务端烧录是否可用(P1)
    Note      string        `json:"note"`
    Available bool          `json:"available"`   // 依赖/硬件是否满足(超分项)
    Reason    string        `json:"reason,omitempty"` // 不可用原因("缺模型"/"无 GPU")
}
```

> **约束**：`MaxWidth/MaxHeight ≤ 3840`、`VideoBps ∈ [200000, 20000000]`、`AudioBps ∈ [32000, 320000]`、`Container` 仅 `frag-mp4`、`Scale ∈ {2,3,4}`、`FilterSpec.Value` 按 §7.1 表 clamp；任何越界 admin 保存时拒绝，普通用户请求时以“档位不存在”拒绝。

### 4.2 配置落盘与默认种子

- 文件：`linnaspro-data/profiles.json`，形如 `{"version":1,"settings":{"defaultProfile":"original","allowSuperRes":false,"superResCacheMB":512},"profiles":[…]}`。
- 原子写 `tmp + fsync + rename`，权限 `0600`（复用 `SaveConfig` 模式）；内存 `ProfileRegistry` COW + `RWMutex`，写后原子替换再落盘；热加载即时生效，手工改文件重启生效。纳入备份（更新 `DATA_BACKUP.md`，路径已在 `linnaspro-data/` 内无需改解析）。
- **首次启动种子**（无 `profiles.json` 且无可导入 T05a 时）：

| id | mode | maxW×maxH | videoBps | note |
|---|---|---|---|---|
| `original` | direct | — | — | “原画：不转码，保持源文件画质” |
| `720p` | transcode | 1280×720 | 1,500,000 | “720p：降低码率，省流、解码更流畅；画质略降” |
| `480p` | transcode | 854×480 | 800,000 | “480p：弱网省流，画质进一步降低” |
| `mobile-lite` | transcode | 1280×720 | 1,500,000 | T05a 兼容：“更流畅、非插帧” |
| `mobile-data` | transcode | 854×480 | 800,000 | T05a 兼容：“更省流、非插帧” |

### 4.3 Q5 结论：`profiles.json`（独立）+ T05a 迁移

- **独立 `profiles.json` 为唯一权威档位表**，不塞进 `tools.json`。理由：① `tools.json` 是“工具条目（A/B/C）”领域，`profiles.json` 是“画质档位”领域，混在一个数组里会让 `ToolRegistry` 的闸门/票据逻辑与档位耦合；② PRD 要求“不另起一套”——这里不是另起，而是把 T05a 的 `TranscodePreset` **原字段迁入** `ClaritySpec`，档位实体唯一；③ 两者用 **profile id 引用**衔接（`tools.json` 的 `mobile-smooth.presets[].id` 即 profile id），不复制参数。
- **平滑迁移**：`LoadProfiles` 时若 `profiles.json` 不存在 → 读 `tools.json` 的 `mobile-smooth.command.presets` → 生成 `mobile-lite`/`mobile-data` 两条 `origin:"tool-import"` profile + `original` 种子 → 写回 `profiles.json`；旧 URL `?tool=mobile-smooth&preset=mobile-lite` 在 `handleStream` 归一化为 `profile=mobile-lite`（保留一个版本周期的别名兼容）。无 `tools.json` 时直接用 §4.2 种子。**P0 不依赖工具框架是否落地。**

### 4.4 缓存 key 扩展方案（Q1 / Q7 核心）

**新格式（仅非原画档使用）**：

```
keyRaw = lower(abs) | mtimeUnixNano | size | "v4"
       | "p=" + profile.ID + "@" + profileSig
       | "f=" + filterSig
       | "sr=" + srSig
       [ + "|t=" + seek ]
cacheKey = hex(sha1(keyRaw))
```
- `profileSig` = `sha256(canonicalJSON(clarity 全部影响输出的字段))[:8]` —— admin 改档位参数后 sig 变，**旧缓存自然失效**，无需手改版本串。
- `filterSig` = `none` 或 `sha256(canonicalJSON(filters 按 kind 排序))[:8]`。
- `srSig` = `off` / `sharpen@v1` / `ai@<modelID>@<scale>@<modelSha256[:8]>`。
- `t=seek` 沿用原语义。

**零回退保障（关键）**：
- 原画档（`ClarityDirect`）→ `handleStream` 走现有 `nativePlayable` → `handleRaw` 直出，**完全不进 streamVideo、不生成 key**。
- 无 `profile` 参数且源文件非原生（老格式）→ **沿用旧 key** `sha1(lower(abs)|mtime|size|v3[|t=])`，原 v3 缓存继续命中，**老格式转码行为与性能零回退**。
- 只有显式选中非原画 profile 时才走 v4 新 key。即：**v3 是“默认/原画/老格式”通道，v4 是“显式档位”通道**，两条并存、互不污染。
- `transcodeMapArgs`、`pickVideoEncoder`、`transcodeOutputIntact`、`transcodeOutputHasVideo`、单飞、`acquireIOSlot`、`trimTranscodeCache` 全部不改写语义；新参数在 `enc.args` 与 `-pix_fmt` 之间追加（缩放 `-vf scale=…:flags=lanczos`、滤镜 `-vf …`、码率 `-b:v`/`-maxrate`），保持 map/字幕/封装不动。

**缓存隔离与预算（Q7）**：普通档位产物写 `transcode/`（受 `transcodeCacheMB`）；AI 超分/大分辨率产物写 `transcode/sr/`，受**独立 `superResCacheMB`（默认 512MB）**，`trimTranscodeCache` 扩展为按目录双预算淘汰；超分输出分辨率/倍数硬上限（`maxW/H≤3840`、`scale≤4`），超限拒绝生成；首次生成需用户显式确认 + 进度提示。

### 4.5 REST API（沿用鉴权边界，全部字面量路径）

| 端点 | 方法 | 鉴权 | 请求 | 响应 | 说明 |
|---|---|---|---|---|---|
| `/api/quality/profiles` | GET | admin | — | `{profiles:[QualityProfile], settings}` | 管理：全字段 |
| `/api/quality/profiles` | POST | admin | `QualityProfile`(无 id) | `{ok:true, profile}` | 新增；白名单/上限校验 |
| `/api/quality/profiles/update` | POST | admin | `{id, …}` | `{ok:true, profile}` | 编辑，revision++（sig 变→旧缓存失效） |
| `/api/quality/profiles/delete` | POST | admin | `{id}` | `{ok:true}` | 删除（禁删 `original`） |
| `/api/quality/profiles/toggle` | POST | admin | `{id, enabled}` | `{ok:true, enabled}` | 启停，revision++ |
| `/api/quality/settings` | POST | admin | `{defaultProfile?, allowSuperRes?, superResCacheMB?}` | `{ok:true, settings}` | 全局开关 |
| `/api/quality/available` | GET | 任意登录 | `?client=pc\|android` | `{serverLocal?, profiles:[PublicProfile], defaultProfile}` | 客户端主查询：服务端按角色+clients+启用+依赖探测过滤并脱敏 |
| `/api/quality/activate` | POST | 任意登录（超分管理 admin） | `{vpath, profileId, client}` | `{kind:"stream", url:"…/api/stream?vpath=…&profile=…", note, available}` | 校验档位白名单/启用/适用端→返回流 URL；写 `quality-usage.log` |
| `/api/stream?vpath=&profile=&t=` | GET | 登录（Cookie/X-Token） | Range 头 | 206 流 | `original`→`handleRaw`；非原画→`streamVideo` v4 key；`?tool=&preset=` 兼容别名归一化 |
| `/api/quality/superres/status` | GET | admin | — | `{engine, models:[{id,ok,reason}], gpu:{vulkan,device}}` | P1：依赖/硬件探测结果 |
| `/api/quality/superres/generate` | POST | admin | `{vpath, profileId}` | `{ok:true, jobId}` | P1：后台整片生成，进度走现有任务中心 SSE |

- 错误码（沿用 `writeErr` + `code`）：`profile_not_found` / `profile_disabled` / `profile_not_applicable` / `profile_invalid_field` / `superres_unavailable` / `superres_model_invalid` / `superres_disabled`。
- **鉴权三处同步**：`routes.go`(accessAdmin/accessUser) + `api.go`(nonAdmin 名单) + 前端字面量路径；`route_test.go`/`api_contract_test.go` 交叉校验。入口**不进** `/s/{id}` 公开分享页（available/activate 均 accessUser）。
- 写 `X-Token`、GET/HEAD Cookie；`?token=` 仅外部播放器只读流兼容（档位 URL 不强制依赖它，走正常登录 Cookie）。

---

## 5. 关键流程时序图

### 5.1 手动切档（含 Range / 进度保持 / 缓存不串）

```mermaid
sequenceDiagram
    autonumber
    participant U as 用户
    participant PM as PlayerModal.vue
    participant API as /api/quality/*
    participant REG as ProfileRegistry
    participant ST as /api/stream
    participant TR as transcode.go 管线
    participant CS as transcode/ 缓存

    U->>PM: 打开视频(默认 original)
    PM->>API: GET /api/quality/available?client=pc (Cookie)
    API->>REG: 适用性闸门 + 脱敏 + 超分可用性探测
    REG-->>API: [original,720p,480p,...] PublicProfile
    API-->>PM: profiles[] + defaultProfile
    PM->>ST: 原画 src=/api/stream?vpath=... (无 profile)
    ST->>ST: nativePlayable → handleRaw 直出 206 (零 ffmpeg)
    Note over PM: 播放到 T 秒, currentTime=T 保持不变
    U->>PM: 更多菜单 → 选 720p
    PM->>API: POST /api/quality/activate {vpath,profileId:720p} (X-Token)
    API->>REG: 校验启用/白名单/clients
    REG-->>API: ok
    API-->>PM: {kind:stream, url:...?profile=720p, note:"画质略降"}
    PM->>PM: 只替换 <video src>, currentTime 不重置
    PM->>ST: GET ...?vpath=...&profile=720p&t=T (Range, Cookie)
    ST->>TR: resolveProfile(720p) → 非原画 → streamVideo(abs,info,t=T,profile)
    TR->>TR: key=sha1(abs|mtime|size|v4|p=720p@sig|f=none|sr=off|t=T)
    TR->>CS: 查缓存(该 key 独立,不与原画/480p 串)
    alt 命中
        CS-->>TR: 复用 → 206 从 T 秒继续
    else 未命中
        TR->>TR: 单飞登记(同 key 多设备合并) + 追加 -s/-b:v 参数
        TR->>CS: 边转边发,守卫完整性后落盘
        CS-->>PM: 206 从 T 秒继续播放
    end
    Note over PM,CS: 进度 key 仅 vpath(playback.json),与档位无关 → 切档不重置进度
```

### 5.2 服务端滤镜烧录（P1）

```mermaid
sequenceDiagram
    autonumber
    participant U as 用户
    participant PM as PlayerModal.vue
    participant API as /api/quality/*
    participant TR as transcode.go
    participant FF as ffmpeg

    U->>PM: 选带烧录滤镜的 profile(如 grayscale+contrast)
    PM->>API: POST activate {vpath, profileId} (X-Token)
    API->>API: 校验 filters 每项在白名单且 value 已 clamp
    API-->>PM: 流 URL(profile 内含 filterSig)
    PM->>TR: GET /api/stream?...profile=… (Range)
    TR->>TR: key 含 f=<filterSig> (不同滤镜组合不同缓存)
    TR->>FF: 原 map/enc 参数 + -vf "eq=…,hue=s=0"(白名单映射)
    FF-->>TR: frag-mp4 流(带滤镜)
    TR->>TR: transcodeOutputIntact 守卫 → 落盘缓存
    TR-->>PM: 206 → Web/Android/外部播放器/下载 均带滤镜(全端一致)
```

### 5.3 Web CSS 预览（P0，唯一例外路径）

```mermaid
sequenceDiagram
    autonumber
    participant U as 用户
    participant FP as FilterPanel.vue
    participant V as <video> 元素

    U->>FP: 打开滤镜面板,拖动 brightness/contrast 滑杆
    FP->>FP: 按 §7.1 表把参数映射为 CSS filter 字符串(客户端纯计算)
    FP->>V: element.style.filter = "brightness(1.2) contrast(1.1)"
    V-->>U: 画面即时变化(零转码、零请求、零落盘)
    FP-->>U: 明示文案"仅本网页预览;手机/外部播放器/下载无效"
    Note over FP,V: 全程无 /api 请求、不写 transcode/、不影响实际文件
    opt P1-3 一键烧录
        U->>FP: 点"应用到烧录"
        FP->>API: 白名单校验后保存为 profile(灰度为预览近似值)
        Note over FP,API: 效果"视觉近似一致",非像素级相同(CSS≠ffmpeg 实现)
    end
```

### 5.4 AI 超分（P1 受控启用 + 降级）

```mermaid
sequenceDiagram
    autonumber
    participant U as 用户/管理员
    participant UI as QualitySettings/QualityMenu
    participant API as /api/quality/superres/*
    participant GATE as 探测闸门
    participant SR as 外部推理 exe(C·exec 双闸门)
    participant TR as transcode.go
    participant CS as transcode/sr/(独立预算)

    U->>UI: admin 开启超分并配置模型
    API->>GATE: 校验 admin + allowSuperRes + 模型 SHA + Vulkan 探测
    alt 缺依赖/无 GPU/校验失败
        GATE-->>UI: available=false, reason="缺模型/无 GPU"
        UI-->>U: 隐藏超分入口,提供"传统锐化"选项
    else 满足
        GATE-->>UI: available=true
        U->>UI: 选 AI 超分档 + 一键生成
        UI->>API: POST superres/generate {vpath, profileId} (X-Token, admin)
        API->>SR: 固定 binaryKey + 白名单参数 + 无 shell + 超时(拆帧→超分→合帧)
        SR-->>API: 进度(SSE) + 产物
        API->>CS: 产物写 transcode/sr/, key 含 sr=ai@model@scale
        Note over CS: 按 superResCacheMB 独立淘汰,超限拒绝
        API-->>UI: 生成完成 → 常规 206 Range 播放(全端受益)
        alt 执行异常/产物损坏
            SR-->>API: 失败
            API-->>UI: "增强未生效,已回退原画/传统锐化",不阻断播放
        end
    end
```

---

## 6. 文件清单及相对路径

> 约定：Go 单测与实现同目录 `*_test.go`；Web 纯逻辑补 `*.test.ts`；Android 单测在 `app/src/test/`。改 `web/` → `npm run build:embed` → `go build`。本轮不改版本号。因前序工具框架未落地，本清单的 profile 部分**自带完整注册表**，不依赖 `tools*.go`。

### 6.1 服务端（新增）

| 文件 | 职责 |
|---|---|
| `server/quality_profile.go` | 枚举与 struct（§4.1）；`ProfileRegistry`（RWMutex + COW）；`LoadProfiles/SaveProfiles`（0600 原子写 + 首次种子 + 从 tools.json 导入 legacy）；CRUD + revision；`toPublicProfile` 脱敏 + 可用性探测；`resolveProfile(id)` 白名单校验；档位参数 clamp。 |
| `server/quality_profile_api.go` | handlers：`handleQualityProfiles/List/Create/Update/Delete/Toggle/Settings/Available/Activate`；错误码；审计埋点；`?tool=&preset=` 兼容别名归一化。 |
| `server/quality_transcode_params.go` | 纯函数：`profileSig/filterSig/srSig` 计算；把 `ClaritySpec/Filters/SuperResSpec` 映射为追加的 ffmpeg 参数片段（`-vf/-s/-b:v/-maxrate`）；key 拼装函数 `buildCacheKeyV4`。可单测、无副作用。 |
| `server/quality_superres.go`（P1） | 依赖/硬件探测（Vulkan + 模型 SHA）；C·exec 双闸门；固定 binaryKey + 白名单参数 + 无 shell + 超时；拆帧→推理→合帧后台任务；`transcode/sr/` 独立预算；降级判定。 |
| `server/quality_profile_test.go` | load/save 往返 + 种子 + T05a 导入；CRUD+revision；脱敏；档位参数/滤镜 clamp 注入拒绝；key 稳定性与“不同 profile 不同 key / v3 旧 key 不变”；可用性闸门矩阵。 |
| `server/quality_transcode_params_test.go` | 参数映射与 sig 计算单测（改参数 sig 变、加滤镜 sig 变、sr 维度影响 key）；白名单上限。 |
| `server/quality_superres_test.go`（P1） | 模型校验/缺失降级；双闸门；注入净化；独立缓存预算。 |

### 6.2 服务端（修改，最小改动）

| 文件 | 改动 |
|---|---|
| `server/transcode.go` | `streamVideo` 增加可选 `profile *QualityProfile` 入参；key 生成按 §4.4 分流 v3/v4；在 `enc.args` 与 `-pix_fmt` 之间追加 profile 参数；缓存落盘路径支持 `sr/` 子目录；**不改**编码器探测/map/完整性守卫/单飞/LRU 语义。 |
| `server/media.go` | `handleStream` 解析 `profile`/`tool+preset` 参数 → `resolveProfile` → `original` 走 `handleRaw`、其余走 `streamVideo(...,profile)`；非法档位 `profile_not_found`。 |
| `server/main.go` | 启动 `LoadProfiles(dataDir)` 注入 `Server`；不存在则写种子。 |
| `server/api.go` | `Server` 增 `profiles *ProfileRegistry`；`nonAdminReadPaths` 加 `GET /api/quality/available`、`nonAdminReadPrefixes` 加 `/api/quality/superres/status`?（按权限裁定：status admin only 则不加）；`nonAdminWritePaths` 加 `POST /api/quality/activate`；`safeAuditQuery` 脱敏新查询键。 |
| `server/routes.go` | 登记 §4.5 全部路由与 access 级别（管理 accessAdmin；available/activate accessUser；superres/* accessAdmin）。 |
| `server/security.go` | `auditActions` 加 `{"/api/quality","画质档位"}`、`{"/api/quality/superres","AI 超分"}`。 |
| `server/config.go` | `Config` 增 `superResCacheMB`（默认 512）；`profiles.json` 不进 config（独立域）。 |
| `server/housekeeping.go` | 周期维护增加 `trimTranscodeCache` 对 `transcode/sr/` 的双预算调用。 |
| `server/quality_usage.go`（新增，P1） | `quality-usage.log` 写/读（activate + superres.run，脱敏，无视频内容/完整 URL）。 |

### 6.3 Web 管理端（新增 / 修改）

| 文件 | 职责/改动 |
|---|---|
| `web/src/api/modules/quality.ts` | fetch 封装：listProfiles/create/update/delete/toggle/settings/available/activate/superresStatus/generate；路径全字面量。 |
| `web/src/lib/qualityFilters.ts` + `.test.ts` | 纯逻辑：§7.1 白名单表（CSS↔ffmpeg 映射 + 区间 clamp）、`paramsToCss/filtersToPreview`、档位 URL 参数拼装；单测覆盖 clamp/映射/表一致性。 |
| `web/src/stores/quality.ts` | Pinia store：available profiles、defaultProfile、currentProfileId、滤镜预览参数、loading、superres 可用性。 |
| `web/src/features/player/QualityMenu.vue` | 播放器“更多”菜单下的清晰度选择入口（原画/720p/480p…），显示 `note`；切档只 emit 新 src。 |
| `web/src/features/player/FilterPanel.vue` | CSS filter 实时预览面板（白名单滑杆/预设），明示“仅本网页预览”；P1-3“应用到烧录”按钮。 |
| `web/src/components/settings/QualitySettings.vue` | admin 设置页：profile CRUD（档位/滤镜白名单/超分开关/模型）、全局开关、`superResCacheMB`；非 admin 只读。 |
| `web/src/features/player/PlayerModal.vue`（修改） | `menuOpen==='more'` 挂 `QualityMenu` + `FilterPanel`；`src` computed 支持 `profile` 参数；**切档不写 `currentTime`**，仅在 src 变更后将播放器 seek 到原进度。 |
| `web/src/features/settings/SettingsView.vue` + `settingsNav.ts`（修改） | 新增“画质增强”分区挂 `QualitySettings.vue`（仅 admin 可编辑）。 |

### 6.4 Android

| 文件 | 职责/改动 |
|---|---|
| `android/app/src/main/java/com/linnaspro/app/player/QualityModels.kt`（新增） | `PublicProfile`/`QualityAvailable`/`ActivateResponse` DTO（与 §4.5 JSON 对齐）+ 白名单/区间常量（与 Web 表同源约定）。 |
| `android/app/src/main/java/com/linnaspro/app/player/QualityMenu.kt`（新增） | 纯逻辑 + Compose 入口：档位列表过滤、切档动作、`note` 文案；**不塞进 `PlayerController.kt`**（守住 ≤1150 行守卫）。 |
| `android/app/src/main/java/com/linnaspro/app/ClientFiles.kt`（修改） | `streamUrl` 增 `profileId` 参数 → `&profile=`；保留 `t`/`force` 语义。 |
| `android/app/src/main/java/com/linnaspro/app/ui/player/PlayerRoot.kt` / `PlayerSheets.kt`（修改） | 挂清晰度选择 sheet；切档换 MediaItem 但**保留播放位置**（seek 到原 position）。 |
| `android/app/src/test/java/com/linnaspro/app/QualityMenuTest.kt`（新增） | 档位过滤/白名单/切档保进度单测；遵守 `TokenUrlTest`（token 不进 URL）、`I18nGuardTest`（文案走 strings.xml）、`PlayerControllerSplitGuardTest`。 |

### 6.5 文档

| 文件 | 职责 |
|---|---|
| `docs/VIDEO_QUALITY_ARCHITECTURE.md` | 本文。 |
| `DATA_BACKUP.md` | 补 `profiles.json`/`quality-usage.log`/`superres/` 纳入备份说明。 |
| `CHANGELOG.md` / `PLAN.md` | 发布时按约定补记录（本轮不改）。 |

---

## 7. 共享知识 / 跨文件约定

### 7.1 白名单滤镜集（CSS ↔ ffmpeg 映射，P0 预览 + P1 烧录共用）

| id | CSS filter（Web 预览） | ffmpeg 参数（服务端烧录） | 合法区间（服务端 clamp） | 一致性说明 |
|---|---|---|---|---|
| `brightness` | `brightness(v)` | `eq=brightness=(v-1)*0.5` | CSS `v∈[0,2]` → ffmpeg `[-0.5,0.5]` | 近似 |
| `contrast` | `contrast(v)` | `eq=contrast=v` | `v∈[0,2]` → ffmpeg `[0,2]` | 近似 |
| `saturate` | `saturate(v)` | `eq=saturation=v` | `v∈[0,2]` → ffmpeg `[0,2]` | 近似 |
| `grayscale` | `grayscale(v)` | `eq=saturation=1-v` | `v∈[0,1]` | 近似（0=原图,1=全灰） |
| `sepia` | `sepia(v)` | `colorchannelmixer` 固定矩阵按 v 混合 | `v∈[0,1]` | 近似（矩阵固定） |
| `hue` | `hue-rotate(Ndeg)` | `hue=h=N` | `N∈[-180,180]°` → ffmpeg `[-180,180]` | 近似（CSS 先行矩阵 ≈ YIQ 旋转；0=中性） |
| `blur` | `blur(Npx)` | `gblur=sigma=N*0.5` | `N∈[0,20]px` → sigma `[0,10]` | **需实测对齐** |
| `vignette` | 径向渐变遮罩（Web 覆盖层，无 CSS filter 等价） | `vignette=angle=v*π/2` | `v∈[0,1]` → angle `[0,π/2]` | 近似（强度映射，0=无暗角） |
| `sharpen` | （无 CSS 等价；仅传统锐化选项） | `unsharp=5:5:amount`，`amount∈[0,2]` | `v∈[0,2]` | 超分默认降级路径 |

- **单一事实来源**：映射表以本节为准；Web `qualityFilters.ts` 与 Go `quality_transcode_params.go` 各持一份常量，加一条**契约单测**核对 id 集合一致（防止漂移）。**（T09 起为 9 种滤镜：新增 `hue`/`vignette`；Web `FILTER_KINDS` 顺序 brightness/contrast/saturate/grayscale/sepia/hue/blur/vignette/sharpen；`paramsToVignette()` 供暗角遮罩预览，Android `player/QualityFilters.kt` 同表）**
- **诚实边界**：CSS filter 与 ffmpeg 滤镜**实现不同，效果是“视觉近似一致”，不是像素级相同**；P1-3 一键烧录文案须写“效果接近预览”，不得承诺“完全一致”。

### 7.2 其他跨文件约定

- **档位命名**：profile id 用稳定 kebab-case（`original`/`720p`/`480p`/`mobile-lite`/`mobile-data`），**发布后不改**（进缓存 key、进 URL）；`original` 不可删除。
- **缓存 key 格式**：v3 = `sha1(abs|mtime|size|v3[|t=])`（默认/老格式/原画，保持不变）；v4 = `sha1(abs|mtime|size|v4|p=id@sig|f=sig|sr=sig[|t=])`（显式档位）。任何影响输出的参数都必须进 key，否则串缓存。
- **诚实文案来源**：`QualityProfile.Note` 是唯一文案源，前端不硬编码“已增强/插帧/已超分”；不可用读 `PublicProfile.Reason`。
- **审计事件名**：管理 `quality.create/update/delete/toggle/configure`（走 `audit.log`）；激活 `quality.activate`、超分 `superres.run`（写 `quality-usage.log`，字段 time/user/ip/profile/client/kind/result，不含视频内容与完整票据 URL）。
- **鉴权头**：写 `X-Token`；GET 用 HttpOnly Cookie `linnas_media`；`?token=` 仅外部播放器只读流兼容；管理 admin only，普通用户只选已启用 + `userUsable` + `clients` 匹配项。
- **路由三处同步**：`routes.go` + `api.go`(nonAdmin 名单) + 前端字面量路径；`route_test.go`/`api_contract_test.go` 会交叉校验，漏一处 `go test ./...` 失败。
- **进度约定**：进度 key 仅 `vpath`；切档换 src 后前端/AAndroid seek 到原 position，**不触发进度保存/清除逻辑**（`playerKit.ts` 的 `shouldSave/shouldClear` 语义不变）。
- **共存**：配置/日志/模型落 `linnaspro-data/`；不新增端口/mDNS/魔数；不写注册表/系统服务/同名自启；防火墙规则名 `LinNasPro`；`coexistence_test.go` 门禁回归。
- **构建**：改 `web/` → `npm run build:embed` → `go build`；Go 1.27 纯标准库、无 CGO；**P0 产物仍单 exe + 内嵌 UI**；超分外挂仅 P1 且默认关。
- **测试约定**：`go test ./...`（含 race）、`npm run test`（Vitest）、Android `:app:testDebugUnitTest`；动到鉴权/路由/转码/缓存必须补对应 `*_test.go`；Web 纯逻辑补 `.test.ts`。

---

## 8. 任务列表（按依赖顺序）

> 顶层 T01–T05 为 **P0 主线**（P0-6 作为前置决策任务 T01）；T06–T09 为 P1/P2（AI 超分 T07 **已由用户 Q8 决定不启动**，保留设计作为 P2 备选、不实现）。任务已按功能模块分组，每个任务含多个相关文件，配置/入口集中在 T01/T02。

### 8.1 任务表

| 任务ID | 标题 | 涉及文件 | 依赖 | 优先级 | 验收要点 |
|---|---|---|---|---|---|
| **T01** | ★P0-6 超分路径调研与代价评估（前置决策） | `docs/VIDEO_QUALITY_ARCHITECTURE.md`（本文 §3） | — | **P0（决策）** | 交付 4 路径对比 + 量化代价 + 推荐（路径②，离线预生成）+ 降级/双闸门方案；用户已据此拍板 Q8/Q9（Q8=不做超分，用传统锐化）；不实现超分代码。 |
| **T02** | 统一 profile 模型 + 配置落盘 + 注册表 + 安全闸门（P0-1/P0-5 配置部分） | `server/quality_profile.go`、`server/quality_profile_test.go`、`server/api.go`、`server/routes.go`、`server/audit.go` | T01（取其超分维度占位结论） | **P0** | Load/Save 往返 + 种子 + T05a legacy 导入；CRUD+revision admin only；脱敏（非 admin 无敏感字段）；档位参数/滤镜 clamp 注入拒绝；路由三处同步使 `route_test.go`/`api_contract_test.go` 通过；与 T05a `mobile-lite/data` 兼容。**（2026-12-18 已实现；审查收口：brightness/contrast 域 0–2.0、损坏 profiles.json 恢复即重写、`quality-usage.log` 串行化 + 10MB 轮转、停用默认档位回落 `original`）** |
| **T03** | 转码管线参数化 + 缓存 key 扩展（P0-3） | `server/quality_transcode_params.go`(+Test)、`server/transcode.go`、`server/media.go`、`server/quality_profile_test.go` | T02 | **P0** | v3 旧 key 不变（老格式/原画零回退）；v4 key 含 profile/filter/sr 维度且不同档位不串；`profileSig` 随参数变更而变；硬编优先+libx264 回退、map/字幕/完整性守卫保持；原画仍走 `handleRaw` 零 ffmpeg。**（2026-12-18 已实现；审查收口：滤镜映射与 Web 预览对齐 brightness `(v-1)*0.5` / grayscale `eq=saturation=1-v` / blur `gblur=sigma=v*0.5`、scale `force_divisible_by=2`、`qualityMappingVersion=m2` 进 `profileSig` 令缓存失效）** |
| **T04** | 手动切档闭环 Web + Android（P0-2） | `web/src/api/modules/quality.ts`、`web/src/stores/quality.ts`、`web/src/features/player/QualityMenu.vue`、`web/src/features/player/PlayerModal.vue`(改)、`android/.../player/QualityModels.kt`、`QualityMenu.kt`、`ClientFiles.kt`(改)、`ui/player/PlayerRoot.kt`(改)、`QualityMenuTest.kt` | T02,T03 | **P0** | Web/Android 均可切原画/720p/480p；切档后 Range/拖动/进度正常且**不重置**；弱网切低档码率可观测下降；不同档位缓存不串；Android 守住 `PlayerControllerSplitGuardTest`/`TokenUrlTest`/`I18nGuardTest`。**（2026-12-18 已实现：Web `QualityMenu` + `PlayerModal` 切档保位置/失败回退；Android `player/QualityModels.kt` `QualityMenu.kt` + `ClientFiles.streamUrl(profileId)`（带 `client=android`）+ 竖/横屏 sheet；单测均通过。审查收口：Android `qualityProfileNeedsPipeline()` 判定、显式 `original` 覆盖默认档、换集重置档位、切档保 `playWhenReady`、档位加载 `qualityLoading` 去重与 `playbackKey` 校验）** |
| **T05** | Web CSS 预览滤镜 + 诚实文案 + 共存验收（P0-4/P0-5/P0-7） | `web/src/lib/qualityFilters.ts`(+Test)、`web/src/features/player/FilterPanel.vue`、`PlayerModal.vue`(改)、`web/src/components/settings/QualitySettings.vue`、`SettingsView.vue`/`settingsNav.ts`(改) | T02 | **P0** | 白名单滤镜即时预览、不落盘、无 `/api` 写请求；明示“仅本网页预览，手机/外部播放器/下载无效”；文案不虚假承诺；公开分享页无入口；非 admin 无编辑入口；`COEXISTENCE §8` 全通过；`npm run build:embed`+`go build` 通过，产物单 exe。**（2026-12-18 已实现：`FilterPanel.vue` 6 项滑杆实时 CSS 预览（无 `/api` 调用、明示仅本网页）、`QualitySettings.vue` admin CRUD/toggle/设置 + 非 admin 只读、`settingsNav` 画质增强分区；Web 单测 104 文件 773 例全绿。审查收口：默认档位下拉禁用已停用档、direct 模式禁用并清空滤镜、修 `PlayerModal.vue` CSS 语法）** |
| **T06** | 服务端滤镜烧录（P1-1 / P1-3 基础） | `server/quality_transcode_params.go`(+Test)、`server/transcode.go`(-vf 追加)、`web/src/features/player/FilterPanel.vue`(一键烧录)、`web/src/components/settings/QualitySettings.vue` | T03,T05 | **P1** | 白名单滤镜写进输出，Web/Android/外部播放器/下载一致；缓存 key 含 filterSig；预览参数经白名单校验后保存；文案“接近预览”不承诺像素一致；首次转码有提示。**（已完成 2026-12-18 2.0.2：`POST /api/quality/filters/apply` + Web 滤镜面板预设/滑杆 + 「应用到播放」）** |
| **T07** | AI 超分受控落地（P1-2，**已决定不启动**，保留设计作 P2 备选） | `server/quality_superres.go`(+Test)、`server/quality_usage.go`、`server/config.go`、`server/housekeeping.go`、`web/src/components/settings/QualitySettings.vue`(超分区) | —（Q8 已定不做，本轮不实现） | **不启动（原 P1 设计留档）** | 用户 Q8 决定不做 AI 超分，改用传统锐化（纯 ffmpeg，P0 保留）。本行设计仅作为 P2 备选留档、不实现。若未来重启：不满足依赖/硬件自动隐藏并说明；双闸门+固定 binaryKey+无 shell+模型 SHA 校验；可回退传统锐化/原画；不拖累主程序启动与普通播放；`superResCacheMB` 独立预算、输出分辨率上限；任何失败不阻断播放。 |
| **T08** | 档位记忆 + 弱网建议 + 深链携带档位（P1-4/P1-5） | `web/src/stores/quality.ts`、`web/src/lib/networkQuality.ts`、`web/src/features/player/NetworkSuggestBanner.vue`、`web/src/features/player/PlayerModal.vue`、`web/src/features/media/MediaView.vue`、`android/.../player/QualityMenu.kt`、`android/.../PlayerController.kt`、`server/quality_profile_api.go`(深链归一化)、`ClientFiles.kt`(改) | T04 | **P1（可选）** | 记住上次档位（Web localStorage `linnas.quality.lastProfile` / Android `PREF_QUALITY_PROFILE`，不跨端强一致）；弱网（Web `navigator.connection`/RTT、Android Telephony/ConnectivityManager 蜂窝）仅提示需用户确认、**不自动切档**；深链 `?play=&profile=`/`profile` 查询参数携带档位（`auto`/`default` 归一为空、`server.resolveStreamProfile` 统一 trim+小写），票据只读/单 vpath 约束不变。**（2026-12-18 已完成）** |
| **T09** | P2 增强（更多档位 / 滤镜组合预设；模型管理仅备选） | `server/quality_profile.go`、`server/quality_transcode_params.go`、`web/src/lib/qualityFilters.ts`、`web/src/components/settings/QualitySettings.vue`、`android/.../player/QualityFilters.kt` | T06 | **P2（可选）** | 自定义档位仍在白名单/上限内；滤镜组合仍由白名单构成、效果可预期；模型管理属 AI 超分（T07 未启动）的备选，当前不实现。**（2026-12-18 已完成：服务端/Web/Android 滤镜白名单新增 `hue`+`vignette`，种子预设扩充到 14 个（新增 preset-cool/sunset/dream/noir/vintage，profiles.json 版本 3 自动补齐），Android 播放器新增滤镜面板与 `/api/quality/filters/apply` 烧录）** |

### 8.2 任务依赖图

```mermaid
graph LR
    T01["T01 ★P0-6 超分调研<br/>前置决策"] --> T02["T02 统一 profile 模型<br/>+注册表+闸门 P0-1/5"]
    T02 --> T03["T03 转码参数化+key<br/>P0-3"]
    T02 --> T04["T04 手动切档 Web+Android<br/>P0-2"]
    T03 --> T04
    T02 --> T05["T05 Web CSS 预览<br/>+文案+共存 P0-4/5/7"]
    T03 --> T06["T06 服务端滤镜烧录<br/>P1-1/3"]
    T05 --> T06
    T04 --> T08["T08 档位记忆+弱网建议<br/>+深链 P1-4/5"]
    T06 --> T09["T09 P2 增强<br/>(模型管理仅备选)"]
    T07["T07 AI 超分<br/>Q8 已定不启动<br/>(P2 备选,不实现)"]

    classDef p0 fill:#e8f5e9,stroke:#2e7d32;
    classDef dec fill:#fff9c4,stroke:#f9a825;
    classDef p1 fill:#e3f2fd,stroke:#1565c0;
    classDef opt fill:#fff4e5,stroke:#f5a524;
    class T02,T03,T04,T05 p0;
    class T01 dec;
    class T06,T08 p1;
    class T07,T09 opt;
```

> **依赖说明**：T01 是决策前置（本轮已交付结论，用户已拍板 Q8/Q9——**Q8 决定不做 AI 超分，T07 不启动**，仅保留设计作 P2 备选）；T02–T05 是 P0 主线，全部守住“零新增依赖 + 单 exe + 共存”；T06 之后进入 P1；T09 为 P2 可选、不再依赖 T07。**T04 与 T05 均只依赖 T02/T03，可并行实现。**

---

## 9. 依赖包列表

### 9.1 P0 路径：零新增运行时依赖（硬约束）

- **服务端**：仅 Go 标准库（`net/http`、`encoding/json`、`crypto/sha1`、`crypto/sha256`、`os`、`sync`、`net`、`strconv`、`sort`、`path/filepath`）；复用现有 ffmpeg（硬编/libx264）+ `transcode/` 缓存 + `modernc.org/sqlite`；**无 CGO、无模型、无新框架**。产物仍为单 exe + `//go:embed` UI。
- **Web**：复用 Vue 3 + Pinia + fetch 封装 + 自研组件库；CSS filter 是浏览器原生能力，**无新 npm 包**。
- **Android**：复用 Kotlin + OkHttp + Media3/ExoPlayer + Compose；**无新依赖**。
- **测试**：复用 `go test`（含 `-race`）、Vitest、现有守卫测试体系。

### 9.2 AI 超分（P1，破例引入的依赖，严格隔离、默认关）

| 依赖 | 来源 | 体积 | 引入条件 |
|---|---|---|---|
| `realesrgan-ncnn-vulkan` Windows 便携包（含 ncnn/Vulkan 运行库） | GitHub release v0.2.5.0 | ≈43.4 MiB（实测） | 仅 P1-2 且用户拍板 Q8；落 `linnaspro-data/superres/bin/` |
| ncnn 模型（如 `realesr-animevideov3` / `realesrgan-x4plus`） | 官方 release | 2.4–4.7 MB（实测）/ x4plus 数十 MB（需实测） | 按需下载 + SHA-256 校验；落 `superres/models/` |
| Vulkan 运行时 | 用户机器通常已随显卡驱动提供 | — | 探测不到则禁用超分、不影响主程序 |

> **红线**：上述依赖**绝不成为主程序启动/普通播放的前置条件**；缺任一依赖时主程序照常启动，仅超分入口隐藏并说明原因。Go 侧不引入 cgo、不引入 ONNX Runtime 绑定（路径④本轮不采用）。

---

## 10. 风险与缓解

| # | 风险 | 缓解 |
|---|---|---|
| 1 | **破例代价超预期**（超分比预估更慢/更吃资源/核显不可用） | §3 量化代价已透明（标注“需实测”）；P0 不含超分；P1-2 单独立项、默认关、硬件探测不满足即隐藏；先在目标机器做 PoC 实测再决定是否全量投入。 |
| 2 | **切档缓存串**（不同档位/滤镜输出混用） | 缓存 key 强制含 `profile.ID@sig`/`filterSig`/`srSig`；契约单测断言“不同 profile 不同 key、改参数 sig 变、v3 旧 key 不变”；切档后比对产物；单飞按 key 隔离。 |
| 3 | **AI 超分拖垮主程序 / 缓存耗尽** | 独立后端 + 默认关 + 超时 + `acquireIOSlot` 复用限并发；产物写 `transcode/sr/` 独立 `superResCacheMB` 预算 + 输出分辨率/倍数硬上限；主程序启动不加载模型；任何异常回退原画不阻断。 |
| 4 | **Web 预览覆盖误导用户**（以为手机/下载也变） | `FilterPanel` 明示“仅本网页预览，手机/外部播放器/下载无效”；不写 `/api`、不落盘可被测试验证；P1-3 烧录文案“接近预览、非像素一致”。 |
| 5 | **共存冲突 / 单 exe 回归** | 配置/日志/模型全落 `linnaspro-data/`；不新增端口/mDNS/魔数/注册表/自启；`coexistence_test.go` 门禁；P0 产物单 exe 内嵌 UI；P1 超分外挂可选且不影响主程序。 |
| 6 | **首播延迟**（低码率档对 MP4 新增转码 + seek 每点一份缓存） | 复用现成单飞（同 key 多设备合并）+ 硬编优先 + `veryfast`；不预转码全库（避免 CPU 峰值）；UI 诚实提示“首次转码稍慢，之后秒开”；`acquireIOSlot` 限制并发转码；后续可评估“整片预生成 + Range 直出”优化 seek 缓存膨胀（P2）。 |
| 7 | **前序工具框架未落地导致衔接落空** | 本设计自带 `ProfileRegistry`（同款 COW+闸门），P0 不依赖 `tools*.go`；预留 `?tool=&preset=` 别名归一化 + T05a legacy 导入；若工具框架后续实现，`profiles.json` 为其档位唯一权威、通过 id 引用，不产生第二套。 |
| 8 | **鉴权/注入后门** | 白名单枚举 + 无 shell + 无任意路径 + admin 管理 + 普通用户只选已启用；超分固定 binaryKey + 双闸门 + 参数净化；注入单测覆盖 `--`/元字符/路径穿越/越界档位；公开分享页无入口。 |
| 9 | **切档进度被重置** | 进度 key 仅 `vpath`、与 profile 无关（架构级保证）；切档只换 src 并把播放器 seek 到原 `currentTime`/`position`，不触发 `shouldSave/shouldClear`；Web/Android 均加断言。 |

---

## 11. 待明确事项

### 11.1 Q1~Q7 结论（逐条，不留空）

| 问题 | 结论 |
|---|---|
| **Q1** transcode.go 参数化与缓存 key 最小改法 / 零回退 | 只在 `streamVideo` 加可选 `profile` 入参 + key 分流两处开口：v3 旧 key（原画/老格式/无 profile）**完全不变**，v4 新 key（显式档位）含 `p/f/sr` 维度；参数在 `enc.args` 与 `-pix_fmt` 之间追加，编码器探测/map/字幕/完整性守卫/单飞/LRU 全部不改。原画走 `handleRaw` 零 ffmpeg；v3/v4 两条并存互不污染。 |
| **Q2** 低码率档首播延迟 / CPU 控制 | 复用现成单飞（同 key 多设备合并）+ 硬编优先 + `veryfast` + `acquireIOSlot` 限并发；**不预转码全库**；UI 提示“首次稍慢，之后秒开”；同文件多档位各用独立 key（并行但受限流约束）；seek 每点一份缓存由 LRU 兜底，P2 可评估“整片预生成 + Range 直出”。 |
| **Q3** AI 超分真实路径 + 量化代价 + 推荐 | 四路径对比见 §3.2。**推荐路径②**（外部 `realesrgan-ncnn-vulkan` exe + 模型，离线整片预生成）；便携包 ≈43.4 MiB、模型 2.4–4.7 MB（x4plus 数十 MB 需实测）、需 Vulkan GPU、1080p→4K 耗时需实测（量级数分钟~数十分钟/分钟片）；大概率不再是单 exe。ffmpeg dnn_processing（路径①）无 ONNX 后端、模型不对、首次推理极慢，**不推荐**；仅本机侧（③）不满足全端一致，不采用；ONNX 侧车（④）工程量大，P2 储备。 |
| **Q4** 外部 exe 双闸门 + 模型校验/降级 | C·exec 同款双闸门（admin + `allowSuperRes` 全局开关）+ 硬件探测第三闸门；固定 `binaryKey`（服务端解析路径，绝不接 Web 路径）；白名单参数 + 无 shell + 逐项净化 + 超时；`manifest.json` 记录 SHA-256/size/version，启用与执行前校验，缺失/损坏 → `superres_unavailable` → 降级；审计写 `quality-usage.log`（脱敏）。 |
| **Q5** profiles.json vs tools.json + T05a 迁移 | **独立 `linnaspro-data/profiles.json` 为唯一权威档位表**，不塞 tools.json（工具域 vs 档位域分离）；T05a `TranscodePreset` 字段原样迁入 `ClaritySpec`；两者用 profile id 引用；首次加载从 `tools.json` 的 `mobile-smooth.presets` 导入 `mobile-lite/data`（`origin:tool-import`），无 tools.json 用种子；旧 `?tool=&preset=` 保留别名归一化一个版本周期。P0 不依赖工具框架是否落地。 |
| **Q6** CSS ↔ ffmpeg 映射 / 预览烧录一致性 | §7.1 白名单表（brightness/contrast/saturate/grayscale/sepia/hue/blur/vignette/sharpen）给出 CSS 函数、ffmpeg 参数、clamp 区间；Web 与 Go 各持常量 + 契约单测核对 id 集合；效果是**视觉近似一致、非像素级相同**，P1-3 文案写“接近预览”。 |
| **Q7** 防止超分耗尽 transcodeCacheMB | 超分产物写 `transcode/sr/`，受独立 `superResCacheMB`（默认 512MB）预算，`trimTranscodeCache` 扩展为双目录双预算淘汰；输出分辨率/倍数硬上限（`≤3840`、`scale≤4`）；首次生成需显式确认 + 进度；超限拒绝生成并提示清理。 |

### 11.2 Q8~Q11 用户决策（已拍板）

- **Q8【已决策：不做 AI 超分】**：用户看过 §3 代价清单后，选择**先不做 AI 超分，改用传统锐化**（纯 ffmpeg、零新依赖、快）。故 **P1-2 / T07 不启动**，§3 调研结论与超分设计仅保留为 **P2 备选、不实现**；P0 的传统锐化轻量增强正常保留。不再有“外挂模型 + 引擎、不再是单 exe”的代价。
- **Q9【已确定，按架构建议】**：最低硬件门槛为**独显 / Vulkan 实测达标才启用**（与 §3.4 探测闸门现有设计一致）。因 Q8 已定不做超分，本条无当前实现动作，仅作为 P2 备选启用时的门槛约定；探测逻辑不需改动。
- **Q10【已确定，按架构建议】**：默认档位 **默认 `original` 保画质**（与 `settings.defaultProfile=original` 种子一致，零开销、无回退风险）。档位记忆（T08）仍为 P1 可选，不动。
- **Q11【沿用白名单预设，P2-3 可选细化】**：用户未特指预设集，沿用 §7.1 白名单表 + “预设为白名单值组合”的设计即可；`FilterPanel.vue` 提供基础参数滑杆（可附少量黑白/高对比等白名单组合预设），非阻塞项，P2-3 可再细化。

---

> **本轮交付边界**：P0-6 决策项（§3）已交付；Q8~Q11 已拍板——**Q8 决定不做 AI 超分（用传统锐化），T07 不启动**，超分设计仅留作 P2 备选、不实现。P0（T02–T05）按计划实现，全部守住零新增依赖 + 单 exe + 共存；主程序不引入任何超分依赖，传统锐化走纯 ffmpeg。
