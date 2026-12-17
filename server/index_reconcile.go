package main

import (
	"io/fs"
	"log"
	"os"
	"path/filepath"
	"strings"
)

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
