package main

import (
	"testing"
	"time"
)

// 会话内搜索覆盖：正文、引用快照、附件名 / 落盘路径 / OCR 文本。
func TestSpaceConvSearchCoversReplyAndPath(t *testing.T) {
	st, err := openSpaceStore(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()

	first, err := st.send("id:a", "原始内容 关于 山与海", "小林", "", nil, spaceDevice{}, 0)
	if err != nil {
		t.Fatal(err)
	}
	reply, err := st.send("id:a", "收到", "阿青", "", nil, spaceDevice{}, first.Seq)
	if err != nil {
		t.Fatal(err)
	}
	// 只出现在引用快照里的关键词，也应能在会话内搜索命中回复消息。
	hits, err := st.searchConv("", "id:a", "", "山与海", 20)
	if err != nil {
		t.Fatal(err)
	}
	foundReply := false
	for _, m := range hits {
		if m.Seq == reply.Seq {
			foundReply = true
		}
	}
	if !foundReply {
		t.Fatalf("引用快照关键词未命中回复消息: %+v", hits)
	}

	// 附件落盘路径命中（文件名完全不含关键词）。
	fileMsg, err := st.send("id:a", "附件消息", "小林", "", nil, spaceDevice{}, 0)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := st.db.Exec(`INSERT INTO space_attachments(id, owner, message_seq, name, size, mime, path, created)
		VALUES(?, ?, ?, ?, ?, ?, ?, ?)`,
		randHex(16), "id:a", fileMsg.Seq, "a.bin", 100, "application/octet-stream",
		"/Storage/Projects/年度规划/plan.bin", time.Now().Unix()); err != nil {
		t.Fatal(err)
	}
	pathHits, err := st.searchConv("", "id:a", "", "年度规划", 20)
	if err != nil {
		t.Fatal(err)
	}
	foundFile := false
	for _, m := range pathHits {
		if m.Seq == fileMsg.Seq {
			foundFile = true
		}
	}
	if !foundFile {
		t.Fatalf("附件路径关键词未命中: %+v", pathHits)
	}
}
