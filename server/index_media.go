package main

import (
	"log"
	"path/filepath"
	"sort"
	"strconv"
	"strings"
	"time"
)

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
