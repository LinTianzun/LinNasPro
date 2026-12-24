# 文档 / 小说导入格式与导出能力评估（2026-12-24）

> 范围：服务端 `server/doc_reader.go`、`server/doc_txt_parser.go`，Web `web/src/features/media/DocReader.vue` / `docPaging.ts`，Android `android/.../ui/doc/`。
> 结论先行：**优先做书单 / 书签导出（低成本、三端数据已就绪）**；EPUB 内嵌图片按「封面 → 正文内嵌图」分两步、且需要先扩展章节模型；**MOBI / AZW3 不建议自研解析**，继续明确标注暂不支持并引导用户转换或下载后用本地阅读器打开。

## 1. 现状盘点

| 格式 / 能力 | 服务端 | Web | Android | 说明 |
|---|---|---|---|---|
| TXT / MD | ✅ 编码探测 + 卷章智能解析 | ✅ 竖屏 / 小说 / 分页 / 听书 / 自动滚动 | ✅ 书架 / 三模式 / 听书 | 已成熟 |
| EPUB | ✅ zip + OPF spine + NCX 目录，正则去标签后输出纯文本章节 | ✅ 仅文字 | ✅ 仅文字 | **内嵌图片、CSS 样式、脚注全部丢弃**；`DocChapterData` 模型只有 `title/text/level/kind/volume` |
| PDF / DOCX / XLSX / PPTX | ✅ 复用内容索引抽取器 | ✅ 仅文字 | ✅ 仅文字 | 版式 / 图片不保留 |
| MOBI / AZW3 | ❌ `supported=false` + 原因 | ✅ 提示不支持并可下载 / 本地打开 | ✅ 同左 | `handleDocRead` 按扩展名分流，无 MOBI/KF8 解析 |
| 书签 / 书单同步 | ✅ `GET/POST /api/doc/saved`（2.0.65） | ✅ `docSavedSync` | ✅ `NovelSavedSync` | 数据含书单名 / 描述 / 条目（path/name/size/pct/page）与书签（chapter/snippet/pct/page/at） |
| 书签 / 书单导出 | ❌ | ❌ | ❌ | 无 JSON / Markdown / CSV 导出入口 |
| 个人笔记 | ❌ | ❌ | ❌ | 书签只有自动摘录 `snippet`，没有用户手写 note 字段 |

## 2. 分项评估

### 2.1 EPUB 内嵌图片显示

- **收益**：插图、漫画、带图排版的书可读性提升明显。
- **工作量**：中高（跨三端）。
  1. 服务端：`extractEPUBChapters` 目前用 `epubTagRe` 直接剥标签。需要解析 OPF manifest 里 `media-type="image/*"` 资源与 XHTML 中 `<img src>` / SVG `<image>`，把图片替换成稳定的占位标记（例如 `[[img:manifestId]]` 或独立 block 字段），新增受鉴权的资源读取接口（`GET /api/media/doc/asset?vpath=&id=`，按 id 查 manifest，禁止路径穿越，限制单图大小与总张数，支持 ETag / 缓存）。
  2. 数据模型：`DocChapterData` / `DocChapterLike` 需增加图片块或约定占位符；Web `docPaging.ts` 分页要把图片块作为不可拆块处理；Android `DocPager` 同理。否则图片会挤进段落文本、破坏分页与朗读。
  3. 客户端：Web 渲染 `<img loading="lazy">` 并带 `X-Token` 拉取 / 或转 blob URL；Android 复用现有图片加载（`loadThumb` / Coil 不在阅读器依赖内需确认）按页宽等比显示；听书跳过图片块，朗读分段键保持稳定。
  4. 兼容：无图 EPUB 输出需与当前完全一致，避免破坏书签 / 进度定位。
- **建议**：先做「封面 + 正文内嵌图（仅 `image/jpeg|png|gif|webp`，单章 ≤ 20 张、总 ≤ 200 张、单张 ≤ 5 MB）」的只读展示；SVG 渲染存在安全风险（脚本 / 外链），默认降级为占位或跳过。分两期：Phase 1 服务端提取 + Web 渲染；Phase 2 Android。
- **风险**：分页模型改动会触及已发布的书签 / 进度定位，必须保留 `chapterIndex + para/pct` 兼容并能对旧数据回退。

### 2.2 MOBI / AZW3 导入

- **收益**：老书资源覆盖面提升，但用户群体相对小众。
- **工作量**：高。
  - MOBI/PalmDOC：记录压缩（PalmDOC LZ77）、图片/文本记录索引、EXTH 元数据；AZW3(KF8) 还需处理 MOBI header 扩展、KF8 skeleton/fragment、FDST 流表与 HTML 组装，格式细节多、边界样例杂。
  - 多数中文网络 AZW3 带 DRM（Amazon 加密），**任何自研解析都不能也不应绕过 DRM**，只能对无 DRM 文件提供有限支持。
- **建议**：**不自研 MOBI/AZW3 解析**。保持当前明确提示「此格式暂不支持在线提取正文，可下载后用本地阅读器打开」，并在导入 / 阅读器空态里补充一句推荐用 Calibre 转 EPUB/TXT 的说明即可。若未来确有强需求，只做无 DRM MOBI 的纯文本抽取（不含图片/排版），并先做独立解析库评估；AZW3 不做。

### 2.3 书单 / 笔记导出

- **收益**：高（整理、备份、迁移都直接用得上），且**不依赖服务端改接口**：`/api/doc/saved` 已返回完整账号级书签与书单 JSON。
- **工作量**：低到中。
  1. **JSON 备份 / 恢复（推荐先做，低风险）**：导出为 `linNasPro-doc-saved-YYYYMMDD.json`（含 `version`、导出时间、书单、书签；脱敏不含 token / 绝对鉴权信息）。恢复时按现有 LWW 规则合并（条目 `at` / 书单 `updatedAt`），而不是整包覆盖，避免把另一台设备的新数据清掉。
  2. **Markdown / CSV 书单导出（只读整理）**：Web 用 Blob 下载；Android 用 SAF (`ACTION_CREATE_DOCUMENT`) 或系统分享面板。Markdown 每个书单一个标题 + 条目（书名、阅读进度、大小、路径），书签带章节 / 摘录；CSV 适合表格软件打开。纯本地生成，不改同步协议。
  3. **个人笔记（二期）**：在书签条目上增加可选 `note` 字段（服务端 JSON 结构天然向后兼容，旧端忽略未知字段；需在 `normalize` / 合并逻辑里保留），阅读器书签抽屉增加「写笔记」入口；导出 Markdown 时把笔记作为引用块输出。属于模型小改动 + 三端 UI，建议单独一轮做。
- **建议**：下一轮先实现 **Web + Android 的 JSON 导出 / 导入 + Markdown 书单导出**，复用 `docBookLists.ts` / `DocBookLists.kt` 与已同步的 saved 数据；笔记字段随后单独排期。

## 3. 建议排期

| 优先级 | 事项 | 预估 | 说明 |
|---|---|---|---|
| P2 | 书单 / 书签 JSON 导出 + 导入合并（Web / Android） | 0.5–1 天 | 数据已就绪，无需服务端改动 |
| P2 | 书单 Markdown 导出（Web 下载 / Android SAF） | 0.5 天 | 纯前端生成 |
| P3 | EPUB 内嵌图片 Phase 1（服务端提取 + Web 展示） | 2–3 天 | 需扩展章节模型与分页块，注意旧进度兼容 |
| P3 | EPUB 内嵌图片 Phase 2（Android） | 1–2 天 | 复用图片加载组件 |
| P4 | 书签个人笔记字段 + 三端同步展示 | 1 天 | 复用现有 saved 同步协议 |
| 暂不做 | MOBI / AZW3 自研解析 | — | 复杂度高、DRM 不可绕过；保持明确不支持提示并建议转 EPUB/TXT |

## 4. 本轮结论

本轮为评估项，不修改解析器与协议，避免在发版前引入跨端模型变更。后续按上表从「书单 / 书签导出」开始落地。