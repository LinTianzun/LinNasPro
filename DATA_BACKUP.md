# 数据备份与恢复

## 备份内容与范围

`scripts/backup-data.ps1` 会备份数据目录（默认 `server/linnaspro-data`，旧版为 `server/linnas-data`）中的应用状态：配置、用户、会话、分享、审计、保险箱配置、告警、巡检历史、播放进度、自动整理规则 / 作业 / 日志、运行日志、SQLite 索引（`index.db` / `space.db`），以及对话空间的 `space/files/` 附件；外置工具定义（`tools.json`）与画质档位（`profiles.json`）在文件存在时一并备份（未启用外置工具时不会有 `tools.json`，属正常）。SQLite 的处理分两种：传 `-SnapshotExe` 时用 `VACUUM INTO` 生成一致快照，产物是**独立单文件**（不再附带 `-wal` / `-shm`）；不传时才按原样复制三个文件。每个文件都会记录大小和 SHA-256，完整清单以 `scripts/linnas-state.ps1` 为唯一来源，备份清单格式为 v2（新增 `snapshotMethod` 字段标明 `vacuum-into` 还是 `direct-copy`）；恢复脚本同时兼容 v1 旧备份。缩略图、转码缓存和媒体文件不会包含在备份中；索引丢失时可在服务端重建。

保险箱中的实际文件保存在各存储库的 `.linNasVault`，不属于应用状态备份清单，需要另行备份。对话空间附件已随 `space/files/` 纳入备份。建议把备份保存到不同的物理磁盘。

**服务端运行中不要直接复制**：脚本会检测 `linNasPro*` 进程，若服务在运行且既没传 `-SnapshotExe` 也没传 `-Force`，会直接报错退出——运行中复制 `index.db` + `-wal` + `-shm` 三个文件是在不同瞬间读的，可能拼出一个撕裂的数据库，恢复后表现为索引损坏或校验失败。安全路径只有两条：① 传 `-SnapshotExe` 走在线快照（推荐，无需停服）；② 先停服务再备份（没有写入者时普通复制本身就是一致的）。

## 自动异地备份（服务端内置）

服务端 1.13.0 起支持定时自动备份，配置入口为 Web「设置 → 异地备份」，无需再手动运行脚本；脚本方式仍保留，适合离线迁移或自定义保留策略。

- **目标目录**：本机绝对路径（如 `D:\LinNasPro-backups`）或 UNC 共享（如 `\\NAS\backup`）。保存设置时会创建目录并验证可写；共享离线或权限不足会直接报错。
- **范围**：与上方脚本清单一致（配置、账号、会话、分享、审计、保险箱配置、告警、巡检、播放进度、自动整理、索引、对话空间），**不含媒体文件与保险箱实际文件**。
- **归档**：每次生成 `linnas-backup-YYYYMMDD-HHMMSS.lnbak`，SQLite 通过 `VACUUM INTO` 生成一致快照；先写 `.part` 再原子改名。
- **加密**：可在设置中填写口令，归档使用 AES-256-GCM 分块加密（PBKDF2-SHA256 派生密钥）；留空则不加密。**未加密归档包含访问口令与账号数据，等同明文备份。**
- **调度与保留**：默认每 24 小时一次（可设 1–168 小时），保留最近 7 份（可设 1–60），超出后删除最旧归档。失败后 30 分钟再试，失败原因进入总览告警。
- **状态与历史**：Web 页签展示健康状态、最近成功时间、失败原因、归档数量 / 占用和下次计划；历史保存在数据目录的 `backup_history.json`。
- **对话空间链接附件**：通过「分享到对话空间」发送的存储库文件只是链接（`space_attachments.vpath`），不会复制到 `space/files/`，因此备份只需覆盖原存储库；若源文件被删除，消息保留但附件不可再打开。
- **健康检查与通知**：最近一次失败、启用但未设置目标、或超过 2 倍间隔（不少于 48 小时）没有成功备份时，会生成 warn 告警并在告警中心保留到恢复；每次成功后在告警中心生成一条 1 小时后自动恢复的 info 完成通知（不依赖系统推送）。
- **恢复演练**：设置页「恢复演练」会解密归档并逐个校验大小与 SHA-256，不会覆盖当前数据；结果包含文件数、总大小与不一致明细。
- **完整恢复**（先停止服务端）：

  ```powershell
  .\linNasPro-server.exe -restore-backup "D:\LinNasPro-backups\linnas-backup-20261130-030000.lnbak" -restore-dest "E:\linnas-restore"
  ```

  口令可通过 `-restore-password` 或环境变量 `LINNAS_BACKUP_PASSWORD` 提供。命令只会解压到新目录，校验通过后才落盘；确认内容无误后，再用该目录替换原数据目录（原目录建议改名保留）。

> 归档里的 `config.json` 保存了备份口令本身；请妥善保管归档与口令，并优先设置加密口令。建议把备份放在与数据盘不同的物理磁盘，并定期做一次恢复演练。

## 创建备份

从项目根目录执行，示例将备份保存到 `D:\LinNasPro-backups`：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\backup-data.ps1 -Destination "D:\LinNasPro-backups"
```

默认数据目录为 `server/linnaspro-data`（若该目录不存在而 `server/linnas-data` 存在，则自动沿用旧目录）；如果服务端使用了 `LINNASPRO_DATA` / `LINNAS_DATA` 环境变量或自定义目录，可显式指定：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\backup-data.ps1 -DataDir "E:\LinNasPro-data" -Destination "D:\LinNasPro-backups"
```

每次备份生成一个独立的 `linNas-data-时间戳` 目录，内含 `data/` 和 `manifest.json`。清单会在恢复时用于完整性校验。

服务端正在运行时，用**本次构建**的服务端 exe 做在线快照（无需停服）：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\backup-data.ps1 `
  -Destination "D:\LinNasPro-backups" `
  -SnapshotExe ".\server\linNasPro-server.exe"
```

快照由服务端 exe 的 `-snapshot-data <数据目录> <输出目录>` 完成：对 `index.db` / `space.db` 执行 `VACUUM INTO`，产出的单文件已把 WAL 内容合并进去，所以 `data/` 里不会再出现 `index.db-wal` / `-shm`。`manifest.json` 的 `snapshotMethod` 会是 `vacuum-into`。脚本会先检查该 exe 是否真的支持 `-snapshot-data`，旧版 exe 会被拒绝（否则它会当成普通启动而挂住并抢端口）。

只有在你明确知道风险、且服务没有写入时，才用 `-Force` 跳过运行检查直接复制。

## 从备份恢复

1. 停止 LinNasPro 服务端。
2. 选择备份目录（即包含 `manifest.json` 和 `data/` 的目录）。
3. 恢复到默认数据目录：

   ```powershell
   powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\restore-data.ps1 -BackupPath "D:\LinNasPro-backups\linNas-data-20261125-120000" -ReplaceExisting
   ```

4. 如果服务端使用自定义数据目录，传入 `-DataDir`。
5. 启动服务端并确认登录、存储库和索引状态正常。

恢复脚本会先校验清单、文件大小和 SHA-256。目标目录已存在时必须明确传入 `-ReplaceExisting`；原数据目录会先改名保留为 `.pre-restore-时间戳`，不会被直接删除。恢复操作只还原应用数据，不会覆盖或移动存储库里的媒体文件或保险箱内容。

脚本自测可使用临时目录运行：

```powershell
powershell.exe -NoProfile -ExecutionPolicy Bypass -File .\scripts\test-backup-restore.ps1
```
