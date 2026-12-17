package main

import (
	"database/sql"
	"log"
	"os"
	"path/filepath"
	"strconv"
	"sync"
	"time"

	_ "modernc.org/sqlite"
)

// Index is the SQLite-backed media/file index (speeds up search & media views
// for huge libraries; directory listings still read the disk for correctness).
type Index struct {
	db *sql.DB

	// writeMu 串行化 index.db 的全部写者(增量索引/对账/快照/EXIF 回填/扫描换库)。
	// SQLite WAL 全库同时只允许一个写事务,busy_timeout 只能兜底「短」冲突;
	// 手机备份连传图片撞上周对账/快照的长事务时曾直接报 SQLITE_BUSY
	// (2026-12-16 生产日志),因此在应用层按写者互斥,busy_timeout 仅作兜底。
	writeMu sync.Mutex

	mu          sync.Mutex
	scanning    bool
	reconciling bool
	lastScan    time.Time
	// lastActivity 记录索引数据最近一次被写入(扫描/对账/增量)的时间,
	// 供 dirStats 判断索引是否仍然新鲜(过期则回落 WalkDir)。
	lastActivity time.Time
	scanNote     string
	fileCount    int

	// agg 缓存 /api/overview 的两项聚合计数(按库 / 按类型),带失效。
	agg overviewAggCache

	// afterIndexMu / afterIndex 是「扫描或对账完成后」的后台回调(用于触发内容索引增量入队)。
	afterIndexMu sync.Mutex
	afterIndex   func()

	// ftsRepairMu / ftsRepairedAt 保护 FTS 索引的自愈重建:多个抽取 worker 同时
	// 遇到索引失步时只重建一次,避免反复全量重建拖慢索引。
	ftsRepairMu   sync.Mutex
	ftsRepairedAt time.Time
}

// SetAfterIndex 注册扫描/对账完成后调用的回调(在后台 goroutine 中执行,不阻塞索引)。
func (ix *Index) SetAfterIndex(fn func()) {
	ix.afterIndexMu.Lock()
	ix.afterIndex = fn
	ix.afterIndexMu.Unlock()
}

// fireAfterIndex 异步触发已注册的完成回调(若存在)。
func (ix *Index) fireAfterIndex() {
	ix.afterIndexMu.Lock()
	fn := ix.afterIndex
	ix.afterIndexMu.Unlock()
	if fn != nil {
		go fn()
	}
}

// IndexHit is one search/media result row.
type IndexHit struct {
	LibID   string `json:"libId"`
	Path    string `json:"path"` // virtual path, e.g. /lib1/movies/a.mp4
	Name    string `json:"name"`
	Size    int64  `json:"size"`
	ModTime int64  `json:"modTime"`
	Kind    string `json:"kind"` // video|image|audio|other
	// TakenTime 是媒体实际时间:图片优先 EXIF 拍摄时间,缺失回退文件修改时间。
	// 只由媒体库查询填充,搜索等其它结果保持 0。
	TakenTime int64 `json:"takenTime,omitempty"`
}

// indexMigrations 是索引库的迁移清单(按 version 升序)。
// 单独成变量便于测试断言「旧库能升到最新版本」,新增迁移时只需在这里加一行。
var indexMigrations = []schemaMigration{
	{version: 1, name: "baseline", apply: indexSchemaV1},
	{version: 2, name: "media_taken_time", apply: indexSchemaV2},
	{version: 3, name: "media_sort_nocase", apply: indexSchemaV3},
	{version: 4, name: "overview_aggregate_cov", apply: indexSchemaV4},
	{version: 5, name: "media_stats_cov", apply: indexSchemaV5},
	{version: 6, name: "files_by_kind_sort", apply: indexSchemaV6},
}

// OpenIndex opens/creates index.db in dataDir.
func OpenIndex(dataDir string) (*Index, error) {
	if err := os.MkdirAll(dataDir, 0o755); err != nil {
		return nil, err
	}
	dbPath := filepath.Join(dataDir, "index.db")
	// recursive_triggers 让 INSERT OR REPLACE 冲突删除也触发 content 的 DELETE
	// 触发器,保证 content_fts 外部内容表与 content 始终同步(否则会残留/撞 rowid)。
	dsn := "file:" + filepath.ToSlash(dbPath) +
		"?_pragma=busy_timeout(30000)&_pragma=journal_mode(WAL)&_pragma=synchronous(NORMAL)" +
		"&_pragma=recursive_triggers(1)"
	db, err := sql.Open("sqlite", dsn)
	if err != nil {
		return nil, err
	}
	db.SetMaxOpenConns(4)
	if err := applySchemaMigrations(db, "index", dbPath, indexMigrations); err != nil {
		_ = db.Close()
		return nil, err
	}
	// 上次扫描被进程中断时可能留下 staging 行;它只在单次扫描内有效,启动时直接清空。
	if _, err := db.Exec(`DELETE FROM files_staging`); err != nil {
		_ = db.Close()
		return nil, err
	}
	// 建立 FTS5 全文索引并同步触发器;旧库/失步时在此自动重建。
	if err := initContentFTS(db); err != nil {
		_ = db.Close()
		return nil, err
	}
	// 建立文件名 trigram 索引与触发器;旧库/失步时在此自动重建。
	if err := initNameFTS(db); err != nil {
		_ = db.Close()
		return nil, err
	}
	ix := &Index{db: db}
	if err := ix.refreshCount(); err != nil {
		_ = db.Close()
		return nil, err
	}
	// 旧库升级到 v5 后新索引还没有统计信息,先补一次;后续启动时基本是无操作。
	if _, err := db.Exec(`PRAGMA optimize`); err != nil {
		log.Printf("初始化查询计划统计失败(仅影响索引选择): %v", err)
	}
	// 恢复上次扫描时间(用于判断启动时是否需要重扫)
	var last string
	if err := db.QueryRow(`SELECT v FROM meta WHERE k = 'last_scan'`).Scan(&last); err == nil {
		if sec, perr := strconv.ParseInt(last, 10, 64); perr == nil && sec > 0 {
			ix.lastScan = time.Unix(sec, 0)
		}
	}
	// 以扫描时间作为索引活动的起点:尚未对账前,dirStats 用它判断新鲜度。
	ix.lastActivity = ix.lastScan
	return ix, nil
}

// indexSchemaV1 是索引库的基线结构(幂等 DDL):
// 既用于全新数据库,也用于旧库(没有 schema_migrations 记录)的首次登记。
// files_staging 是整库扫描时承接新索引的临时表,扫描完成后再短事务切换。
func indexSchemaV1(ex schemaExecer) error {
	for _, stmt := range []string{
		`CREATE TABLE IF NOT EXISTS files (
			lib_id   TEXT NOT NULL,
			path     TEXT NOT NULL,
			parent   TEXT NOT NULL,
			name     TEXT NOT NULL,
			is_dir   INTEGER NOT NULL,
			size     INTEGER NOT NULL,
			mod_time INTEGER NOT NULL,
			kind     TEXT NOT NULL,
			PRIMARY KEY (lib_id, path)
		)`,
		`CREATE INDEX IF NOT EXISTS idx_files_parent ON files(lib_id, parent)`,
		`CREATE INDEX IF NOT EXISTS idx_files_kind ON files(lib_id, kind, name)`,
		`CREATE INDEX IF NOT EXISTS idx_files_name ON files(name)`,
		// 存储分析:大文件按大小排序 / 筛选,趋势按库+时间聚合。
		// path 前缀查询已由主键 (lib_id, path) 覆盖。
		`CREATE INDEX IF NOT EXISTS idx_files_size ON files(size)`,
		`CREATE INDEX IF NOT EXISTS idx_files_lib_size ON files(lib_id, size)`,
		`CREATE INDEX IF NOT EXISTS idx_files_lib_time ON files(lib_id, mod_time)`,
		`CREATE TABLE IF NOT EXISTS meta (k TEXT PRIMARY KEY, v TEXT NOT NULL)`,
		`CREATE TABLE IF NOT EXISTS storage_snapshots (
			lib_id TEXT NOT NULL,
			ts     INTEGER NOT NULL,
			bytes  INTEGER NOT NULL,
			files  INTEGER NOT NULL,
			PRIMARY KEY (lib_id, ts)
		)`,
		`CREATE INDEX IF NOT EXISTS idx_snap_ts ON storage_snapshots(ts)`,
		`CREATE TABLE IF NOT EXISTS file_sig (
			lib_id   TEXT NOT NULL,
			path     TEXT NOT NULL,
			size     INTEGER NOT NULL,
			mod_time INTEGER NOT NULL,
			sig      TEXT NOT NULL,
			sig_at   INTEGER NOT NULL,
			PRIMARY KEY (lib_id, path)
		)`,
		`CREATE TABLE IF NOT EXISTS content (
			lib_id     TEXT NOT NULL,
			path       TEXT NOT NULL,
			mtime      INTEGER NOT NULL,
			size       INTEGER NOT NULL,
			text       TEXT NOT NULL,
			indexed_at INTEGER NOT NULL,
			PRIMARY KEY (lib_id, path)
		)`,
		`CREATE TABLE IF NOT EXISTS content_meta (k TEXT PRIMARY KEY, v TEXT NOT NULL)`,
		`CREATE INDEX IF NOT EXISTS idx_content_lib ON content(lib_id)`,
		// 整库扫描的临时承接表:结构与 files 一致,只按 lib_id 使用。
		`CREATE TABLE IF NOT EXISTS files_staging (
			lib_id   TEXT NOT NULL,
			path     TEXT NOT NULL,
			parent   TEXT NOT NULL,
			name     TEXT NOT NULL,
			is_dir   INTEGER NOT NULL,
			size     INTEGER NOT NULL,
			mod_time INTEGER NOT NULL,
			kind     TEXT NOT NULL,
			PRIMARY KEY (lib_id, path)
		)`,
	} {
		if _, err := ex.Exec(stmt); err != nil {
			return err
		}
	}
	return nil
}

// indexSchemaV2 为媒体时间轴补充 taken_time:
// 图片优先 EXIF 拍摄时间,没有 EXIF 时写入文件修改时间;
// 旧库升级时先用 mod_time 兜底,随后由 BackfillTakenTimes 在后台补齐 EXIF。
func indexSchemaV2(ex schemaExecer) error {
	for _, stmt := range []string{
		`ALTER TABLE files ADD COLUMN taken_time INTEGER NOT NULL DEFAULT 0`,
		`ALTER TABLE files_staging ADD COLUMN taken_time INTEGER NOT NULL DEFAULT 0`,
		`UPDATE files SET taken_time = mod_time WHERE taken_time = 0`,
		`CREATE INDEX IF NOT EXISTS idx_files_kind_taken ON files(kind, taken_time)`,
		`CREATE INDEX IF NOT EXISTS idx_files_lib_kind_taken ON files(lib_id, kind, taken_time)`,
	} {
		if _, err := ex.Exec(stmt); err != nil {
			return err
		}
	}
	return nil
}

// indexSchemaV3 为媒体库默认的「按名称排序」补一条与排序规则匹配的索引。
//
// 媒体库默认 order 是 `name COLLATE NOCASE`,而 idx_files_kind(lib_id, kind, name)
// 里 name 是 BINARY 序,SQLite 无法用它供序,只能把命中行全部取出再建临时 B 树排序:
// 实测 10 万张图片、limit 100 时 60.7 ms,深分页(offset 50000)高达 510 ms
// (第四轮审查 GO-P-12)。这条索引按 NOCASE 序存 name,让排序退化为顺序扫描。
//
// 选 (kind, name) 而不是 (lib_id, kind, name):媒体库接口允许不传 lib(跨库浏览),
// 那时 (lib_id, ...) 的最左列无等值约束就无法供序;把 kind 放最左后,两种情况都能
// 直接走索引顺序,lib_id 作为残余条件在索引条目上过滤即可。
func indexSchemaV3(ex schemaExecer) error {
	_, err := ex.Exec(
		`CREATE INDEX IF NOT EXISTS idx_files_kind_name_nocase ON files(kind, name COLLATE NOCASE)`)
	return err
}

// indexSchemaV4 为总览页的两条聚合查询补覆盖索引。
//
// /api/overview 每次轮询都会跑:
//
//  1. SELECT lib_id, COUNT(*), SUM(size) FROM files WHERE is_dir = 0 GROUP BY lib_id
//  2. SELECT kind, COUNT(*) FROM files GROUP BY kind
//
// 二者原本都退化为全表扫描(索引里缺 is_dir / kind 无法覆盖),耗时随文件数线性增长;
// 第四轮端到端基准实测 /api/overview P50 从 2 千文件的 1.0 ms 涨到 2 万文件的 9.1 ms
// (GO-P-18),而首页仪表盘会周期性轮询它。这里加两条索引让它们变成 index-only scan:
//   - idx_files_lib_nodir(lib_id, size) WHERE is_dir = 0:正好覆盖查询 1 需要的三列;
//   - idx_files_kind_only(kind):覆盖查询 2(它包含目录行 kind="dir",故不加 is_dir 过滤)。
func indexSchemaV4(ex schemaExecer) error {
	stmts := []string{
		`CREATE INDEX IF NOT EXISTS idx_files_lib_nodir ON files(lib_id, size) WHERE is_dir = 0`,
		`CREATE INDEX IF NOT EXISTS idx_files_kind_only ON files(kind)`,
	}
	for _, s := range stmts {
		if _, err := ex.Exec(s); err != nil {
			return err
		}
	}
	return nil
}

// indexSchemaV5 为媒体库时间轴统计(/api/media/stats)补一条部分覆盖索引。
//
// MediaStats 会跑三条聚合:总数、按年月分组、按父目录分组。三者共用同一个
// WHERE(kind = ? AND is_dir = 0 AND taken_time > 0 [AND lib_id = ?]),原本
// 每次都要回表取 is_dir / lib_id / taken_time,等于把命中行读三遍。
// 把这几列放进一条 is_dir = 0 的部分索引后,总数与年月分组退化为 index-only scan,
// 只有带 path 前缀/隐藏过滤时才需要回表(那时 path 不在索引里)。
//
// 列序把 taken_time 放在 lib_id 之前:查询的强约束是「kind = ? AND taken_time > ?」,
// 这样两条等值/范围条件都能直接落在索引前缀上,lib_id 作为残余条件在索引条目上过滤。
//
// 不放 path:path 很长,进索引会让索引体积翻倍、全量扫描时的建索引开销也翻倍,
// 而相册查询本来就只需要「每个父目录的最新一行」,回表成本远低于常驻的索引膨胀。
func indexSchemaV5(ex schemaExecer) error {
	_, err := ex.Exec(
		`CREATE INDEX IF NOT EXISTS idx_files_media_stats
			ON files(kind, taken_time, lib_id, parent) WHERE is_dir = 0`)
	return err
}

// indexSchemaV6 为「按类型列文件」(/api/files/by-kind)补排序索引。
//
// 该接口固定 `WHERE is_dir = 0 AND kind = ? ... ORDER BY mod_time DESC LIMIT ? OFFSET ?`。
// 原索引都以 name / taken_time / size 排序,mod_time 只能靠「把命中行全取出来再建
// 临时 B 树排序」,文档类一次翻页就要把几万行读进来。补 (kind, mod_time) 后
// kind 等值 + 下一列有序,排序直接由索引顺序满足,翻页只需读 LIMIT 那么多行。
func indexSchemaV6(ex schemaExecer) error {
	_, err := ex.Exec(
		`CREATE INDEX IF NOT EXISTS idx_files_kind_modtime ON files(kind, mod_time)`)
	return err
}

// NeedsScan reports whether the index is older than maxAge (or never built).
func (ix *Index) NeedsScan(maxAge time.Duration) bool {
	ix.mu.Lock()
	defer ix.mu.Unlock()
	return ix.lastScan.IsZero() || time.Since(ix.lastScan) > maxAge
}

// lastScanText formats the last scan time for logs.
func (ix *Index) lastScanText() string {
	ix.mu.Lock()
	defer ix.mu.Unlock()
	if ix.lastScan.IsZero() {
		return "从未"
	}
	return time.Since(ix.lastScan).Round(time.Minute).String() + "前"
}

func (ix *Index) Close() error { return ix.db.Close() }

// Ping 对索引数据库执行一次轻量查询,供健康检查使用。
func (ix *Index) Ping() error {
	var one int
	return ix.db.QueryRow(`SELECT 1`).Scan(&one)
}

// refreshCount recomputes non-dir file count.
func (ix *Index) refreshCount() error {
	var n int
	if err := ix.db.QueryRow(`SELECT COUNT(*) FROM files WHERE is_dir = 0`).Scan(&n); err != nil {
		return err
	}
	ix.mu.Lock()
	ix.fileCount = n
	ix.mu.Unlock()
	return nil
}

// withWrite 在持有 writeMu 的情况下执行 fn(用于零散的单条写语句,
// 避免与其它索引写者撞 SQLITE_BUSY)。
func (ix *Index) withWrite(fn func() error) error {
	ix.writeMu.Lock()
	defer ix.writeMu.Unlock()
	return fn()
}

// ============================================================
//  存储空间趋势快照
// ============================================================

// Snapshot 记录当前各库的占用快照;同一小时只保留一条;顺便清理 400 天前的数据。
func (ix *Index) Snapshot() error {
	ts := time.Now().Truncate(time.Hour).Unix()
	rows, err := ix.db.Query(
		`SELECT lib_id, COUNT(*), COALESCE(SUM(size), 0) FROM files WHERE is_dir = 0 GROUP BY lib_id`)
	if err != nil {
		return err
	}
	type snap struct {
		libID string
		files int64
		bytes int64
	}
	var snaps []snap
	for rows.Next() {
		var s snap
		if err := rows.Scan(&s.libID, &s.files, &s.bytes); err != nil {
			_ = rows.Close()
			return err
		}
		snaps = append(snaps, s)
	}
	if err := rows.Err(); err != nil {
		_ = rows.Close()
		return err
	}
	_ = rows.Close()

	// 写事务与其它索引写者互斥(WAL 单写者),避免 SQLITE_BUSY。
	ix.writeMu.Lock()
	defer ix.writeMu.Unlock()
	tx, err := ix.db.Begin()
	if err != nil {
		return err
	}
	committed := false
	defer func() {
		if !committed {
			_ = tx.Rollback()
		}
	}()
	for _, s := range snaps {
		if _, err := tx.Exec(`INSERT OR REPLACE INTO storage_snapshots
			(lib_id, ts, bytes, files) VALUES (?,?,?,?)`, s.libID, ts, s.bytes, s.files); err != nil {
			return err
		}
	}
	// 清理 400 天前的历史,避免快照表无限增长。
	if _, err := tx.Exec(`DELETE FROM storage_snapshots WHERE ts < ?`,
		time.Now().Unix()-400*86400); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	committed = true
	return nil
}
