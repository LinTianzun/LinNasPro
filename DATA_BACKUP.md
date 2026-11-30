# 数据备份与恢复

## 备份内容与范围

`scripts/backup-data.ps1` 会备份数据目录（默认 `server/linnaspro-data`，旧版为 `server/linnas-data`）中的应用状态：配置、用户、会话、分享、审计、保险箱配置、告警、巡检历史、播放进度、自动整理规则 / 作业 / 日志、运行日志、SQLite 索引，以及对话空间的 `space.db` 和 `space/files/` 附件；SQLite 存在的 WAL/SHM 文件也会一并备份，并为每个文件记录大小和 SHA-256。完整清单以 `scripts/linnas-state.ps1` 为唯一来源，备份清单格式为 v2；恢复脚本同时兼容 v1 旧备份。缩略图、转码缓存和媒体文件不会包含在备份中；索引丢失时可在服务端重建。

保险箱中的实际文件保存在各存储库的 `.linNasVault`，不属于应用状态备份清单，需要另行备份。对话空间附件已随 `space/files/` 纳入备份。建议把备份保存到不同的物理磁盘。

**备份或恢复前先停止 LinNasPro 服务端**，确保配置、审计文件和 SQLite 数据库不会在复制期间继续变化。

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
