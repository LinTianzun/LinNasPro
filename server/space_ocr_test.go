package main

import (
	"testing"
	"time"
)

// 图片 OCR 文本写入 ocr_text 后,消息搜索应能命中(且仍按账号隔离)。
func TestSpaceSearchHitsOCRText(t *testing.T) {
	st, err := openSpaceStore(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()

	msg, err := st.send("id:a", "看这张截图", "小林", "", nil, spaceDevice{}, 0)
	if err != nil {
		t.Fatal(err)
	}
	attID := randHex(16)
	if _, err := st.db.Exec(`INSERT INTO space_attachments(id, owner, message_seq, name, size, mime, path, ocr_text, created)
		VALUES(?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		attID, "id:a", msg.Seq, "shot.png", 100, "image/png", "x.bin", "会议室 白板 排期", time.Now().Unix()); err != nil {
		t.Fatal(err)
	}

	hits, err := st.search("id:a", "白板", 20)
	if err != nil {
		t.Fatal(err)
	}
	if len(hits) != 1 || hits[0].Seq != msg.Seq {
		t.Fatalf("OCR 文本搜索未命中: %+v", hits)
	}
	if hits, _ := st.search("id:b", "白板", 20); len(hits) != 0 {
		t.Fatalf("OCR 搜索必须按账号隔离: %+v", hits)
	}
}

// 非图片 / 未识别时不写 ocr_text,搜索仍靠文件名。
func TestSpaceSearchStillMatchesFilename(t *testing.T) {
	st, err := openSpaceStore(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer st.Close()

	msg, err := st.send("id:a", "文件", "小林", "", nil, spaceDevice{}, 0)
	if err != nil {
		t.Fatal(err)
	}
	if _, err := st.db.Exec(`INSERT INTO space_attachments(id, owner, message_seq, name, size, mime, path, created)
		VALUES(?, ?, ?, ?, ?, ?, ?, ?)`,
		randHex(16), "id:a", msg.Seq, "季度报告.pdf", 100, "application/pdf", "x.bin", time.Now().Unix()); err != nil {
		t.Fatal(err)
	}
	if hits, _ := st.search("id:a", "季度报告", 20); len(hits) != 1 {
		t.Fatalf("文件名搜索应仍可用: %+v", hits)
	}
}
