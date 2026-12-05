# 项目整体审查（2026-12-05）

> 基线：main @ `cee9a0c`（Web 2.3.7 / 服务端 1.18.23 / Android 1.9.70 vc172）。工作区干净（仅本地预览残留未跟踪）。
> 性质：**只读审查**，未修改任何源码。方法：三端子代理并行代码扫描（服务端 / Web / Android）+ 主会话独立验证（`go vet`、`go test ./...` 全绿、共存测试通过、`vue-tsc` 通过、Android 单测 BUILD SUCCESSFUL）+ 与上轮 [PROJECT_REVIEW_2026-12-04.md](PROJECT_REVIEW_2026-12-04.md) 交叉核对。

## 0. 一句话结论

**当前健康度良好，无 P0。** 上轮 3 个 P0（上传 Exclude 校验、分享隐藏目录、保险箱系列迁移丢数据）均已在 main 修复且带回归测试；本轮合入的高级感改造（Web L0–L4）、SSE 任务流、保险箱免重登等改动正确性与安全性达标。剩余欠账集中在：**Android 三个上轮 P1 至今未修**、**服务端保险箱会话每请求落盘的 IO 放大**、**工程卫生（CI 漏洞扫描、文档版本漂移、约百处静默吞错中的状态落盘类）**。

## 1. 独立验证结果（主会话实测）

| 验证项 | 结果 |
|---|---|
| `go vet ./...`（server/） | 通过 |
| `go test ./... -count=1`（server/） | 通过，无失败用例 |
| 共存约束测试（端口 / mDNS / 数据目录 / 图标） | 通过 |
| `vue-tsc --noEmit`（web/） | 通过 |
| `:app:testDebugUnitTest`（android/） | BUILD SUCCESSFUL（仅 1 条弃用警告） |
| 三端版本号一致性 | 代码一致（1.18.23 / 1.9.70 vc172 / 2.3.7）；**文档漂移见 §4** |

## 2. 上轮遗留项修复状态

| 上轮项 | 状态 | 证据 |
|---|---|---|
| A1 上传 init 缺 Excluded/inTrash | **已修** | `upload.go` handleUploadInit 四连校验 + `upload_test.go` 回归 |
| A2 分享目录绕过滤 | **已修** | `security.go:1569-1595` + `share_enhance_test.go` |
| A3 Web 保险箱系列迁移丢数据 | **已修** | `VaultView.vue:265-310` 合并优先 + 失败保留；纯函数 `lib/vaultSeries.ts` + 6 例单测 |
| Web 保险箱令牌进 URL | **已修**（流式 URL 残留见下） | `api/modules/vault.ts:112-114` 改 `X-Vault-Token` 头 |
| BrowseView 1e11 时间单位猜测 | **已修** | `BrowseView.vue:407-409` 统一 Unix 秒 |
| pair.go 发现协程泄漏 | **已修** | 返回 stop 函数 + done channel；`pair_discovery_test.go` |
| backup_restore 恶意 tar / 截断负向用例 | **已修** | 8 个负向用例；实现侧 TypeReg 限制 / `..` 拒绝 / sha256 manifest |
| vault_transfer 35 错误分支无测 | **部分修** | 新增 4 个负向用例，剩余分支仍缺 |
| CI 缺 govulncheck / npm audit | **未修** | `.github/workflows/` 无引用 |
| Android del() 401/429 错误分流 | **未修** | `LinNasClient.kt:165-172` |
| Android ClientUpload 只识别 409 | **未修** | `ClientUpload.kt:67-71,160-165` |
| Android FavoritesStore 主线程 Room | **未修** | `FavoritesStore.kt` 15+ 处 runBlocking + 8 个调用点 |
| Android FileTabController postDelayed 无 removeCallbacks | **部分缓解** | `searchSeq` 序号守卫已兜底，建议补 removeCallbacks 闭环 |

## 3. 本轮新发现

### 服务端

- **P1 保险箱解锁会话每请求全量重写落盘 + DPAPI 包裹**：`vault.go:194-201`（滑动续期）、`vault_keystore.go:200-216`、`vault.go:65`（prune）。上一版本这些路径零磁盘 IO，现在**每个带 token 的保险箱请求**都触发 `vault-sessions.json` 的 tmp+fsync+rename 全文件重写 + 一次 DPAPI。Android 相册连续浏览（每图一请求）时形成持续磁盘 churn；rename 失败仅记日志（功能不受影响但落盘滞后）。建议节流合并（如 30s 内多次续期只落盘一次）。（`vault_session_persist.go` 设计文档详尽、DPAPI/AES-GCM 双层包裹与防篡改测试齐备，此项是 IO 策略问题而非正确性。）
- **P2 自动整理无单测**：`organize.go`（plan 构建、`organizeSkipReason:556`、undo 日志、单飞）逻辑具破坏性（移动用户文件）而零测试。
- **P2 对话空间无单测**：`space.go` 配额预检（`spaceUploadBudget:948`）、`finalizeSpaceUpload:1514`、保留期清理均无覆盖。
- **P2 ~~收藏夹浏览不区分 MediaHide~~【非缺陷，用户确认的有意设计】：`entrymeta.go:44` 仅挡 inVault/excluded/inTrash；收藏夹与合集不区分 MediaHide、重复文件扫描也不排除 MediaHide 文件，均为**用户明确要求的行为**（提交 c78c09b「媒体库隐藏参与查重」即此意图）。仅建议在 `hidden.go` 的「完全隐藏」策略文档里补一句收藏夹入口的口径，避免后来者误当 bug 修。
- **P2 公开收件箱上传无每 IP 限流**：`inbox.go:627`；随机 6 位 ID + 配额上限使 DoS 面有限，但同链接可被无限重放。
- **P2 tasks flushPublish 可能发布 nil 快照**：任务在 400ms 节流窗口内被移除时 `update` 事件携带空快照，客户端需 refetch 兜底。
- **P2 上传 complete 不重校验目录状态**：init 校验后管理员变更库配置，complete 仍落盘（概率极低）。

### Web

- **P2 保险箱流式 URL 仍带 `?vt=`**：`api/modules/vault.ts:173-188`（zip / 缩略图 / raw 流）。浏览器 `<img>/<a download>` 无法自定义头，代码注释已如实说明属合理妥协；vt 会进服务端访问日志。建议服务端对 vt 设短 TTL（分钟级）+ 日志脱敏。
- **P2 分享码编辑缺客户端约束**：`BrowseView.vue:2902` 输入框无 `maxlength`/`pattern`，服务端 `^[A-Za-z0-9_-]{4,32}$` 兜底（安全无碍，体验差）。
- **P2 OverviewView 定时器不跟踪**：`OverviewView.vue:80` `setTimeout(refresh, 1200)` 无句柄、卸载不取消；刷新 toast 可能出现在无关页面。
- **P2 新交互组件零单测**：CommandPalette.vue（359 行，防抖 + seq 竞态 + 键盘导航）、LnCountUp.vue（rAF 清理 + reduced-motion）、stores/ui.ts（10 主题解析）等均无测试。
- **P2 大文件维护性**：BrowseView.vue 3760 行、StorageOverviewTab.vue 2185 行、VaultView.vue 1885 行；继续按功能块拆分的收益大于再 polish。
- **P2 单用户模式口令即 token 常驻 sessionStorage**：`stores/auth.ts:131-133`，`lock()` 只翻标志不清会话。协议层约束（服务端即如此设计），但建议锁时清内存 token 或缩短 idle 判定。

### Android

- 见 §2 表：3 个 P1 未修（错误分流两处 + FavoritesStore 主线程 Room，属低成本高收益遗留项）。
- **P2 PlayerController 生命周期收尾同步写库**：`onStop(:1752)`/`onDestroy(:1768)` 调 `PlaybackStore.save`（runBlocking）；进度热路径已改 saveAsync，退出播放页最后一次落盘仍在主线程。
- **P2 LinNasClient 重复 KDoc 注释块**：del() 上方连续 4 行相同注释，多处成块重复，污染 diff/审查。
- 正面：Compose 化质量扎实（MediaScreen @Stable 状态 + remember 派生缓存、LaunchedEffect+snapshotFlow 触底加载、稳定 key）；无动态 BroadcastReceiver；无单例持 Activity；UploadService 状态机 + 崩溃恢复完整；离线多段下载（3 路 Range + RandomAccessFile）正确。

## 4. 工程卫生（主会话独立发现）

- **文档版本漂移**：`docs/CURRENT_TASK.md` 仍写「Web 2.2.2 / 服务端 1.18.14 已打包」（实际 main 已 2.3.7 / 1.18.23）；该文件自称「活」文件，未随合流更新。
- **CI 缺依赖漏洞扫描**：无 `govulncheck`、无 `npm audit --omit=dev`（上轮已列，本轮仍未修）。
- **静默吞错系统性存在**：全 server 约 100 处 `_ = os.*`，多数为临时文件清理（可接受）；**状态落盘类失败被静默吞掉**的有 `organize.go:255`、`patrol.go:141`、`trash.go:110`、`security.go:231`（锁定状态）、`backup_prefs.go:97`、`tasks.go:226`、`vault_task.go:108`——这些失败意味着用户可见状态丢失且无日志，建议统一「错误上浮 + 结构化日志」。
- **未跟踪本地残留**：`.preview/`、`.preview-*.png`、`scripts/_fix_proto.cjs/.py`、`web-redesign/05-android-设计稿/*.local` 不在 `.gitignore`，`git status` 长期脏。
- `COEXISTENCE.md` §9 自检脚本 `scripts/check-coexistence.ps1` 仍缺（上轮遗留）。

## 5. 总体结论

功能覆盖完整、近期合入质量高、测试全绿。**建议下一批次按此顺序收口**：

1. Android 三个未修 P1（错误分流 ×2 + FavoritesStore 主线程 Room）——改动小、收益直接；
2. 服务端保险箱会话落盘节流（消除每请求磁盘 churn）；
3. 工程卫生三件套（CI 漏洞扫描、状态落盘类吞错改日志、CURRENT_TASK 版本同步 + .gitignore 补本地残留）；
4. 排期项：organize/space 单测、vt TTL + 日志脱敏、Web 组件单测补齐。（收藏夹/查重不区分 MediaHide 已于 2026-12-05 确认为用户要求的有意设计，不列入修复项。）

相关文档：[PROJECT_REVIEW_2026-12-04.md](PROJECT_REVIEW_2026-12-04.md) · [ACTION_LIST_2026-12-04.md](ACTION_LIST_2026-12-04.md) · [REFACTOR_OPPORTUNITIES.md](REFACTOR_OPPORTUNITIES.md) · [CURRENT_TASK.md](CURRENT_TASK.md)
