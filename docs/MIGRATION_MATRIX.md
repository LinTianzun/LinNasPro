# LinNasPro 数据库迁移矩阵

> 服务端 `index.db`（媒体索引）和 `space.db`（对话空间）各自独立、各自版本化。
> 迁移框架定义在 `server/schema_migrations.go`，V1 基线分别在 `server/index.go:115` 和 `server/space.go:138`。

---

## 一、迁移框架机制

| 机制 | 实现 | 说明 |
|------|------|------|
| 版本记录 | `schema_migrations(version, name, applied_at)` 表 | 首次启动时自动创建 |
| 版本查询 | `SELECT COALESCE(MAX(version), 0)` | 无记录视为 V0 |
| 执行顺序 | 按版本号升序，独立事务 | 任一失败 → Rollback + 记录日志 |
| 升级前备份 | **VACUUM INTO** 生成一致快照 | 仅在 `current > 0` 时做（0→1 首次启动跳过） |
| 备份命名 | `xxx.v{fromVersion}.{时间}.bak` | 例：`index.v1.20261201-140000.bak` |
| 完整性检查 | `PRAGMA quick_check(1)` | 真实升级后跑，结果只记日志不阻断启动 |
| 幂等性 | 全部 `CREATE TABLE IF NOT EXISTS` | 旧库（无 schema_migrations 记录）首次登记时安全 |
| 旧库补列 | `ensureSpaceMessageColumns` / `ensureSpaceAttachmentColumns` | SQLite 不支持 `ADD COLUMN IF NOT EXISTS` |

---

## 二、index.db 迁移矩阵（媒体索引库）

### V1 · 基线（当前版本）

**`indexSchemaV1()` — `server/index.go:118`**

| 表 | 主键 | 关键索引 | 用途 |
|----|------|---------|------|
| `files` | `(lib_id, path)` | `idx_files_parent`, `idx_files_kind`, `idx_files_name`, `idx_files_size`, `idx_files_lib_size`, `idx_files_lib_time` | 全部媒体文件索引 |
| `files_staging` | `(lib_id, path)` | 同 files | 整库扫描临时承接表，扫描完短事务切换 |
| `meta` | `k` | — | 元数据键值对（索引版本号、FTS 状态） |
| `storage_snapshots` | `(lib_id, ts)` | `idx_snap_ts` | 存储趋势快照 |
| `file_sig` | `(lib_id, path)` | — | 指纹（去重用） |
| `content` | `(lib_id, path)` | `idx_content_lib` | 文件全文（TXT/PDF/字幕） |
| `content_meta` | `k` | — | 全文索引元数据 |
| `schema_migrations` | `version` | — | 迁移记录 |

**扫描阶段一致性**：`files` + `files_staging` 双表切换，先整库写 staging，再短事务 `DROP files` + `RENAME staging → files`。

---

## 三、space.db 迁移矩阵（对话空间库）

### V1 · 基线（当前版本）

**`spaceSchemaV1()` — `server/space.go:140`**

| 表 | 主键 | 关键索引 | 用途 |
|----|------|---------|------|
| `space_messages` | `seq` (AUTOINCREMENT) | `idx_space_msg_owner_seq`（普通）<br>`idx_space_msg_client`（**唯一**，WHERE `client_id <> ''`） | 空间消息，`client_id` 唯一约束防离线重试重复 |
| `space_attachments` | `id` | `idx_space_att_msg`, `idx_space_att_owner` | 消息附件元数据 |
| `space_read_cursors` | `(owner, device_id)` | — | 已读位置，按账号+设备隔离 |
| `schema_migrations` | `version` | — | 迁移记录 |

**旧库补列（ensure 函数）**：

| 补列函数 | 为旧库补的列 | 触发条件 |
|----------|-------------|---------|
| `ensureSpaceMessageColumns` | `reply_to`, `reply_sender`, `reply_text` | `PRAGMA table_info` 发现列缺失 |
| `ensureSpaceAttachmentColumns` | `vpath` | 同上 |

---

## 四、迁移风险与降级策略

| 场景 | 处理 |
|------|------|
| 升级前 VACUUM INTO 备份失败 | **只记日志，不阻断迁移**（迁移本身幂等 + 可回滚） |
| 单个迁移事务失败 | Rollback + 日志 + 返回 error → 服务启动失败（安全失败） |
| quick_check 发现损坏 | 只记日志，不阻断启动（数据库已损坏的情况下也让服务起来方便用户恢复） |
| 服务端启动时索引库正在被 WAL 写入 | VACUUM INTO 会自动合并 WAL，生成一致快照 |
| 跨大版本升级（未来 V1→V2→V3） | 每次只升一个版本，逐版本事务化；任一版本失败即停在当前版本 |

---

## 五、新增 V2 迁移的开发流程

以"files 表新增一列 `content_type`"为例：

```go
// 1. 在 index.go 的 migrations slice 里追加:
migrations []schemaMigration{
    {version: 1, name: "baseline", apply: indexSchemaV1},
    {version: 2, name: "add_content_type", apply: func(ex schemaExecer) error {
        return ex.Exec(`ALTER TABLE files ADD COLUMN content_type TEXT NOT NULL DEFAULT ''`)
    }},
}

// 2. 写单元测试(参考 schema_migrations_test.go):
//    - V1 → V2: 新启动服务,检查新列存在且默认值正确
//    - V1 带真实数据 → V2: 旧数据迁移后新列默认值正确
//    - V2 → V2 (幂等): 重复启动不报错

// 3. 旧库兼容:
//    如果 indexSchemaV1 也应该包含新列(旧库没有 schema_migrations 记录),
//    就在 V1 开头加 ensure 函数,或者直接把 ALTER 写进 V1 幂等执行
```

---

## 六、测试覆盖

| 测试 | 覆盖 | 文件 |
|------|------|------|
| 框架幂等性 | 同版本重复运行不报错 | `schema_migrations_test.go` |
| 事务回滚 | 迁移中失败 → 自动 Rollback | `TestSchemaMigrationFailureRollsBack` |
| VACUUM INTO 备份 | 升级前生成快照文件 | （通过 backup 链路间接覆盖） |
| quick_check | 迁移后完整性检查 | （同上） |
| 旧库补列 | ensure* 函数发现缺失列自动补 | `spaceSchemaV1` → `ensureSpaceMessageColumns` |

---

## 七、版本化迁移 vs 直接 ALTER 的选择指南

| 场景 | 选择 | 理由 |
|------|------|------|
| 新库首次启动（无 schema_migrations 记录） | 全部塞 V1，幂等 DDL | 一次搞定，不需要版本历史 |
| 已上线的 V1 库要加列/改索引 | 新增 V2 迁移 | 安全备份 + 逐版本可控 |
| 旧库兼容（服务端版本 < 引入 schema_migrations 的版本） | V1 同时是 baseline + ensure 函数 | 让老用户也能平滑升级 |
| 破坏性变更（改列类型/删列） | 新增 V2 + 数据迁移 + 旧列临时保留 V3 删除 | 跨版本回退时能救回来 |
