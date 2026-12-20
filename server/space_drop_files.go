package main

// 对话空间:按 attachment id 精确删除 / 恢复落盘副本。
// 落盘目录里的文件名可能被用户改名或出现 -2 重名,因此绝不能按消息里的原文件名删除;
// mirrorSpaceAttachments 写入 space_drop_files 映射,这里只按该映射定位真实副本。

import (
	"fmt"
	"net/http"
	"os"
	"path/filepath"
	"strings"
	"time"
)

type spaceDropFileRow struct {
	Attachment string
	Owner      string
	ConvID     string
	Dir        string
	Rel        string
	Trash      string
	Created    int64
}

func (st *spaceStore) dropFileMapping(owner, attachment string) (spaceDropFileRow, error) {
	var row spaceDropFileRow
	err := st.db.QueryRow(`SELECT attachment, owner, conv_id, dir, rel, trash, created
		FROM space_drop_files WHERE attachment = ? AND owner = ?`, attachment, owner).
		Scan(&row.Attachment, &row.Owner, &row.ConvID, &row.Dir, &row.Rel, &row.Trash, &row.Created)
	return row, err
}

// dropResolvedPath 把映射中保存的相对路径安全地解析到账号落盘根内,拒绝 .. / 绝对路径。
func dropResolvedPath(root, rel string) (string, error) {
	clean := filepath.Clean(filepath.FromSlash(strings.TrimSpace(rel)))
	if clean == "." || filepath.IsAbs(clean) || clean == ".." || strings.HasPrefix(clean, ".."+string(filepath.Separator)) {
		return "", errSpaceDropInvalid
	}
	return filepath.Join(root, clean), nil
}

// handleSpaceDropFileDelete POST /api/space/drop-files/delete {attachmentId}
// 把落盘副本移入 .trash(可恢复),同时把映射标记为已删除;文件不在磁盘上也幂等成功。
func (s *Server) handleSpaceDropFileDelete(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		AttachmentID string `json:"attachmentId"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	id := strings.TrimSpace(req.AttachmentID)
	if id == "" {
		writeErr(w, http.StatusBadRequest, "缺少附件 ID")
		return
	}
	owner := spaceOwner(r)
	if _, err := sp.attachment(owner, id); err != nil {
		writeErr(w, http.StatusNotFound, "附件不存在")
		return
	}
	row, err := sp.dropFileMapping(owner, id)
	if err != nil {
		writeErr(w, http.StatusNotFound, "该附件没有落盘副本")
		return
	}
	if row.Trash == "" {
		root := s.spaceDropAbsDir(owner, row.Dir)
		src, err := dropResolvedPath(root, row.Rel)
		if err != nil {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
		trashRel := filepath.ToSlash(filepath.Join(".trash", fmt.Sprintf("%d-%s-%s", time.Now().Unix(), id, filepath.Base(row.Rel))))
		dst, err := dropResolvedPath(root, trashRel)
		if err != nil {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
		if _, err := os.Lstat(src); err == nil {
			if err := os.MkdirAll(filepath.Dir(dst), 0o755); err != nil {
				writeErr(w, http.StatusInternalServerError, "创建回收目录失败: "+err.Error())
				return
			}
			if err := os.Rename(src, dst); err != nil {
				writeErr(w, http.StatusInternalServerError, "删除落盘副本失败: "+err.Error())
				return
			}
		}
		if _, err := sp.db.Exec(`UPDATE space_drop_files SET trash = ? WHERE attachment = ? AND owner = ?`, trashRel, id, owner); err != nil {
			writeErr(w, http.StatusInternalServerError, "更新落盘映射失败: "+err.Error())
			return
		}
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "attachmentId": id})
}

// handleSpaceDropFileRestore POST /api/space/drop-files/restore {attachmentId}
// 从 .trash 恢复到原落盘路径;若原位置已被占用则用 -2 / -3 新名字,并更新映射。
func (s *Server) handleSpaceDropFileRestore(w http.ResponseWriter, r *http.Request) {
	sp := s.spaceStore()
	if sp == nil {
		writeErr(w, http.StatusServiceUnavailable, "对话空间不可用")
		return
	}
	var req struct {
		AttachmentID string `json:"attachmentId"`
	}
	if err := readJSON(r, &req); err != nil {
		writeErr(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	id := strings.TrimSpace(req.AttachmentID)
	owner := spaceOwner(r)
	if _, err := sp.attachment(owner, id); err != nil {
		writeErr(w, http.StatusNotFound, "附件不存在")
		return
	}
	row, err := sp.dropFileMapping(owner, id)
	if err != nil {
		writeErr(w, http.StatusNotFound, "该附件没有落盘副本")
		return
	}
	if row.Trash != "" {
		root := s.spaceDropAbsDir(owner, row.Dir)
		src, err := dropResolvedPath(root, row.Trash)
		if err != nil {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
		dst, err := dropResolvedPath(root, row.Rel)
		if err != nil {
			writeErr(w, http.StatusBadRequest, err.Error())
			return
		}
		if _, err := os.Lstat(src); err == nil {
			if err := os.MkdirAll(filepath.Dir(dst), 0o755); err != nil {
				writeErr(w, http.StatusInternalServerError, "创建落盘目录失败: "+err.Error())
				return
			}
			if _, err := os.Lstat(dst); err == nil {
				dst = uniqueDropPath(filepath.Dir(dst), filepath.Base(dst))
			}
			if err := os.Rename(src, dst); err != nil {
				writeErr(w, http.StatusInternalServerError, "恢复落盘副本失败: "+err.Error())
				return
			}
			if rel, err := filepath.Rel(root, dst); err == nil {
				row.Rel = filepath.ToSlash(rel)
			}
		}
		if _, err := sp.db.Exec(`UPDATE space_drop_files SET rel = ?, trash = '' WHERE attachment = ? AND owner = ?`, row.Rel, id, owner); err != nil {
			writeErr(w, http.StatusInternalServerError, "更新落盘映射失败: "+err.Error())
			return
		}
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "attachmentId": id})
}
