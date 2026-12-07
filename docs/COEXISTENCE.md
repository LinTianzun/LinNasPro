# 与上游 LinNAS 共存规范（Coexistence）

> 状态：**Accepted**（2026-11-28） ｜ 适用：Windows 服务端、Android 客户端、Web 管理端、`scripts/`、发布包
> 关联：[REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md) · [ARCHITECTURE.md](ARCHITECTURE.md) · [RELEASING.md](../RELEASING.md)

---

## 0. 一句话规则

**LinNasPro 与 LinNAS 必须能在同一台机器、同一个局域网、同一个用户账户下同时运行，互不干扰。**
任何一侧的安装、启动、升级、卸载、开机自启、防火墙放行、局域网发现，都不得改变另一侧的可运行状态。

这条规则优先级高于「向后兼容」和「开发方便」：出现冲突时，改 LinNasPro，不动 LinNAS。

---

## 1. 为什么需要这份规范

LinNasPro 是 [LinNAS](https://github.com/LinTianzun/LinNAS) 的重构版本，大量标识沿用了上游：

- 默认 HTTP 端口 `52700`、发现端口 `52701`；
- 局域网发现魔数 `LINNAS_DISCOVER`、mDNS 服务类型 `_linnas._tcp.`；
- 数据目录 `linnas-data`、环境变量 `LINNAS_DATA`；
- 托盘图标与 Android 启动图标。

重构期间这些「沿用」是合理的（减少迁移摩擦），但一旦两者要并存，它们就变成了**冲突源**：

| 冲突 | 后果 |
|---|---|
| 端口相同 | 后启动的一方 `bind` 失败直接退出；或 Android 自动发现连到错误的服务端 |
| 发现魔数 / mDNS 类型相同 | 手机同时看到两台「LinNAS」，用户无法分辨，可能把文件传到错误的一侧 |
| 数据目录同名 | 若两个 exe 落在同一父目录，会互相覆盖 `config.json` / `users.json` / `index.db`，造成**不可逆的数据损坏** |
| 自启脚本同名 | 开机只拉起其中一个（后写的覆盖先写的），且互相「自愈」会把路径改到对方 |
| 图标相同 | 托盘 / 桌面 / 手机桌面无法区分，误操作概率极高 |

因此需要一份**显式的身份隔离约定**，而不是靠「记得改一下」。

---

## 2. 硬性约束

| 编号 | 约束 | 违反示例 |
|---|---|---|
| **C1** | 不得写入、删除、重命名 LinNAS 的任何文件或目录 | 把 `linnas-data/` 当自己的数据目录 |
| **C2** | 不得监听 LinNAS 已占用的端口，也不得假定某个端口「空闲」就抢占 | 默认端口仍为 `52700` |
| **C3** | 不得广播 LinNAS 的服务类型 / 发现魔数 | mDNS 仍为 `_linnas._tcp.` |
| **C4** | 不得覆盖 LinNAS 的开机自启项、计划任务、防火墙规则 | 自启脚本同名 |
| **C5** | 不得复用 LinNAS 的图标、产品名、包名 | 托盘 / 启动图标相同 |
| **C6** | 不得改动系统级共享状态（同名注册表键、同名 Windows 服务） | 注册 `LinNAS` 服务名 |

> 允许的「单向兼容」：LinNasPro **可以读取**旧版 LinNAS / 旧版 LinNasPro 遗留的数据目录与自启脚本（见 §5），但只做「迁移到自己的身份」，不做「改写对方的身份」。

---

## 3. 身份隔离表

| 维度 | LinNAS（上游） | LinNasPro | 代码位置 |
|---|---|---|---|
| HTTP 默认端口 | `52700` | **`52780`** | `server/config.go` `DefaultPort` |
| 局域网发现 UDP 端口 | `52701` | **`52781`** | `server/pair.go` `discoveryPort` |
| HTTPS 端口（可选） | （无） | **`52782`**（`DefaultPort + 2`） | `server/tls.go` `DefaultTLSPort` |
| 发现请求魔数 | `LINNAS_DISCOVER` | **`LINNASPRO_DISCOVER`** | `server/pair.go` `discoveryMagic` |
| mDNS 服务类型 | `_linnas._tcp.` | **`_linnaspro._tcp.`** | `server/mdns.go` `mdnsServiceType` |
| mDNS 实例名 | `LinNAS-<host>` | `LinNasPro-<host>` | `server/mdns.go` |
| 数据目录 | `linnas-data/` | **`linnaspro-data/`** | `server/main.go` `resolveDataDir` |
| 数据目录环境变量 | `LINNAS_DATA` | **`LINNASPRO_DATA`**（优先），`LINNAS_DATA` 兜底 | `server/main.go` |
| 运行日志 | `linnas-data/linnas.log` | `linnaspro-data/linnaspro.log` | `server/main.go` |
| 开机自启脚本 | `linNas-autostart.vbs` | `linNasPro-autostart.vbs` | `server/autostart.go` `autostartFileName` |
| 服务端产物名 | `linNas-server.exe` | `linNasPro-server.exe` | `scripts/release.ps1` |
| Android 包名 | 上游包名 | `com.linnaspro.app` | `android/app/build.gradle.kts` |
| Android 图标 | 上游图标 | 「深蓝斗篷少女」立绘（位图，浅蓝底 `#95B2D4`） | `res/mipmap-*/ic_launcher.png` + `ic_launcher_foreground.png` |
| 托盘图标 | 上游图标 | 琥珀色圆角方块「双盘位」 | `server/assets/linNasPro.ico` |
| 主色调（图标） | 蓝色系 | **琥珀 `#F5A524`** + 深墨 `#0B1220` | `res/values/colors.xml` `ic_accent` |

> 端口段选择理由：`52780 / 52781` 与上游 `52700 / 52701` 保持「相邻可记」（Pro = +80），同时留出 `52702–52779` 供上游未来扩展，不会撞车。

---

## 4. 端口

### 4.1 分配

| 端口 | 协议 | 用途 | 可否自定义 |
|---|---|---|---|
| `52780` | TCP | Web UI / REST API / WebDAV / 媒体流 | 是（`config.json` 的 `port`，或设置页） |
| `52781` | UDP | 局域网发现（探测 + 每 3s 广播） | 否（编译期常量） |
| `52782` | TCP | HTTPS（自签证书，仅 `tlsEnabled=true` 时监听） | 是（`config.json` 的 `tlsPort`） |

### 4.2 启动前自检（要求）

服务端启动时若 `bind` 失败，必须打印**可操作的**错误，而不是裸 `listen tcp :52780: bind: Only one usage of each socket address...`：

```
端口 52780 已被占用（可能另一个 LinNasPro 实例正在运行，或被其他程序占用）。
  1) 在 linnaspro-data/config.json 里把 "port" 改成其他端口后重启；
  2) 或先关闭占用该端口的进程：netstat -ano | findstr :52780
```

### 4.3 与 LinNAS 共存时的端口建议

| 场景 | LinNAS | LinNasPro |
|---|---|---|
| 同机并存（推荐） | `52700` | `52780` |
| 同机 + 副实例灰度 | `52700` | `52790`（`LINNASPRO_DATA` 指向独立目录 + `LINNAS_NO_AUTOSTART=1`） |

> 灰度副实例必须同时设置 `LINNAS_NO_AUTOSTART=1`，否则会抢占正式实例的开机自启项。

---

## 5. 数据目录与迁移

### 5.1 解析顺序

```
1. LINNASPRO_DATA             ← 新变量，最高优先级
2. LINNAS_DATA                ← 旧变量，保留兼容
3. <exe 所在目录>/linnaspro-data   ← 新默认
4. <exe 所在目录>/linnas-data      ← 仅当 3 不存在且 4 存在时沿用（旧版升级）
```

第 4 条保证**已部署的旧版本升级后不会「看起来数据丢了」**；全新安装一律落在 `linnaspro-data/`，因此不会碰到同父目录下的 LinNAS。

### 5.2 迁移步骤（旧版 LinNasPro → 新版）

```powershell
# 1) 停服务（托盘 → 退出）
# 2) 复制而不是移动，先保留回滚能力
Copy-Item -Recurse server\linnas-data server\linnaspro-data
# 3) 启动新版本，确认设置 / 用户 / 索引都在
# 4) 观察一天后删除旧目录
```

也可以直接跑 `scripts/backup-data.ps1` 做一次 v2 备份再恢复（见 [DATA_BACKUP.md](../DATA_BACKUP.md)）。

### 5.3 脚本同步

`scripts/backup-data.ps1`、`scripts/restore-data.ps1` 的目录解析必须与 §5.1 保持一致（`LINNASPRO_DATA` → `LINNAS_DATA` → `linnaspro-data` → `linnas-data`），否则会出现「备份了空目录」。

---

## 6. 图标与品牌

图标是用户区分两套系统的**第一道也是最后一道防线**，必须一眼可分，不能只靠文字。

### 6.1 设计约束

| 约束 | 说明 |
|---|---|
| 形状差异 | 不复用上游的「圆形 + 对勾」轮廓；LinNasPro 用**六边形 / 圆角方块** |
| 颜色差异 | 主色琥珀 `#F5A524`，底色深墨 `#0B1220`；不使用上游的蓝色主色 |
| 小尺寸可读 | 16×16（托盘）与 48×48（手机桌面）下轮廓仍可辨认，因此内部元素只保留 2–3 个粗块 |
| 主题一致性 | 琥珀色同时存在于 Android 语义色（`@color/amber`）与 Web 设计令牌中，不是凭空新增的颜色 |

### 6.2 托盘图标（Windows）

- 文件：`server/assets/linNasPro.ico`，内嵌进 exe（`server/icon_windows.go` `//go:embed`）；
- 多尺寸：16 / 24 / 32 / 48 / 64 / 128，条目为**未压缩 DIB（BMP）**而非 PNG 压缩；
- 为什么不用 PNG 压缩：托盘通过 `getlantern/systray` → Win32 `LoadImage(LR_LOADFROMFILE)` 加载，`LoadImage` 对 PNG 压缩条目的支持不可靠，DIB 条目在所有 Windows 版本都可用；
- 生成器：`go run ./tools/genicons -out assets/linNasPro.ico`（在 `server/` 目录下执行，纯标准库，无外部依赖）；加 `-png preview.png` 可导出一张 256×256 预览图；
- **修改后必须重新编译 exe**，托盘图标是编译期内嵌的；
- 回归保护：`server/icon_windows_test.go` 用与托盘库相同的 `LoadImage` 调用链验证图标可加载（否则任务栏会静默显示空白）。

### 6.3 Android 启动图标

- 图形：**「深蓝斗篷少女」立绘**（用户提供的位图），浅蓝底 `#95B2D4`。与上游 LinNAS 的「蓝色圆形 + 对勾」在形象、配色、构图上都完全不同，满足 §6 的「一眼可分」；
- 传统图标：`android/app/src/main/res/mipmap-{m,h,xh,xxh,xxxh}dpi/ic_launcher.png`（48/72/96/144/192px，`AndroidManifest.xml` 的 `android:icon` 引用它）与同目录 `ic_launcher_round.png`（`android:roundIcon`）；
- 自适应图标：`mipmap-anydpi-v26/ic_launcher.xml` + `ic_launcher_round.xml`，前景是 `mipmap-*/ic_launcher_foreground.png`（108dp 满出血方形），背景色 `@color/ic_bg`；
- `ic_bg` 由 `design/tokens.json` 的 `androidOnly.ic_bg` 经 `scripts/gen-tokens.mjs` 生成，**不要手改 `colors.xml`**；
- 换图时五个密度目录（传统图 + 前景图）必须一起换，否则不同系统版本会看到两个不同的图标。

### 6.4 不允许的做法

- ❌ 只在图标上加一个很小的「Pro」角标就当作区分（小尺寸下完全看不见）；
- ❌ 沿用上游图标仅改色调（轮廓相同，弱视 / 色觉障碍用户无法区分）；
- ❌ 在托盘 tooltip / 通知标题里只写「LinNAS」（应为「LinNasPro」）。

---

## 7. 局域网发现

| 项 | LinNAS | LinNasPro |
|---|---|---|
| UDP 探测端口 | `52701` | `52781` |
| 请求魔数 | `LINNAS_DISCOVER` | `LINNASPRO_DISCOVER` |
| mDNS 类型 | `_linnas._tcp.` | `_linnaspro._tcp.` |

**单向兼容策略**：服务端在 `52781` 上同时接受 `LINNASPRO_DISCOVER`（新）与 `LINNAS_DISCOVER`（旧）两种探测，但**广播时只用新魔数**。这样旧版 Android 客户端手动升级服务端后仍能发现，而新版客户端不会误认 LinNAS。

Android 侧必须同步改 `Discovery.kt`（`DISCOVERY_PORT`、`MAGIC`、默认端口）与 `MdnsDiscovery.kt`（`SERVICE_TYPE`）；**两端版本要成对发布**，否则自动发现会失效（手动输入 IP 仍然可用，属于可接受的降级）。

---

## 8. 验收清单（每次发布前）

在**已运行 LinNAS 的机器**上执行：

- [ ] 启动 LinNasPro，LinNAS 的 Web 界面仍可访问、文件读写正常
- [ ] 两端 `netstat -ano | findstr "52700 52701 52780 52781"` 各自独占自己的端口
- [ ] 手机同时打开 LinNAS 与 LinNasPro App，自动发现各只看到一台，名称可区分
- [ ] 任务栏托盘同时存在两个图标，形状/颜色一眼可分
- [ ] 手机桌面两个图标一眼可分
- [ ] 开机重启后两个服务都被拉起（自启脚本互不覆盖）
- [ ] 卸载 / 删除 LinNasPro 目录后，LinNAS 的数据目录与自启项完好无损
- [ ] `scripts/backup-data.ps1` 备份的是 `linnaspro-data/`，不是 `linnas-data/`

---

## 9. 后续待办

| 项 | 说明 | 状态 |
|---|---|---|
| 端口隔离 `52780 / 52781` | 服务端常量 + Android 客户端 + 文档同步 | ✅ 2026-11-28 |
| 发现魔数 / mDNS 类型隔离 | 含旧魔数应答兼容 | ✅ 2026-11-28 |
| 数据目录 `linnaspro-data` + 旧目录兜底 | 含脚本同步 | ✅ 2026-11-28 |
| 托盘图标重绘（琥珀机架） | `server/assets/linNasPro.ico` | ✅ 2026-11-28 |
| Android 图标重绘（琥珀六边形） | 传统 + 自适应两套 | ✅ 2026-11-28 |
| 端口占用可操作报错 | 见 §4.2；`main.go` 监听失败时输出端口、占用原因与退出旧进程指引，托盘 / 静默模式弹窗 | ✅ 2026-11-27 |
| 防火墙规则名隔离 | 若后续加入自动放行，规则名须为 `LinNasPro` | ⏳ 待做 |
| 发布检查脚本自动化 | 把 §8 做成 `scripts/check-coexistence.ps1`(静态隔离核对 + Go 共存单测 + 可选 `-ProbePorts` 端口探测) | ✅ 2026-12-06 |
