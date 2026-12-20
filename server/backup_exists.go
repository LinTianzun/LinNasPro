package main

import (
	"net/http"
	"os"
	"strconv"
	"strings"
)

// handleBackupExists POST /api/backup/exists
// 请求 {dir, items:[{name,size}]},返回 {existing:[bool]}。
// 用于相册备份去重:若备份目录(含子目录)已有同名同大小文件,客户端直接跳过,
// 避免用户把照片整理进子目录后又被重新备份一份。
func (s *Server) handleBackupExists(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Dir   string           `json:"dir"`
		Items []BackupNameSize `json:"items"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	dir := strings.TrimSpace(req.Dir)
	if dir == "" || len(req.Items) == 0 || len(req.Items) > 200 {
		writeErr(w, http.StatusBadRequest, "参数无效")
		return
	}
	// 统一走写入侧路径守卫(保险箱 → 排除目录 → 回收站),避免一旦索引口径变化
	// 这里变成对受保护目录的路径探针(与 P1-1 的写接口收口保持一致)。
	lib, _, status, msg := s.resolveWritable(dir)
	if status != 0 {
		writeErr(w, status, msg)
		return
	}
	existing := make([]bool, len(req.Items))
	if s.index != nil {
		existing = s.index.FindBackupMatches(lib.ID, dir, req.Items)
	}
	// 同名同大小的文件可能刚被「重复文件清理」移入回收站。此时若只查索引,
	// 下次相册备份会把它当成缺失文件重新上传;把回收站也纳入判断,
	// 被清理过的照片就不会再备份回来。
	s.backupMatchesInTrash(lib.ID, req.Items, existing)
	writeJSON(w, http.StatusOK, map[string]any{"existing": existing})
}

// backupMatchesInTrash 用回收站里的原始文件名 + 大小补齐 existing。
// 回收站文件名为 <id>__<原名>,因此可直接从文件名还原;只处理尚未命中的项。
func (s *Server) backupMatchesInTrash(libID string, items []BackupNameSize, existing []bool) {
	want := map[string][]int{}
	for i, it := range items {
		if existing[i] || it.Name == "" || it.Size < 0 {
			continue
		}
		key := strings.ToLower(it.Name) + "|" + strconv.FormatInt(it.Size, 10)
		want[key] = append(want[key], i)
	}
	if len(want) == 0 {
		return
	}
	for _, lib := range s.cfg.Libraries {
		if lib.ID != libID {
			continue
		}
		td := trashDirForLib(lib)
		if td == "" {
			continue
		}
		ents, err := os.ReadDir(td)
		if err != nil {
			continue
		}
		for _, e := range ents {
			if e.IsDir() {
				continue
			}
			name := e.Name()
			sep := strings.Index(name, "__")
			if sep < 0 {
				continue
			}
			info, ierr := e.Info()
			if ierr != nil {
				continue
			}
			key := strings.ToLower(name[sep+2:]) + "|" + strconv.FormatInt(info.Size(), 10)
			for _, idx := range want[key] {
				existing[idx] = true
			}
		}
	}
}
