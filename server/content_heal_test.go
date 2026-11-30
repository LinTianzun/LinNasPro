package main

import (
	"strings"
	"testing"
)

// TestContentWriteHealsDesyncedFTS 模拟历史版本/异常退出留下的 FTS 失步:
// 触发器写入的 'delete' 指令会报 malformed,写入路径应自动重建索引后成功。
func TestContentWriteHealsDesyncedFTS(t *testing.T) {
	ix, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer ix.Close()

	// 制造失步:先删触发器,直接写 content(不进 FTS),再恢复触发器。
	for _, stmt := range []string{
		`DROP TRIGGER IF EXISTS content_fts_ai`,
		`DROP TRIGGER IF EXISTS content_fts_ad`,
		`DROP TRIGGER IF EXISTS content_fts_au`,
	} {
		if _, err := ix.db.Exec(stmt); err != nil {
			t.Fatal(err)
		}
	}
	if _, err := ix.db.Exec(`INSERT INTO content
		(lib_id,path,mtime,size,text,indexed_at) VALUES ('lib1','/lib1/a.txt',1,1,'stale body',1)`); err != nil {
		t.Fatal(err)
	}
	for _, stmt := range contentFTSStatements {
		if _, err := ix.db.Exec(stmt); err != nil {
			t.Fatal(err)
		}
	}

	// 覆盖同一路径:DELETE 触发器找不到对应 docid → malformed,应自愈重建后写成功。
	if err := ix.execFTSWrite(`INSERT OR REPLACE INTO content
		(lib_id,path,mtime,size,text,indexed_at) VALUES (?,?,?,?,?,?)`,
		"lib1", "/lib1/a.txt", 2, 2, "fresh body", 2); err != nil {
		t.Fatalf("失步索引下写入应自愈成功,得到 %v", err)
	}

	if r, err := ix.SearchContent("fresh", "", 50); err != nil || len(r.Hits) != 1 {
		t.Fatalf("自愈后新内容应可检索,err=%v hits=%#v", err, r.Hits)
	}
	if r, _ := ix.SearchContent("stale", "", 50); len(r.Hits) != 0 {
		t.Errorf("重建后旧内容不应残留,得到 %#v", r.Hits)
	}
	var contentRows, ftsRows int
	if err := ix.db.QueryRow(`SELECT COUNT(*) FROM content`).Scan(&contentRows); err != nil {
		t.Fatal(err)
	}
	if err := ix.db.QueryRow(`SELECT COUNT(*) FROM content_fts_docsize`).Scan(&ftsRows); err != nil {
		t.Fatal(err)
	}
	if contentRows != ftsRows {
		t.Errorf("自愈后 content=%d 与 FTS=%d 行数应一致", contentRows, ftsRows)
	}
}

// TestContentSnippetsRobust 覆盖非法 UTF-8 与大写折长字符(İ)不再造成偏移错乱/越界。
func TestContentSnippetsRobust(t *testing.T) {
	cases := []struct {
		name string
		text string
	}{
		{"invalid-utf8", "坏字节 \xff\xfe 前缀 keyword 结尾"},
		{"turkish-I", "İİİ 前缀 keyword 结尾"},
		{"mixed", "abc \xe4\xb8 def keyword 机器学习"},
	}
	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			sn := contentSnippets(c.text, "keyword")
			if len(sn) == 0 {
				t.Fatalf("应命中 keyword,文本=%q", c.text)
			}
			runes := []rune(sn[0].Text)
			if sn[0].Start < 0 || sn[0].Len <= 0 || sn[0].Start+sn[0].Len > len(runes) {
				t.Fatalf("片段位置越界: start=%d len=%d textLen=%d", sn[0].Start, sn[0].Len, len(runes))
			}
			if got := string(runes[sn[0].Start : sn[0].Start+sn[0].Len]); !strings.EqualFold(got, "keyword") {
				t.Errorf("命中位置不对,得到 %q", got)
			}
		})
	}
}
