# 保险箱「按存储库分目录」设计方案（已获用户批准）

更新时间：2026-12-12　状态：**服务端与 Web 已实施完成**（服务端 1.18.76 / Web 2.5.44：`server/vault_roots.go`、`lib:<id>` 前缀、导入落源库根、多根合并列表、面包屑显示库名；Android 端无协议改动，旧路径继续可用，未做专门 UI）

## 背景与现状

- 保险箱目录解析：`server/vault.go` 的 `vaultDirForConfig` —— 显式 `config.vaultDir` 优先；否则取**第一个「已启用且可写」存储库**下的隐藏目录 `.linNasVault`；没有存储库时退回 `<数据目录>/vault`。
- 所有库的保险箱内容都堆在这**一个**目录里（文件落盘为确定性 token `.lvault` 容器），由 `s.vaultDir()` 单根驱动。
- Web 端「系统设置」会显示当前「保险箱目录」（`SettingsPanel.vue` 读 `/api/settings` 的 `vaultDir`）。

## 用户确认的方案（方案 A）

1. 每个存储库使用 `<库根>/.linNasVault` 作为**该库自己的保险箱目录**：A 库文件导入保险箱就落在 A 库的保险箱目录，B 库落在 B 库，保险箱只做「统一入口 + 汇总展示」。
2. **全库共用同一把保险箱密码 / 主密钥 VMK**（不按库分别设密码）。
3. 现有保险箱内容**原地保留**为它所在库的保险箱，不做搬家；只有用户以前手动把 `vaultDir` 指到别处时，才走一次迁移，迁移前必须先 `scripts/backup-data.ps1`。
4. 只读 / 离线库的保险箱只读展示，导入拒绝并提示。

## 目标模型

- 新增 `vaultRoot{ LibID, LibName, Dir string }`，`Server.vaultRoots()` 返回：
  - 每个「已启用且可写」存储库：`<lib.Path>/.linNasVault`；
  - 显式 `config.vaultDir` 或旧默认目录（若存在且有内容）：作为一个「旧版/独立」根，读写均兼容。
- 保险箱内的逻辑路径改为 `"<libID>/<inner>"`（内部表示），对外 API 增加 `lib` 参数；根层列表把各库内容**合并**返回，每条带 `lib` / `libName`，前端据此标注来源库。
- 密钥仍全局唯一：`vaultKeyOpensVault` 校验时遍历所有根，任一能开即视为同一把钥匙。

## 实施步骤（按依赖顺序）

1. **服务端核心**：`vault_roots.go`（解析、按 lib 取根、根枚举、旧根兼容）、`vaultAbs(rel)`、`vaultDirRel` 按根归属换算 token 前缀；`listVaultDir` 根层合并；`/api/vault/ls|flat|upload|mkdir|delete|move|copy|rename|info|raw|thumb|zip|import|export|series*` 全部接受 `lib`（缺省 `""` = 旧根，保证旧客户端不改也能用）。
2. **索引与统计适配**：`api_index.go`、`dirstats.go`、`downloads.go`、`zip.go`、`store.go`、`webdav.go` 里的单 `vaultDir` 改为「所有根都排除」。
3. **备份与迁移**：`backup.go` 纳入全部根；新增 `POST /api/vault/roots/migrate`（把旧根内容搬进所属库的 `.linNasVault`，先 dry-run 计数）与 `/api/vault/roots` 只读接口（列出各库保险箱路径与条目数）。
4. **Web**：`VaultView` 列表每项标注来源库；上传/新建目录按「当前库」落到对应根；根层混合列表按 `lib + path` 去重；设置页展示每个库的保险箱目录。
5. **Android**：`VaultActivity` / `VaultListCore` / `VaultTransferOps` 增加 `lib` 维度（列表分组或标签），导入按来源库落盘。
6. **测试**：`vault_roots_test.go`（多库各写各的、根层合并、只读库拒绝、旧根兼容）、跨库移动、迁移计数；Web 端 `vaultRoots.test.ts` 纯逻辑（合并去重、来源标注）。

## 风险与保护

- 动的是用户隐私数据：任何迁移代码必须先 dry-run 计数、再备份、再执行；失败要回滚并保留旧根。
- 34 个 `/api/vault/*` 端点都要过一遍 `lib` 参数，缺一个就会出现「列表能看到、操作报 404」。
- 同名条目跨库冲突：逻辑键必须带 `lib`，不能只用路径。
