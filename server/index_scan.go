package main

import (
	"fmt"
	"io/fs"
	"log"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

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
