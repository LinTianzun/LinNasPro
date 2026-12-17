package main

import (
	"io/fs"
	"log"
	"os"
	"path"
	"path/filepath"
	"strings"
)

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
