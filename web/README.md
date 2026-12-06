# LinNasPro Web 管理端(Vue 3 重构版)

LinNasPro 是 [LinNAS](https://github.com/LinTianzun/LinNAS) 的**重构完善版本**；本 Web 管理端是其中「从原生 JS 单文件重写为 Vue 3」的部分。

Web 管理端已从「无构建的原生 JS 单文件」(`server/ui/dist/`)切换为 **Vue 3 + Vite + TypeScript**(当前 2.5.0,P0~P5 与后续迭代全部交付,旧版已退役;四界面 UX 优化见 [docs/WEB_UX_OPTIMIZATION_PLAN.md](../docs/WEB_UX_OPTIMIZATION_PLAN.md),后续重构规划见 [docs/WEB_MODERNIZATION_PLAN.md](../docs/WEB_MODERNIZATION_PLAN.md))。设计语言与 Android 端 [DESIGN.md](../DESIGN.md) 同源:十套主题(墨蓝 / 墨绿 / 琥珀 / 玫紫 / 深湖 / 青瓷 / 云白 / 暖沙 / 丁香 / 桃粉)+ 跟随系统,扁平无阴影、4px 间距节奏、150~250ms ease-out 动效。

## 当前状态

**当前 2.5.0**:P0~P5 全部交付(2026-11-28 起 Vue 3 版即为内嵌 UI),功能与旧版完全对齐并持续增强 — 见 [CHANGELOG](../CHANGELOG.md) 的「Web 管理端」章节:

- 工程脚手架(Vue 3 + Vite 7 + TS + Vue Router hash 模式 + Pinia)
- 十套主题 token(`src/styles/tokens.css`,色值逐字取自 Android `colors.xml`)+ 主题切换
- 自研组件库(`src/components/ui/`):LnBtn / LnCard / LnInput / LnField / LnModal / LnDrawer / LnChip / LnMenu / LnSelect / LnPagination / LnEmptyState / LnSpinner / LnToastHost / LnIcon
- API 客户端(`src/api/client.ts` + `src/api/modules/`):`X-Token` 头鉴权(修复旧版 token 进 URL),401 统一处理,原始字节分块上传
- 登录页(多用户账号密码 / 单用户访问口令双模式)+ 路由(18 个功能视图)+ 应用壳(顶栏 / 分组侧栏 / 移动端抽屉 / 锁屏罩层)
- **文件浏览**(`/browse`):列表 / 网格(缩略图)、面包屑、排序 / 类型筛选、新建 / 重命名 / 删除、移动 / 复制(目标目录选择器)、内部拖拽移动、多选批量操作、单文件与 Zip 打包下载、ZIP 预览与安全解压、**分块上传管理器**(`lib/uploader.ts`:16MiB 分块 / 3 并发 / 暂停续传 / 409 对齐 / 指数退避)+ 上传中心面板、整窗拖入上传、服务器目录选择器与添加存储库(管理员)
- **媒体与播放**:媒体库三态网格、合集、全局搜索(文件名 / 文件夹 / 正文 + 高亮、Ctrl+K)、视频播放器(断点续播 / 字幕 / 倍速 / PiP / 可拖动浮窗 / 快捷键)、图片浏览器
- **音乐与安全**:音乐页(收藏 / 三态循环 / 睡眠定时 / 迷你播放器)、回收站、隐私保险箱(站内播放 / 看图)、分享管理
- **管理与分析**:总览仪表盘、存储空间七页签(概览 / 趋势 / 磁盘健康 / 大文件 / 重复文件 / 巡检 / 自动整理)、设备(改名 / 禁止 / 踢下线)、远程访问、手机连接、操作日志、系统设置(含用户管理、异地备份)、活跃会话
- **异地备份**:设置内配置目标目录(本机 / UNC)、间隔、保留份数与加密口令;展示最近结果、归档占用与下次计划,支持立即备份、恢复演练(只校验不覆盖)
- **对话空间**:同账号文字与附件互发、SSE 实时推送(断线回退 10 秒轮询)、消息搜索与定位、引用回复、发送失败重试、音视频附件站内播放、按设备已读上报、侧栏 / 移动抽屉 99+ 未读角标;设置内提供消息数与附件占用、账号配额 / 单文件上限 / 保留期配置(管理员)及当前账号确认清理
- **搜索增强**:名称结果按名称 / 时间 / 大小排序,最近搜索与「仅 PDF」筛选;PDF 正文由服务端索引
- **存储空间**:类型构成下钻到大文件、容量增长预测与预计写满日期、建议操作卡、库健康徽标 / 剩余空间 / 索引时间,以及各页签骨架与空态
- **文件分享**:文件浏览行菜单可将存储库文件按链接分享到对话空间(不复制、不占配额)

开发流程:`npm run dev` 调试 → `npm run build:embed` → `go build`。

## 开发

```powershell
cd web
npm install        # 首次
npm run dev        # http://localhost:5173,/api 代理到运行中的服务端(默认 127.0.0.1:52780)
npm run test       # Vitest 单测
npm run build      # vue-tsc 类型检查 + 构建 → web/dist
```

- 开发期**不需要**重启或重建服务端:Vite 代理直接对接正在运行的实例,旧 UI 保持原样。
- `npm run build:embed` 输出到 `server/ui/dist` 供 `go:embed`——**改完 UI 必须跑这步**(会覆盖 `server/ui/dist`,随后需 `go build` 重建 exe 才生效;开发期可用 `-ui-dir` / `LINNAS_UI_DIR` 免重建)。

## 目录

```
web/src/
├─ styles/tokens.css        # 六主题设计 token(与 Android DESIGN.md 同源)
├─ styles/base.css          # reset + 全局排版
├─ api/client.ts            # fetch 封装:X-Token、401、错误对象
├─ api/modules/             # 按域 typed 接口(system / auth / …)
├─ stores/                  # Pinia:app auth browse collection music player toast ui upload vault(10 个)
├─ lib/                     # 纯 TS(可测):icons format speedmeter uploader playerKit charts zipPreview hotkeys naturalSort vaultPath
├─ components/ui/           # 自研组件库(LnBtn / LnCard / LnModal / LnDrawer …)
├─ components/layout/       # AppLayout / TopBar / SideNav / LockOverlay
├─ components/upload/       # UploadPanel 上传中心面板
├─ components/settings/     # SettingsModal / UsersPanel
├─ features/                # 18 个功能视图:login overview browse vault media music search
│                           #   devices trash storage audit shares remote pair collection space player image
├─ router.ts                # hash 路由(18 视图懒加载)+ 登录守卫
└─ main.ts                  # 入口(pinia → 主题初始化 → router)
```

## 约定

- 颜色一律用语义变量(`--l-ink` / `--l-surface` / `--l-primary` …),**不要写死色值**;新增主题色板在 `tokens.css` 里加 `[data-theme='…']` 块。
- 尺寸引用 token(`--sp-*` / `--radius-*` / `--fs-*`),与 DESIGN.md 的 4px 节奏保持一致。
- 提交说明中文,格式 `feat(web): xxx` / `fix(web): xxx` / `docs(web): xxx`;每阶段代码 + 文档 + 测试同一提交并推送。
