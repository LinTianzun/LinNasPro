package main

import (
	"encoding/json"
	"net/http"
	"os"
	"path/filepath"
	"testing"
	"time"
)

func TestSpaceMessagesStarredQueryCoversHistory(t *testing.T) {
	s := newConvTestServer(t)
	ses := convSession(t, s, "alice")
	owner := spaceOwnerFromSession(ses)
	sp := s.spaceStore()

	// 同一 self 会话里两条收藏、一条普通、一条已删除收藏。
	for _, row := range []struct {
		body    string
		starred int
		deleted int
	}{
		{"老收藏", 1, 0}, {"普通消息", 0, 0}, {"新收藏", 1, 0}, {"删掉的收藏", 1, 1},
	} {
		if _, err := sp.db.Exec(`INSERT INTO space_messages(owner, conv_id, kind, body, sender, created, starred, deleted)
			VALUES(?, '', 'text', ?, ?, ?, ?, ?)`, owner, row.body, "alice", time.Now().Unix(), row.starred, row.deleted); err != nil {
			t.Fatal(err)
		}
	}
	rec := convDo(t, ses, http.MethodGet, "/api/space/messages?starred=1&limit=100", nil, "dev-a", s.handleSpaceMessages)
	if rec.Code != http.StatusOK {
		t.Fatalf("status=%d body=%s", rec.Code, rec.Body.String())
	}
	var out struct {
		Messages []spaceMessage `json:"messages"`
		Starred  bool            `json:"starred"`
		Total    int             `json:"total"`
	}
	if err := json.Unmarshal(rec.Body.Bytes(), &out); err != nil {
		t.Fatal(err)
	}
	if !out.Starred || out.Total != 2 || len(out.Messages) != 2 {
		t.Fatalf("收藏查询 = %+v total=%d", out.Messages, out.Total)
	}
	for _, m := range out.Messages {
		if !m.Starred || m.Deleted || m.Text == "普通消息" {
			t.Fatalf("不该出现的收藏结果: %+v", m)
		}
	}
}

func TestSpaceDropFileDeleteAndRestoreByAttachmentID(t *testing.T) {
	s := newConvTestServer(t)
	ses := convSession(t, s, "alice")
	owner := spaceOwnerFromSession(ses)
	sp := s.spaceStore()

	if _, err := sp.db.Exec(`INSERT INTO space_drop_dirs(owner, dir, updated) VALUES(?, 'Chat/镜像', ?)`, owner, time.Now().Unix()); err != nil {
		t.Fatal(err)
	}
	attID := randHex(16)
	if err := os.WriteFile(sp.filePath(attID), []byte("hello-drop"), 0o644); err != nil {
		t.Fatal(err)
	}
	if _, err := sp.db.Exec(`INSERT INTO space_attachments(id, owner, message_seq, name, size, mime, path, created)
		VALUES(?, ?, 0, '照片.png', 10, 'image/png', '', ?)`, attID, owner, time.Now().Unix()); err != nil {
		t.Fatal(err)
	}
	// 同名先落一份别人的文件,删除映射附件时不能误删同名副本。
	dir := s.spaceDropAbsDir(owner, "Chat/镜像")
	if err := os.MkdirAll(dir, 0o755); err != nil {
		t.Fatal(err)
	}
	other := filepath.Join(dir, "照片-2.png")
	if err := os.WriteFile(other, []byte("other"), 0o644); err != nil {
		t.Fatal(err)
	}
	s.mirrorSpaceAttachments(sp, owner, []spaceAttachment{{ID: attID, Name: "照片.png", Size: 10, Mime: "image/png"}}, "")
	mapped := filepath.Join(dir, "照片.png")
	if _, err := os.Stat(mapped); err != nil {
		t.Fatalf("镜像副本缺失: %v", err)
	}

	rec := convDo(t, ses, http.MethodPost, "/api/space/drop-files/delete", map[string]any{"attachmentId": attID}, "dev-a", s.handleSpaceDropFileDelete)
	if rec.Code != http.StatusOK {
		t.Fatalf("delete status=%d body=%s", rec.Code, rec.Body.String())
	}
	if _, err := os.Stat(mapped); !os.IsNotExist(err) {
		t.Fatalf("删除后原副本仍存在: %v", err)
	}
	if got, err := os.ReadFile(other); err != nil || string(got) != "other" {
		t.Fatalf("误删了同名副本: %q err=%v", got, err)
	}
	var row spaceDropFileRow
	if err := sp.db.QueryRow(`SELECT trash FROM space_drop_files WHERE attachment = ?`, attID).Scan(&row.Trash); err != nil || row.Trash == "" {
		t.Fatalf("映射未标记回收: %q err=%v", row.Trash, err)
	}

	rec = convDo(t, ses, http.MethodPost, "/api/space/drop-files/restore", map[string]any{"attachmentId": attID}, "dev-a", s.handleSpaceDropFileRestore)
	if rec.Code != http.StatusOK {
		t.Fatalf("restore status=%d body=%s", rec.Code, rec.Body.String())
	}
	if got, err := os.ReadFile(mapped); err != nil || string(got) != "hello-drop" {
		t.Fatalf("恢复失败: %q err=%v", got, err)
	}
	if err := sp.db.QueryRow(`SELECT trash FROM space_drop_files WHERE attachment = ?`, attID).Scan(&row.Trash); err != nil || row.Trash != "" {
		t.Fatalf("恢复后映射仍标记回收: %q err=%v", row.Trash, err)
	}
}
