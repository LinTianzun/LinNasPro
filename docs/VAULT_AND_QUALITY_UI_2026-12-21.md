# 保险箱「文件不存在」根因与清晰度/滤镜入口改造（2026-12-21）

## 1. 保险箱「文件不存在」不是文件损坏

**现象**：Android 点保险箱里部分文件提示「文件不存在」；Web 列表能看到、点开报 404。

**根因**（对真实保险箱根 `H:\NAS\.linNasVault` 全量核对，749 个容器中发现 28 个）：

- 保险箱落盘文件名由容器头显示名派生出的 `token` 决定，头里存原始显示名。
- `vaultRekeyTree` 在目录重命名/移动后逐个重命名单文件，遇到一个失败就 `return`（错误被 `_ =` 吞掉），后面的文件全部保留旧 `token`。
- `vaultRenameFile` 先改文件头再改磁盘名：磁盘改名失败就留下「新显示名 + 旧 token 文件名」的不可达文件。
- 列表只读文件头所以能正常显示；按路径访问时 `vaultLookup` 用新 token 找不到，就返回 404「文件不存在」。这 28 个都集中在 `SP/五条恋/` 目录下（该目录做过重命名/移动）。

**结论**：加密内容与文件头都完好，**文件没有损坏**，只是索引名对不上。

**修复**（`server/vault_paths.go`、`server/vault_ops.go`）：

1. `vaultLookup` 在标准 token 与旧格式都未命中时，调用新增的 `vaultFindByDisplay`：在目标目录内按容器头显示名匹配，命中后顺手改回标准 token 文件名（自愈），用户无感。
2. `vaultRekeyTree` 改为单文件失败不中断：先重试一次改名，仍失败则记录首个错误并继续处理其余文件；整体仍返回错误供上层提示。
3. `vaultRenameFile` 改为**先改磁盘名、成功后再改 header**；header 写失败则回滚磁盘名，避免再产生残档。
4. 新增 `server/vault_stale_token_test.go` 两例（改名单文件自愈、目录移动后 rekey 全部成功）。

已部署的旧版服务端需升级到 **2.0.19** 后，那 28 个残档文件会在首次访问时自动改回标准名；也可直接全量重新 rekey。

## 2. 保险箱视频接入清晰度 / 滤镜

- 服务端 `/api/stream?vpath=/api/temp?sid=...&profile=...` 本来就支持临时源 + 档位，缺的是两端播放器对 `vault:` 键的放行与传参。
- **Web 2.5.80**：`PlayerModal.vue` 记录保险箱原始直链，抽出 `exportVaultTempSource`，新增 `switchVaultQuality`；切非原画档位时导出临时源并追加 `profile/client/t`，选原画切回直链；直链失败兜底流也带当前档位；切档失败自动退回原画。`QualityMenu`/`FilterPanel` 不再排除保险箱。
- **Android 2.4.107**：`prepareMediaEx` 仅在 `vault:` 且非原画档位（`qualityProfileTranscode`）时预导出临时源并走带 `profile` 的流，原画仍直链秒开；`prepareVaultTranscode`/`reloadTranscode` 统一带 `qualityStreamProfileId()`；`loadQualityProfiles`、`pickQualityProfile`、`applyPlayerFilter` 放行保险箱视频（排除保险箱音频）；档位/滤镜流失败自动降回原画直链。

## 3. 清晰度与滤镜不再挤在一个入口里

**Web**：

- 播放器底栏新增独立的「清晰度」文字按钮与「滤镜」按钮（激活态高亮），与「更多」菜单分离；更多菜单不再混放这两项。
- `QualityMenu.vue` 重做：顶部「当前 · 档位」摘要 + 两列卡片网格 + 单选勾选 + 当前档高亮。
- `FilterPanel.vue` 重做：标题 + 「预览中」徽标 + 四列预设网格 + 未预览时禁用应用；阴影/圆角/尺寸全部收敛到 design token。

**Android**：

- 竖屏底栏各有独立的清晰度胶囊（非原画高亮）和滤镜胶囊（已应用显示「滤镜 · 已应用」并高亮）。
- 更多面板新增「画面」分组：清晰度与滤镜各是一张带当前值的宽卡片（如「清晰度 / 1080P」「滤镜 / 已应用」），其余工具仍为四列图标格。
- 竖屏详情操作行拆成「倍速 / 清晰度 / 滤镜 / 字幕 / 画中画 / 更多」独立入口。
- 清晰度面板顶部显示「当前：xxx」，每档带单选指示点、选中主色描边/底色、切换中状态。
- 新增中英文资源：`player_visual_section`、`player_filter_chip_on`、`player_filter_status_on/off`、`player_quality_current_summary`。

## 4. 验证

- Go：`go test ./...` 全绿。
- Web：ESLint 0 error；`vue-tsc` 通过；Vitest 127 文件 / 975 例全绿；`npm run build:embed` 通过（新护栏 `vaultVideoTranscode.test.ts`、`styleTokenGuard.test.ts`、`qualityFilters.test.ts`）。
- Android：`:app:testDebugUnitTest`（1171 例，新增 `VisualEntryLayoutGuardTest` 5 例）与 `:app:lintDebug` 全绿。