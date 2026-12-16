package main

import (
	"database/sql"
	"fmt"
	"io/fs"
	"log"
	"os"
	"path"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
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

// ScanAll rescans every enabled library in the background (non-blocking).
func (ix *Index) ScanAll(cfg *Config) {
	cfgSnapshot := *cfg
	cfgSnapshot.Libraries = append([]Library(nil), cfg.Libraries...)
	for i := range cfgSnapshot.Libraries {
		cfgSnapshot.Libraries[i].Exclude = append([]string(nil), cfgSnapshot.Libraries[i].Exclude...)
	}

	ix.mu.Lock()
	if ix.scanning {
		ix.mu.Unlock()
		return
	}
	ix.scanning = true
	ix.scanNote = "扫描中…"
	ix.mu.Unlock()

	go func() {
		start := time.Now()
		vaultDir := vaultDirForConfig(&cfgSnapshot)
		var scanErrors []string
		scannedLibs := make(map[string]bool)
		for _, lib := range cfgSnapshot.Libraries {
			if !lib.Enabled {
				continue
			}
			if _, err := os.Stat(lib.Path); err != nil {
				scanErrors = append(scanErrors, fmt.Sprintf("%s: 存储库不可用: %v", lib.Name, err))
				log.Printf("库 %s 不可用,保留旧索引: %v", lib.Name, err)
				continue
			}
			if err := ix.scanLib(&cfgSnapshot, lib, vaultDir); err != nil {
				scanErrors = append(scanErrors, fmt.Sprintf("%s: %v", lib.Name, err))
				log.Printf("库 %s 索引扫描失败,保留旧索引: %v", lib.Name, err)
				continue
			}
			scannedLibs[lib.ID] = true
		}
		if len(scanErrors) == 0 {
			if err := ix.removeUnconfiguredLibraries(scannedLibs); err != nil {
				scanErrors = append(scanErrors, "清理已移除存储库索引失败: "+err.Error())
			}
		}
		if err := ix.refreshCount(); err != nil {
			scanErrors = append(scanErrors, "统计索引失败: "+err.Error())
		}
		// 全量扫描后刷新查询计划统计。
		// 没有 sqlite_stat1 时 SQLite 只能靠默认启发式挑索引,会挑中「范围更紧但要回表」
		// 的旧索引,把覆盖索引晾在一边(实测 /api/media/stats 仍走 idx_files_kind_taken)。
		// PRAGMA optimize 只对「统计缺失或已显著偏移」的表做 ANALYZE,开销远小于全量 ANALYZE。
		if err := ix.withWrite(func() error {
			_, err := ix.db.Exec(`PRAGMA optimize`)
			return err
		}); err != nil {
			log.Printf("刷新查询计划统计失败(仅影响索引选择): %v", err)
		}
		scanFinished := time.Now()
		if len(scanErrors) == 0 {
			err := ix.withWrite(func() error {
				_, err := ix.db.Exec(`INSERT OR REPLACE INTO meta(k, v) VALUES ('last_scan', ?)`,
					strconv.FormatInt(scanFinished.Unix(), 10))
				return err
			})
			if err != nil {
				scanErrors = append(scanErrors, "保存扫描时间失败: "+err.Error())
			}
		}
		// 扫描成功后记一条空间快照(失败只记日志,不影响扫描结果)。
		if len(scanErrors) == 0 {
			if err := ix.Snapshot(); err != nil {
				log.Printf("记录存储空间快照失败: %v", err)
			}
		}
		ix.mu.Lock()
		ix.scanning = false
		if len(scanErrors) == 0 {
			ix.lastScan = scanFinished
			ix.scanNote = fmt.Sprintf("完成,共 %d 个文件,用时 %s", ix.fileCount, time.Since(start).Round(time.Second))
		} else {
			ix.scanNote = "部分失败: " + strings.Join(scanErrors, "; ")
		}
		note := ix.scanNote
		ix.mu.Unlock()
		log.Printf("索引扫描结束: %s (用时 %s)", note, time.Since(start).Round(time.Second))
		// 扫描结束后触发内容索引增量入队(异步,不阻塞)。
		ix.fireAfterIndex()
		// 扫描改写了整张表:标记索引活动时间并让总览聚合缓存整体失效。
		ix.touchActivity()
		ix.invalidateOverviewAggAll()
	}()
}

func (ix *Index) removeUnconfiguredLibraries(enabled map[string]bool) error {
	ix.writeMu.Lock()
	defer ix.writeMu.Unlock()
	tx, err := ix.db.Begin()
	if err != nil {
		return err
	}
	defer func() { _ = tx.Rollback() }()

	rows, err := tx.Query(`SELECT DISTINCT lib_id FROM files`)
	if err != nil {
		return err
	}
	var stale []string
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err != nil {
			_ = rows.Close()
			return err
		}
		if !enabled[id] {
			stale = append(stale, id)
		}
	}
	if err := rows.Err(); err != nil {
		_ = rows.Close()
		return err
	}
	if err := rows.Close(); err != nil {
		return err
	}
	for _, id := range stale {
		if err := dropNameFTSRows(tx, `lib_id = ?`, id); err != nil {
			return err
		}
		if _, err := tx.Exec(`DELETE FROM files WHERE lib_id = ?`, id); err != nil {
			return err
		}
	}
	return tx.Commit()
}

// scanLib rebuilds one library's rows via a staging table:
// the walk writes files_staging in short batch transactions, and only the final
// swap (delete old rows + copy staging) touches the real index in a short
// transaction. Failed walks keep the old index because nothing was swapped.
func (ix *Index) scanLib(cfg *Config, lib Library, vaultDir string) error {
	// 上一次异常退出可能留下该库的 staging 行;先清掉保证本次从头开始。
	if err := ix.clearStaging(lib.ID); err != nil {
		return err
	}
	count, err := ix.stageLib(cfg, lib, vaultDir)
	if err != nil {
		if cleanErr := ix.clearStaging(lib.ID); cleanErr != nil {
			log.Printf("清理临时索引 %s 失败: %v", lib.ID, cleanErr)
		}
		return err
	}
	if err := ix.swapStaging(lib.ID); err != nil {
		if cleanErr := ix.clearStaging(lib.ID); cleanErr != nil {
			log.Printf("清理临时索引 %s 失败: %v", lib.ID, cleanErr)
		}
		return err
	}
	log.Printf("库 %s 索引完成: %d 项", lib.Name, count)
	return nil
}

// stageLib 遍历存储库并把索引行写入 files_staging(每 2000 行一个短事务)。
// 文件系统遍历期间不持有正式索引的写锁。
func (ix *Index) stageLib(cfg *Config, lib Library, vaultDir string) (int, error) {
	type row struct {
		path, parent, name, kind string
		isDir                    bool
		size, modTime, takenTime int64
	}
	batch := make([]row, 0, 2000)
	flush := func() error {
		if len(batch) == 0 {
			return nil
		}
		ix.writeMu.Lock()
		defer ix.writeMu.Unlock()
		tx, err := ix.db.Begin()
		if err != nil {
			return err
		}
		stmt, err := tx.Prepare(`INSERT OR REPLACE INTO files_staging
			(lib_id,path,parent,name,is_dir,size,mod_time,kind,taken_time) VALUES (?,?,?,?,?,?,?,?,?)`)
		if err != nil {
			_ = tx.Rollback()
			return err
		}
		for _, r := range batch {
			id := 0
			if r.isDir {
				id = 1
			}
			if _, err := stmt.Exec(lib.ID, r.path, r.parent, r.name, id, r.size, r.modTime, r.kind, r.takenTime); err != nil {
				_ = stmt.Close()
				_ = tx.Rollback()
				return err
			}
		}
		if err := stmt.Close(); err != nil {
			_ = tx.Rollback()
			return err
		}
		if err := tx.Commit(); err != nil {
			return err
		}
		batch = batch[:0]
		return nil
	}

	count := 0
	walkErr := filepath.WalkDir(lib.Path, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return err
		}
		if dec := indexWalkDecision(cfg, &lib, vaultDir, p, d); dec.skip {
			if dec.skipSubtree {
				return filepath.SkipDir
			}
			return nil
		}
		if p == filepath.Clean(lib.Path) {
			return nil
		}
		var perr error
		// 单个条目的元数据读取走后台 IO 限流,避免后台扫描抢满磁盘。
		withBGIO(func() {
			vpath := VirtualPath(&lib, p)
			parentV := DirVirtual(vpath)
			info, ierr := d.Info()
			if ierr != nil {
				perr = ierr
				return
			}
			size := info.Size()
			mt := info.ModTime().Unix()
			kind := "other"
			if d.IsDir() {
				kind = "dir"
			} else {
				kind = kindForExt(fileExt(p))
			}
			// 图片优先用 EXIF 拍摄时间,没有 EXIF 时回退修改时间。
			taken := mt
			if kind == "image" {
				if ts := exifShotTime(p); ts > 0 {
					taken = ts
				}
			}
			batch = append(batch, row{vpath, parentV, d.Name(), kind, d.IsDir(), size, mt, taken})
			count++
			if len(batch) >= 2000 {
				if err := flush(); err != nil {
					perr = err
					return
				}
				ix.mu.Lock()
				ix.scanNote = fmt.Sprintf("扫描 %s: 已处理 %d…", lib.Name, count)
				ix.mu.Unlock()
			}
		})
		return perr
	})
	if walkErr != nil {
		return count, walkErr
	}
	if err := flush(); err != nil {
		return count, err
	}
	return count, nil
}

// swapStaging 在一个短事务里用 staging 行替换该库的正式索引。
func (ix *Index) swapStaging(libID string) error {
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
	// 文件名索引与正式表在同一事务内按「整库」批量同步:
	// 先按库删 FTS 条目,插入新行后按库回填,避免逐行触发器的 28 倍开销。
	if err := dropNameFTSRows(tx, `lib_id = ?`, libID); err != nil {
		return err
	}
	if _, err := tx.Exec(`DELETE FROM files WHERE lib_id = ?`, libID); err != nil {
		return err
	}
	if _, err := tx.Exec(`INSERT INTO files
		(lib_id,path,parent,name,is_dir,size,mod_time,kind,taken_time)
		SELECT lib_id,path,parent,name,is_dir,size,mod_time,kind,taken_time
		FROM files_staging WHERE lib_id = ?`, libID); err != nil {
		return err
	}
	if err := addNameFTSRows(tx, `lib_id = ?`, libID); err != nil {
		return err
	}
	if _, err := tx.Exec(`DELETE FROM files_staging WHERE lib_id = ?`, libID); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	committed = true
	return nil
}

// clearStaging 丢弃某个库尚未切换的临时索引行。
func (ix *Index) clearStaging(libID string) error {
	ix.writeMu.Lock()
	defer ix.writeMu.Unlock()
	_, err := ix.db.Exec(`DELETE FROM files_staging WHERE lib_id = ?`, libID)
	return err
}

// walkDecision says how the indexer treats one walked entry.
type walkDecision struct {
	skip        bool // do not index this entry
	skipSubtree bool // do not descend (the entry is a hidden/excluded dir)
}

// indexWalkDecision mirrors the index filter rules (vault, library trash
// folder, excluded sub-paths, .part temp files) for both full scans and
// incremental updates.
func indexWalkDecision(cfg *Config, lib *Library, vaultDir, p string, d fs.DirEntry) walkDecision {
	if vaultDir != "" && withinRoot(vaultDir, p) {
		return walkDecision{skip: true, skipSubtree: d.IsDir()}
	}
	if withinRoot(trashDirFor(lib), p) {
		return walkDecision{skip: true, skipSubtree: d.IsDir()}
	}
	// 跳过操作系统回收站/卷影信息/页面文件/保险箱隐藏目录等无意义数据
	if isSystemHiddenEntry(d.Name(), d.IsDir()) {
		return walkDecision{skip: true, skipSubtree: d.IsDir()}
	}
	if d.IsDir() && cfg.ExcludedAbs(lib, p) {
		return walkDecision{skip: true, skipSubtree: true}
	}
	if !d.IsDir() && strings.HasSuffix(strings.ToLower(d.Name()), ".part") {
		return walkDecision{skip: true}
	}
	return walkDecision{}
}

// ============================================================
//  增量索引更新
// ============================================================

// IndexChange is one incremental index update: remove an old virtual path (or
// whole subtree) and/or re-index a new one.
type IndexChange struct {
	Remove string
	Add    string
}

// UpdatePaths applies incremental index changes in the background
// (non-blocking). Changes submitted while a full scan is running are skipped —
// the in-flight full scan rebuilds everything anyway.
func (ix *Index) UpdatePaths(cfg *Config, changes ...IndexChange) {
	if len(changes) == 0 {
		return
	}
	ix.mu.Lock()
	busy := ix.scanning
	ix.mu.Unlock()
	if busy {
		return
	}
	cfgSnapshot := *cfg
	cfgSnapshot.Libraries = append([]Library(nil), cfg.Libraries...)
	for i := range cfgSnapshot.Libraries {
		cfgSnapshot.Libraries[i].Exclude = append([]string(nil), cfgSnapshot.Libraries[i].Exclude...)
	}
	go func() {
		vaultDir := vaultDirForConfig(&cfgSnapshot)
		touched := map[string]bool{}
		for _, ch := range changes {
			if ch.Remove != "" {
				id := libIDOf(ch.Remove)
				ix.removeSubtreeRows(id, ch.Remove)
				if id != "" {
					touched[id] = true
				}
			}
			if ch.Add != "" {
				if id := libIDOf(ch.Add); id != "" {
					touched[id] = true
				}
				if err := ix.updateSubtree(&cfgSnapshot, ch.Add, vaultDir); err != nil {
					log.Printf("增量索引 %s 失败: %v", ch.Add, err)
				}
			}
		}
		if err := ix.refreshCount(); err != nil {
			log.Printf("更新索引计数失败: %v", err)
		}
		// 上传/删除/移动都会走这里:标记索引活动时间,并只让受影响库的聚合缓存失效。
		ix.touchActivity()
		for id := range touched {
			ix.invalidateOverviewAgg(id)
		}
	}()
}

// libIDOf returns the library id part of a virtual path ("" when empty).
func libIDOf(vpath string) string {
	vpath = strings.TrimPrefix(vpath, "/")
	if i := strings.Index(vpath, "/"); i >= 0 {
		return vpath[:i]
	}
	return vpath
}

// removeSubtreeRows drops one row (file) or a whole subtree (directory).
func (ix *Index) removeSubtreeRows(libID, vpath string) {
	vpath = path.Clean("/" + strings.TrimPrefix(vpath, "/"))
	pat := likeEscape(vpath) + "/%"
	const cond = `lib_id = ? AND (path = ? COLLATE NOCASE OR path LIKE ? ESCAPE '\')`
	_ = ix.withWrite(func() error {
		if err := dropNameFTSRows(ix.db, cond, libID, vpath, pat); err != nil {
			log.Printf("移除文件名索引 %s 失败: %v", vpath, err)
		}
		if _, err := ix.db.Exec(`DELETE FROM files WHERE `+cond, libID, vpath, pat); err != nil {
			log.Printf("移除索引 %s 失败: %v", vpath, err)
		}
		return nil
	})
}

// likeEscape escapes SQL LIKE wildcards so a path matches literally.
func likeEscape(s string) string {
	s = strings.ReplaceAll(s, `\`, `\\`)
	s = strings.ReplaceAll(s, `%`, `\%`)
	return strings.ReplaceAll(s, `_`, `\_`)
}

// libFromVPath finds the enabled library of a virtual path inside the config
// snapshot and returns it with the slash-separated library-relative path.
func libFromVPath(cfg *Config, vpath string) (*Library, string, bool) {
	vpath = path.Clean("/" + strings.TrimPrefix(vpath, "/"))
	parts := strings.Split(strings.TrimPrefix(vpath, "/"), "/")
	if parts[0] == "" {
		return nil, "", false
	}
	for i := range cfg.Libraries {
		lib := &cfg.Libraries[i]
		if lib.ID == parts[0] && lib.Enabled && lib.Path != "" {
			rel := ""
			if len(parts) > 1 {
				rel = strings.Join(parts[1:], "/")
			}
			return lib, rel, true
		}
	}
	return nil, "", false
}

// updateSubtree (re-)indexes one virtual path: a file becomes a single row,
// a directory is walked with the same filters as a full scan. Missing or
// filtered paths just clear their stale rows.
func (ix *Index) updateSubtree(cfg *Config, vpath, vaultDir string) error {
	lib, rel, ok := libFromVPath(cfg, vpath)
	if !ok {
		return nil
	}
	if rel == "" {
		// 整个库路径:退化为单库重扫
		if _, err := os.Stat(lib.Path); err != nil {
			return nil
		}
		return ix.scanLib(cfg, *lib, vaultDir)
	}
	abs := filepath.Join(lib.Path, filepath.FromSlash(rel))
	info, err := os.Stat(abs)
	if err != nil {
		ix.removeSubtreeRows(lib.ID, vpath)
		return nil
	}
	if info.IsDir() {
		if cfg.ExcludedAbs(lib, abs) ||
			(vaultDir != "" && withinRoot(vaultDir, abs)) ||
			withinRoot(trashDirFor(lib), abs) {
			ix.removeSubtreeRows(lib.ID, vpath)
			return nil
		}
	} else if strings.HasSuffix(strings.ToLower(info.Name()), ".part") {
		ix.removeSubtreeRows(lib.ID, vpath)
		return nil
	}
	if err := ix.ensureAncestorRows(lib, abs); err != nil {
		return err
	}
	return ix.insertSubtree(cfg, lib, vaultDir, abs)
}

// ensureAncestorRows makes sure every directory between the library root and
// abs (exclusive) has an index row, in case the dir chain is brand new.
func (ix *Index) ensureAncestorRows(lib *Library, abs string) error {
	root := filepath.Clean(lib.Path)
	dir := filepath.Clean(abs)
	if !withinRoot(root, dir) {
		return nil
	}
	var ancestors []string
	for {
		dir = filepath.Dir(dir)
		if !withinRoot(root, dir) || filepath.Clean(dir) == root {
			break
		}
		ancestors = append(ancestors, dir)
	}
	type ancestorRow struct {
		vp string
		mt int64
	}
	var rows []ancestorRow
	for i := len(ancestors) - 1; i >= 0; i-- {
		p := ancestors[i]
		info, err := os.Stat(p)
		if err != nil || !info.IsDir() {
			continue
		}
		rows = append(rows, ancestorRow{vp: VirtualPath(lib, p), mt: info.ModTime().Unix()})
	}
	return ix.withWrite(func() error {
		for _, r := range rows {
			if _, err := ix.db.Exec(`INSERT OR IGNORE INTO files
				(lib_id,path,parent,name,is_dir,size,mod_time,kind,taken_time) VALUES (?,?,?,?,1,0,?,?,?)`,
				lib.ID, r.vp, DirVirtual(r.vp), filepath.Base(r.vp), r.mt, "dir", r.mt); err != nil {
				return err
			}
		}
		return nil
	})
}

// insertSubtree walks abs and inserts/replaces index rows for it and its
// descendants (single tx; on error the old rows are kept).
func (ix *Index) insertSubtree(cfg *Config, lib *Library, vaultDir, abs string) error {
	// 写事务(walk+upsert 单事务)与其它索引写者互斥(WAL 单写者),避免 SQLITE_BUSY。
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
	stmt, err := tx.Prepare(`INSERT OR REPLACE INTO files
		(lib_id,path,parent,name,is_dir,size,mod_time,kind,taken_time) VALUES (?,?,?,?,?,?,?,?,?)`)
	if err != nil {
		return err
	}
	defer func() { _ = stmt.Close() }()

	walkErr := filepath.WalkDir(abs, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return err
		}
		if dec := indexWalkDecision(cfg, lib, vaultDir, p, d); dec.skip {
			if dec.skipSubtree {
				return filepath.SkipDir
			}
			return nil
		}
		var perr error
		// 单文件/单目录的 upsert 走后台 IO 限流。
		withBGIO(func() {
			pi, ierr := d.Info()
			if ierr != nil {
				perr = ierr
				return
			}
			vpath := VirtualPath(lib, p)
			kind := "other"
			id := 0
			if d.IsDir() {
				kind = "dir"
				id = 1
			} else {
				kind = kindForExt(fileExt(p))
			}
			mt := pi.ModTime().Unix()
			taken := mt
			if kind == "image" {
				if ts := exifShotTime(p); ts > 0 {
					taken = ts
				}
			}
			if _, err := stmt.Exec(lib.ID, vpath, DirVirtual(vpath), d.Name(), id, pi.Size(), mt, kind, taken); err != nil {
				perr = err
			}
		})
		return perr
	})
	if walkErr != nil {
		return walkErr
	}
	if err := stmt.Close(); err != nil {
		return err
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	committed = true
	return nil
}

// RescanLib rescans one library in the background (used after a library is
// added, renamed, re-pointed or its exclusion rules change). Skipped when a
// scan is already running or the library is disabled/unknown.
func (ix *Index) RescanLib(cfg *Config, libID string) {
	cfgSnapshot := *cfg
	cfgSnapshot.Libraries = append([]Library(nil), cfg.Libraries...)
	for i := range cfgSnapshot.Libraries {
		cfgSnapshot.Libraries[i].Exclude = append([]string(nil), cfgSnapshot.Libraries[i].Exclude...)
	}
	var lib *Library
	for i := range cfgSnapshot.Libraries {
		if cfgSnapshot.Libraries[i].ID == libID {
			lib = &cfgSnapshot.Libraries[i]
			break
		}
	}
	if lib == nil || !lib.Enabled {
		return
	}
	ix.mu.Lock()
	busy := ix.scanning
	ix.mu.Unlock()
	if busy {
		return
	}
	go func() {
		if _, err := os.Stat(lib.Path); err != nil {
			log.Printf("库 %s 不可用,跳过增量扫描: %v", lib.Name, err)
			return
		}
		if err := ix.scanLib(&cfgSnapshot, *lib, vaultDirForConfig(&cfgSnapshot)); err != nil {
			log.Printf("库 %s 增量扫描失败,保留旧索引: %v", lib.Name, err)
			return
		}
		if err := ix.refreshCount(); err != nil {
			log.Printf("更新索引计数失败: %v", err)
		}
		// 单个库刷新会改写该库全部行:标记活动时间并让该库的聚合缓存失效。
		ix.touchActivity()
		ix.invalidateOverviewAgg(libID)
	}()
}

// ============================================================
//  周期性增量对账:发现资源管理器等外部改动。
// ============================================================

// reconcileRow 是磁盘上「应有」的一条索引行。
type reconcileRow struct {
	path, parent, name, kind string
	isDir                    bool
	size, modTime            int64
}

// ReconcileLib 用 WalkDir 得到磁盘上应有的行,与该库现有 DB 行做差异比较,
// 仅对差异写入(新增/大小/时间/类型变化 → INSERT OR REPLACE;库有盘无 → 删除),
// 单事务提交。库不可用(os.Stat 失败)保留旧索引返回 nil;全量扫描进行中则跳过。
func (ix *Index) ReconcileLib(cfg *Config, lib Library) error {
	ix.mu.Lock()
	scanning := ix.scanning
	ix.mu.Unlock()
	if scanning {
		return nil
	}
	if _, err := os.Stat(lib.Path); err != nil {
		log.Printf("库 %s 不可用,跳过对账,保留旧索引: %v", lib.Name, err)
		return nil
	}
	vaultDir := vaultDirForConfig(cfg)

	disk := make(map[string]reconcileRow)
	walkErr := filepath.WalkDir(lib.Path, func(p string, d fs.DirEntry, err error) error {
		if err != nil {
			return err
		}
		if dec := indexWalkDecision(cfg, &lib, vaultDir, p, d); dec.skip {
			if dec.skipSubtree {
				return filepath.SkipDir
			}
			return nil
		}
		if p == filepath.Clean(lib.Path) {
			return nil
		}
		var perr error
		// 对账逐文件读取元数据,同样纳入后台 IO 限流。
		withBGIO(func() {
			info, ierr := d.Info()
			if ierr != nil {
				perr = ierr
				return
			}
			vpath := VirtualPath(&lib, p)
			kind := "other"
			if d.IsDir() {
				kind = "dir"
			} else {
				kind = kindForExt(fileExt(p))
			}
			disk[vpath] = reconcileRow{
				path: vpath, parent: DirVirtual(vpath), name: d.Name(), kind: kind,
				isDir: d.IsDir(), size: info.Size(), modTime: info.ModTime().Unix(),
			}
		})
		return perr
	})
	if walkErr != nil {
		return walkErr
	}

	// 读取该库现有 DB 行(is_dir → int)。
	type dbRow struct {
		isDir   int
		size    int64
		modTime int64
	}
	dbRows := make(map[string]dbRow)
	rows, err := ix.db.Query(`SELECT path,is_dir,size,mod_time FROM files WHERE lib_id = ?`, lib.ID)
	if err != nil {
		return err
	}
	for rows.Next() {
		var p string
		var r dbRow
		if err := rows.Scan(&p, &r.isDir, &r.size, &r.modTime); err != nil {
			_ = rows.Close()
			return err
		}
		dbRows[p] = r
	}
	if err := rows.Err(); err != nil {
		_ = rows.Close()
		return err
	}
	_ = rows.Close()

	// 差异写事务与其它索引写者互斥(WAL 单写者),避免 SQLITE_BUSY。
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

	var changed, removed int
	for vpath, r := range disk {
		id := 0
		if r.isDir {
			id = 1
		}
		old, ok := dbRows[vpath]
		if !ok || old.isDir != id || old.size != r.size || old.modTime != r.modTime {
			// 只对本次变化的图片计算 EXIF,避免对账时读取全部图片头部。
			taken := r.modTime
			if r.kind == "image" {
				abs := filepath.Join(lib.Path, filepath.FromSlash(strings.TrimPrefix(vpath, "/"+lib.ID)))
				if ts := exifShotTime(abs); ts > 0 {
					taken = ts
				}
			}
			// INSERT OR REPLACE 会删旧行再插新行,rowid 随之变化,
			// 所以先按 (库, 路径) 清掉旧的文件名索引条目,写完再补新的。
			if err := dropNameFTSRows(tx, `lib_id = ? AND path = ?`, lib.ID, r.path); err != nil {
				return err
			}
			if _, err := tx.Exec(`INSERT OR REPLACE INTO files
				(lib_id,path,parent,name,is_dir,size,mod_time,kind,taken_time) VALUES (?,?,?,?,?,?,?,?,?)`,
				lib.ID, r.path, r.parent, r.name, id, r.size, r.modTime, r.kind, taken); err != nil {
				return err
			}
			if err := addNameFTSRows(tx, `lib_id = ? AND path = ?`, lib.ID, r.path); err != nil {
				return err
			}
			changed++
		}
		delete(dbRows, vpath)
	}
	// 剩余即「库有盘无」的残留行,删除。
	for vpath := range dbRows {
		if err := dropNameFTSRows(tx, `lib_id = ? AND path = ?`, lib.ID, vpath); err != nil {
			return err
		}
		if _, err := tx.Exec(`DELETE FROM files WHERE lib_id = ? AND path = ?`, lib.ID, vpath); err != nil {
			return err
		}
		removed++
	}
	if err := tx.Commit(); err != nil {
		return err
	}
	committed = true
	if changed > 0 || removed > 0 {
		log.Printf("库 %s 对账: 新增/更新 %d 项,移除 %d 项", lib.Name, changed, removed)
	}
	return nil
}

// ReconcileAll 对每个启用库调用 ReconcileLib,最后刷新计数。
// reconciling 受 ix.mu 保护,防止重入;全量扫描进行中直接跳过。
func (ix *Index) ReconcileAll(cfg *Config) {
	cfgSnapshot := *cfg
	cfgSnapshot.Libraries = append([]Library(nil), cfg.Libraries...)
	for i := range cfgSnapshot.Libraries {
		cfgSnapshot.Libraries[i].Exclude = append([]string(nil), cfgSnapshot.Libraries[i].Exclude...)
		cfgSnapshot.Libraries[i].MediaHide = append([]string(nil), cfgSnapshot.Libraries[i].MediaHide...)
	}

	ix.mu.Lock()
	if ix.scanning || ix.reconciling {
		ix.mu.Unlock()
		return
	}
	ix.reconciling = true
	ix.mu.Unlock()
	defer func() {
		ix.mu.Lock()
		ix.reconciling = false
		ix.mu.Unlock()
	}()

	for _, lib := range cfgSnapshot.Libraries {
		if !lib.Enabled {
			continue
		}
		if err := ix.ReconcileLib(&cfgSnapshot, lib); err != nil {
			log.Printf("库 %s 对账失败,保留旧索引: %v", lib.Name, err)
		}
	}
	if err := ix.refreshCount(); err != nil {
		log.Printf("更新索引计数失败: %v", err)
	}
	// 对账完成后记一条空间快照(失败只记日志,不影响对账结果)。
	if err := ix.Snapshot(); err != nil {
		log.Printf("记录存储空间快照失败: %v", err)
	}
	// 对账结束后触发内容索引增量入队(异步,不阻塞)。
	ix.fireAfterIndex()
	// 对账可能修复了大量行:标记活动时间并让总览聚合缓存整体失效。
	ix.touchActivity()
	ix.invalidateOverviewAggAll()
}

// RemoveLibRows drops every indexed row of one library (used when a library is
// removed from the config or disabled).
func (ix *Index) RemoveLibRows(libID string) {
	go func() {
		var err error
		_ = ix.withWrite(func() error {
			if ferr := dropNameFTSRows(ix.db, `lib_id = ?`, libID); ferr != nil {
				log.Printf("移除库 %s 文件名索引失败: %v", libID, ferr)
			}
			_, err = ix.db.Exec(`DELETE FROM files WHERE lib_id = ?`, libID)
			return err
		})
		if err != nil {
			log.Printf("移除库 %s 索引失败: %v", libID, err)
			return
		}
		if err := ix.refreshCount(); err != nil {
			log.Printf("更新索引计数失败: %v", err)
		}
		ix.touchActivity()
		ix.invalidateOverviewAggAll()
	}()
}

func kindForExt(ext string) string {
	switch {
	case isVideoExt(ext):
		return "video"
	case isImageExt(ext):
		return "image"
	case ext == "mp3" || ext == "flac" || ext == "wav" || ext == "aac" || ext == "ogg" || ext == "m4a" || ext == "wma":
		return "audio"
	}
	return "other"
}

// Search modes used by Index.Search and GET /api/search?type=.
const (
	SearchModeFile = "file"
	SearchModeDir  = "dir"
	SearchModeAll  = "all"
)

// normalizeSearchMode 把外部传入的 mode 归一到 file/dir/all,未知值按 file 处理。
func normalizeSearchMode(mode string) string {
	switch strings.ToLower(strings.TrimSpace(mode)) {
	case SearchModeDir:
		return SearchModeDir
	case SearchModeAll:
		return SearchModeAll
	}
	return SearchModeFile
}

// BackupNameSize 是备份去重查询的一项:文件名 + 大小。
type BackupNameSize struct {
	Name string `json:"name"`
	Size int64  `json:"size"`
}

// FindBackupMatches 判断备份目录(含子目录)中是否已有同名同大小的文件。
// 仅供相册备份去重使用:同名同大小视为同一份,避免整理到子目录后再次上传。
//
// 去重候选先在 Go 侧合并成 distinct (name,size),再用一条 VALUES 查询批量判存,
// 避免逐项一次 DB 往返(N+1)。dir 前缀对所有候选项相同,只有 name/size 逐项变化。
// 多项同 (name,size) 时,命中会把这些下标一起标 true,与逐项查询结果一致。
func (ix *Index) FindBackupMatches(libID, dir string, items []BackupNameSize) []bool {
	out := make([]bool, len(items))
	if ix == nil || len(items) == 0 {
		return out
	}
	prefix := likeEscape(strings.TrimSuffix(dir, "/")+"/") + "%"

	type cand struct {
		name string
		size int64
	}
	cands := make([]cand, 0, len(items))
	pos := make([][]int, 0, len(items)) // pos[j] = 命中第 j 个候选时应标 true 的下标
	seen := make(map[string]int, len(items))
	for i, it := range items {
		if it.Name == "" || it.Size < 0 {
			continue
		}
		key := strings.ToLower(it.Name) + "|" + strconv.FormatInt(it.Size, 10)
		if j, ok := seen[key]; ok {
			pos[j] = append(pos[j], i)
			continue
		}
		seen[key] = len(cands)
		cands = append(cands, cand{name: it.Name, size: it.Size})
		pos = append(pos, []int{i})
	}
	if len(cands) == 0 {
		return out
	}

	// 说明:modernc.org/sqlite 的 SQLite 构建不支持子查询列别名 `(VALUES ...) AS v(a,b)`,
	// 因此用默认列名 column1/column2 引用 VALUES 的两列。
	var sb strings.Builder
	sb.WriteString(`SELECT column1, column2 FROM (VALUES `)
	args := make([]any, 0, len(cands)*2+2)
	for i, c := range cands {
		if i > 0 {
			sb.WriteByte(',')
		}
		sb.WriteString(`(?,?)`)
		args = append(args, c.name, c.size)
	}
	sb.WriteString(`) WHERE EXISTS (SELECT 1 FROM files f
		WHERE f.lib_id = ? AND f.is_dir = 0 AND f.name = column1 COLLATE NOCASE AND f.size = column2
			AND f.path LIKE ? ESCAPE '\')`)
	args = append(args, libID, prefix)

	rows, err := ix.db.Query(sb.String(), args...)
	if err != nil {
		return out // 查询失败按「都不存在」处理,与原逐项查询出错时的行为一致
	}
	defer rows.Close()
	for rows.Next() {
		var name string
		var size int64
		if err := rows.Scan(&name, &size); err != nil {
			continue
		}
		if j, ok := seen[strings.ToLower(name)+"|"+strconv.FormatInt(size, 10)]; ok {
			for _, i := range pos[j] {
				out[i] = true
			}
		}
	}
	return out
}

// Search does a substring match on names (case-insensitive via LIKE).
// mode: file(默认,只匹配文件) / dir(只匹配文件夹) / all(文件+文件夹,目录优先)。
// 关键词够长时走 files_fts trigram 索引(GO-P-01),否则退回 LIKE 全表扫描:
// trigram 至少需要 3 个字符,过短的关键词无法建令牌。
func (ix *Index) Search(q string, libID string, limit int, mode string) ([]IndexHit, error) {
	if limit <= 0 || limit > 500 {
		limit = 100
	}
	q = strings.TrimSpace(q)
	if q == "" {
		return []IndexHit{}, nil
	}
	mode = normalizeSearchMode(mode)
	if useNameFTS(q) {
		return ix.searchNameFTS(q, libID, limit, mode)
	}
	args := []any{"%" + q + "%"}
	where := "name LIKE ?"
	switch mode {
	case SearchModeDir:
		where += " AND is_dir = 1"
	case SearchModeAll:
		// 文件与文件夹都返回
	default:
		where += " AND is_dir = 0"
	}
	if libID != "" {
		where += " AND lib_id = ?"
		args = append(args, libID)
	}
	order := searchOrderSQL(mode, "")
	args = append(args, limit)
	rows, err := ix.db.Query(`SELECT lib_id,path,name,size,mod_time,kind FROM files WHERE `+where+
		` ORDER BY `+order+` LIMIT ?`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	return scanHits(rows)
}

// searchNameFTS 用 files_fts 的 trigram 索引做子串匹配,再按 rowid 回连 files
// 取完整行。语义与 LIKE 版本一致(文件名子串、大小写不敏感、同样的排序与 limit)。
func (ix *Index) searchNameFTS(q, libID string, limit int, mode string) ([]IndexHit, error) {
	// ftsPhrase 把关键词包成 FTS5 短语:既避免 MATCH 语法注入,又保留子串语义。
	args := []any{ftsPhrase(q)}
	where := "files_fts MATCH ?"
	switch mode {
	case SearchModeDir:
		where += " AND f.is_dir = 1"
	case SearchModeAll:
		// 文件与文件夹都返回
	default:
		where += " AND f.is_dir = 0"
	}
	if libID != "" {
		where += " AND f.lib_id = ?"
		args = append(args, libID)
	}
	args = append(args, limit)
	rows, err := ix.db.Query(`SELECT f.lib_id,f.path,f.name,f.size,f.mod_time,f.kind
		FROM files_fts JOIN files AS f ON f.rowid = files_fts.rowid
		WHERE `+where+` ORDER BY `+searchOrderSQL(mode, "f.")+` LIMIT ?`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	return scanHits(rows)
}

// Media lists files of one kind (video/image/audio) for the media view.
// hidden 为「不在媒体库展示」的完整虚拟前缀(如 /lib1/dir),命中的路径被排除。
func (ix *Index) Media(kind, libID, sortBy string, offset, limit int, hidden []string) ([]IndexHit, error) {
	return ix.QueryMedia(MediaQuery{
		Kind: kind, LibID: libID, SortBy: sortBy, Offset: offset, Limit: limit, Hidden: hidden,
	})
}

// MediaQuery 是媒体库列表的筛选条件。
type MediaQuery struct {
	Kind          string
	LibID         string
	SortBy        string // taken|mtime|name|size
	Order         string // asc|desc,默认时间倒序
	Prefix        string // 虚拟路径前缀(相册下钻),含子目录
	From          int64  // taken_time >= From(0 表示不限)
	To            int64  // taken_time <= To(0 表示不限)
	MinSize       int64  // size >= MinSize(0 表示不限)
	Offset, Limit int
	Hidden        []string
}

// QueryMedia 按时间轴 / 相册 / 大小等条件查询媒体。
// 时间排序统一使用 taken_time(图片优先 EXIF,缺失回退修改时间),
// 迁移时已保证旧行 taken_time = mod_time,因此不会出现空时间。
func (ix *Index) QueryMedia(q MediaQuery) ([]IndexHit, error) {
	if q.Limit <= 0 || q.Limit > 500 {
		q.Limit = 100
	}
	if q.Offset < 0 {
		q.Offset = 0
	}
	asc := q.Order == "asc"
	order := "name COLLATE NOCASE ASC"
	switch q.SortBy {
	case "mtime", "taken":
		if asc {
			order = "taken_time ASC"
		} else {
			order = "taken_time DESC"
		}
	case "size":
		if asc {
			order = "size ASC"
		} else {
			order = "size DESC"
		}
	default:
		if asc {
			order = "name COLLATE NOCASE ASC"
		} else {
			order = "name COLLATE NOCASE DESC"
		}
	}
	args := []any{q.Kind}
	where := "kind = ? AND is_dir = 0"
	if q.LibID != "" {
		where += " AND lib_id = ?"
		args = append(args, q.LibID)
	}
	if q.Prefix != "" {
		prefix := strings.TrimSuffix(strings.ReplaceAll(q.Prefix, "\\", "/"), "/")
		where += ` AND (path = ? COLLATE NOCASE OR path LIKE ? ESCAPE '\')`
		args = append(args, prefix, likeEscape(prefix)+"/%")
	}
	if q.From > 0 {
		where += " AND taken_time >= ?"
		args = append(args, q.From)
	}
	if q.To > 0 {
		where += " AND taken_time <= ?"
		args = append(args, q.To)
	}
	if q.MinSize > 0 {
		where += " AND size >= ?"
		args = append(args, q.MinSize)
	}
	// 排除「不在媒体库展示」的前缀:等于前缀本身,或位于其子目录下。
	for _, prefix := range q.Hidden {
		prefix = strings.TrimSuffix(strings.ReplaceAll(prefix, "\\", "/"), "/")
		if prefix == "" {
			continue
		}
		where += ` AND path <> ? COLLATE NOCASE AND path NOT LIKE ? ESCAPE '\'`
		args = append(args, prefix, likeEscape(prefix)+"/%")
	}
	args = append(args, q.Limit, q.Offset)
	rows, err := ix.db.Query(`SELECT lib_id,path,name,size,mod_time,kind,taken_time FROM files WHERE `+where+
		` ORDER BY `+order+` LIMIT ? OFFSET ?`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	return scanMediaHits(rows)
}

// scanMediaHits 读取带 taken_time 的媒体行。
func scanMediaHits(rows *sql.Rows) ([]IndexHit, error) {
	out := []IndexHit{}
	for rows.Next() {
		var h IndexHit
		if err := rows.Scan(&h.LibID, &h.Path, &h.Name, &h.Size, &h.ModTime, &h.Kind, &h.TakenTime); err != nil {
			return nil, err
		}
		if h.TakenTime <= 0 {
			h.TakenTime = h.ModTime
		}
		out = append(out, h)
	}
	return out, rows.Err()
}

// exifBackfillMetaKey 记录「旧索引的 EXIF 拍摄时间已回填」,避免每次启动重复扫描图片头。
const exifBackfillMetaKey = "exif_time_v1"

// BackfillTakenTimes 为升级前已索引的图片补齐 EXIF 拍摄时间(后台执行)。
// 迁移时 taken_time 已用 mod_time 兜底,这里只把有 EXIF 的行改为真实拍摄时间。
func (ix *Index) BackfillTakenTimes(cfg *Config) {
	var v string
	if err := ix.db.QueryRow(`SELECT v FROM meta WHERE k = ?`, exifBackfillMetaKey).Scan(&v); err == nil && v != "" {
		return
	}
	roots := make(map[string]string, len(cfg.Libraries))
	for _, lib := range cfg.Libraries {
		roots[lib.ID] = lib.Path
	}
	go func() {
		// 全量扫描会自己写入 EXIF;等它结束再回填,避免两边同时抢磁盘。
		for i := 0; i < 60; i++ {
			ix.mu.Lock()
			busy := ix.scanning
			ix.mu.Unlock()
			if !busy {
				break
			}
			time.Sleep(10 * time.Second)
		}
		ix.mu.Lock()
		busy := ix.scanning
		ix.mu.Unlock()
		if busy {
			return // 扫描仍未结束,下次启动再回填
		}
		type item struct {
			libID, vpath string
			modTime      int64
		}
		rows, err := ix.db.Query(`SELECT lib_id,path,mod_time FROM files WHERE kind = 'image' AND is_dir = 0`)
		if err != nil {
			log.Printf("EXIF 拍摄时间回填: 读取索引失败: %v", err)
			return
		}
		var items []item
		for rows.Next() {
			var it item
			if err := rows.Scan(&it.libID, &it.vpath, &it.modTime); err != nil {
				_ = rows.Close()
				log.Printf("EXIF 拍摄时间回填: 读取索引失败: %v", err)
				return
			}
			items = append(items, it)
		}
		_ = rows.Close()
		if err := rows.Err(); err != nil {
			log.Printf("EXIF 拍摄时间回填: 读取索引失败: %v", err)
			return
		}

		type upd struct {
			libID, vpath string
			ts           int64
		}
		var batch []upd
		flush := func() error {
			if len(batch) == 0 {
				return nil
			}
			ix.writeMu.Lock()
			defer ix.writeMu.Unlock()
			tx, err := ix.db.Begin()
			if err != nil {
				return err
			}
			for _, u := range batch {
				if _, err := tx.Exec(`UPDATE files SET taken_time = ? WHERE lib_id = ? AND path = ?`,
					u.ts, u.libID, u.vpath); err != nil {
					_ = tx.Rollback()
					return err
				}
			}
			if err := tx.Commit(); err != nil {
				return err
			}
			batch = batch[:0]
			return nil
		}

		updated := 0
		for _, it := range items {
			root := roots[it.libID]
			if root == "" {
				continue
			}
			rel := strings.TrimPrefix(it.vpath, "/"+it.libID)
			abs := filepath.Join(root, filepath.FromSlash(rel))
			var ts int64
			withBGIO(func() { ts = exifShotTime(abs) })
			if ts <= 0 || ts == it.modTime {
				continue
			}
			batch = append(batch, upd{it.libID, it.vpath, ts})
			updated++
			if len(batch) >= 200 {
				if err := flush(); err != nil {
					log.Printf("EXIF 拍摄时间回填: 写入失败: %v", err)
					return
				}
			}
		}
		if err := flush(); err != nil {
			log.Printf("EXIF 拍摄时间回填: 写入失败: %v", err)
			return
		}
		if err := ix.withWrite(func() error {
			_, werr := ix.db.Exec(`INSERT OR REPLACE INTO meta(k, v) VALUES (?, ?)`,
				exifBackfillMetaKey, strconv.FormatInt(time.Now().Unix(), 10))
			return werr
		}); err != nil {
			log.Printf("EXIF 拍摄时间回填: 记录完成状态失败: %v", err)
			return
		}
		log.Printf("EXIF 拍摄时间回填完成: 更新 %d 张图片", updated)
	}()
}

// MediaUnderPaths 列出位于给定虚拟路径集合下的指定类型媒体(供合集解析复用)。
// paths 元素可以是文件(精确匹配)或目录(递归其子目录)。合集是用户显式选择,
// 优先级高于「不在媒体库展示」,因此这里不应用 hidden 过滤。
func (ix *Index) MediaUnderPaths(kind string, paths []string, sortBy string, offset, limit int) ([]IndexHit, error) {
	if limit <= 0 || limit > 500 {
		limit = 100
	}
	if offset < 0 {
		offset = 0
	}
	order := "name"
	if sortBy == "mtime" {
		order = "mod_time DESC"
	} else if sortBy == "size" {
		order = "size DESC"
	}
	args := []any{kind}
	where := "kind = ?"
	var clauses []string
	for _, p := range paths {
		p = strings.TrimSuffix(strings.ReplaceAll(strings.TrimSpace(p), "\\", "/"), "/")
		if p == "" {
			continue
		}
		clauses = append(clauses, "(path = ? COLLATE NOCASE OR path LIKE ? ESCAPE '\\')")
		args = append(args, p, likeEscape(p)+"/%")
	}
	if len(clauses) == 0 {
		return []IndexHit{}, nil
	}
	where += " AND (" + strings.Join(clauses, " OR ") + ")"
	args = append(args, limit, offset)
	rows, err := ix.db.Query(`SELECT lib_id,path,name,size,mod_time,kind FROM files WHERE `+where+
		` ORDER BY `+order+` LIMIT ? OFFSET ?`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	return scanHits(rows)
}

// MediaUnderPathsOrdered 按 paths 的给定顺序返回媒体:每个路径(文件或文件夹)
// 自成一组,组内按名称自然序(01/02/10 不会跳序),组间严格按 paths 顺序。
// offset/limit 在拼接之后切,保证「第一个文件夹的文件排完,再接第二个」。
func (ix *Index) MediaUnderPathsOrdered(kind string, paths []string, sortBy string, offset, limit int) ([]IndexHit, error) {
	if limit <= 0 || limit > 500 {
		limit = 100
	}
	if offset < 0 {
		offset = 0
	}
	order := "name"
	if sortBy == "mtime" {
		order = "mod_time DESC"
	} else if sortBy == "size" {
		order = "size DESC"
	}
	all := make([]IndexHit, 0, offset+limit)
	seen := make(map[string]bool, offset+limit)
	for _, p := range paths {
		p = strings.TrimSuffix(strings.ReplaceAll(strings.TrimSpace(p), "\\", "/"), "/")
		if p == "" {
			continue
		}
		rows, err := ix.db.Query(
			`SELECT lib_id,path,name,size,mod_time,kind FROM files WHERE kind = ? AND (path = ? COLLATE NOCASE OR path LIKE ? ESCAPE '\') ORDER BY `+order,
			kind, p, likeEscape(p)+"/%")
		if err != nil {
			return nil, err
		}
		hits, err := scanHits(rows)
		_ = rows.Close()
		if err != nil {
			return nil, err
		}
		// 按名称排序时改用自然序:字典序会把 10 排在 2 前面,选集顺序就乱了。
		if sortBy == "" || sortBy == "name" {
			sort.SliceStable(hits, func(i, j int) bool { return naturalLess(hits[i].Name, hits[j].Name) })
		}
		for _, h := range hits {
			if seen[h.Path] {
				continue
			}
			seen[h.Path] = true
			all = append(all, h)
		}
		if len(all) >= offset+limit {
			break
		}
	}
	if offset >= len(all) {
		return []IndexHit{}, nil
	}
	end := offset + limit
	if end > len(all) {
		end = len(all)
	}
	return all[offset:end], nil
}

// naturalLess 是「数字段按数值比较」的自然序:第2集 < 第10集。
func naturalLess(a, b string) bool {
	i, j := 0, 0
	for i < len(a) && j < len(b) {
		ca, cb := a[i], b[j]
		da, db := ca >= '0' && ca <= '9', cb >= '0' && cb <= '9'
		if da && db {
			si, sj := i, j
			for i < len(a) && a[i] >= '0' && a[i] <= '9' {
				i++
			}
			for j < len(b) && b[j] >= '0' && b[j] <= '9' {
				j++
			}
			na := strings.TrimLeft(a[si:i], "0")
			nb := strings.TrimLeft(b[sj:j], "0")
			if len(na) != len(nb) {
				return len(na) < len(nb)
			}
			if na != nb {
				return na < nb
			}
			continue
		}
		if ca != cb {
			return ca < cb
		}
		i++
		j++
	}
	return len(a)-i < len(b)-j
}

func scanHits(rows *sql.Rows) ([]IndexHit, error) {
	out := []IndexHit{}
	for rows.Next() {
		var h IndexHit
		if err := rows.Scan(&h.LibID, &h.Path, &h.Name, &h.Size, &h.ModTime, &h.Kind); err != nil {
			return nil, err
		}
		out = append(out, h)
	}
	return out, rows.Err()
}

// Stats returns counts per kind.
func (ix *Index) Stats() map[string]int {
	out := map[string]int{}
	rows, err := ix.db.Query(`SELECT kind, COUNT(*) FROM files GROUP BY kind`)
	if err != nil {
		return out
	}
	defer rows.Close()
	for rows.Next() {
		var k string
		var n int
		if rows.Scan(&k, &n) == nil {
			out[k] = n
		}
	}
	return out
}

// Status returns scan state for the API.
func (ix *Index) Status() map[string]any {
	ix.mu.Lock()
	defer ix.mu.Unlock()
	var last int64
	if !ix.lastScan.IsZero() {
		last = ix.lastScan.Unix()
	}
	return map[string]any{
		"scanning":  ix.scanning,
		"note":      ix.scanNote,
		"fileCount": ix.fileCount,
		"lastScan":  last,
	}
}
