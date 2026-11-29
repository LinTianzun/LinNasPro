package main

import (
	"database/sql"
	"path/filepath"
	"testing"
)

// seedContent 直接写入一行 content(会触发 FTS 同步触发器)。
func seedContent(t *testing.T, ix *Index, lib, vpath, text string) {
	t.Helper()
	if _, err := ix.db.Exec(`INSERT INTO content
		(lib_id,path,mtime,size,text,indexed_at) VALUES (?,?,0,0,?,0)`,
		lib, vpath, text); err != nil {
		t.Fatal(err)
	}
}

// ftsRowCount 返回 FTS 索引中已建立的 docid 数(用 docsize 影子表,因为外部
// 内容表上的 COUNT(*) FROM content_fts 会回读 content 表)。
func ftsRowCount(t *testing.T, ix *Index) int {
	t.Helper()
	var n int
	if err := ix.db.QueryRow(`SELECT COUNT(*) FROM content_fts_docsize`).Scan(&n); err != nil {
		t.Fatal(err)
	}
	return n
}

// TestSearchContentFTSMatchesCJKAndASCII 验证 ≥3 字符的 CJK / ASCII 关键词走 FTS5 命中。
func TestSearchContentFTSMatchesCJKAndASCII(t *testing.T) {
	ix, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer ix.Close()

	seedContent(t, ix, "lib1", "/lib1/a.md", "第一章 机器学习与人工智能的应用")
	seedContent(t, ix, "lib1", "/lib1/b.txt", "A practical guide to full text search engines")
	seedContent(t, ix, "lib1", "/lib1/c.log", "unrelated payload")

	if !useContentFTS("机器学习") || !useContentFTS("search") {
		t.Fatal("≥3 字符关键词应走 FTS5")
	}

	// CJK:恰好 3 个字符,trigram 可分词。
	r, err := ix.SearchContent("机器学习", "", 50)
	if err != nil {
		t.Fatal(err)
	}
	if len(r.Hits) != 1 || r.Hits[0].Name != "a.md" {
		t.Fatalf("CJK 关键词应只命中 a.md,得到 %#v", r.Hits)
	}
	if r.Total != 1 || r.Truncated {
		t.Errorf("total=%d truncated=%v, want 1/false", r.Total, r.Truncated)
	}
	if len(r.Hits[0].Snippets) == 0 {
		t.Error("FTS 命中文件应带片段")
	}

	// ASCII 子串(非整词)也应命中,和原 LIKE 语义一致。
	r, err = ix.SearchContent("text search", "", 50)
	if err != nil {
		t.Fatal(err)
	}
	if len(r.Hits) != 1 || r.Hits[0].Name != "b.txt" {
		t.Fatalf("ASCII 子串应命中 b.txt,得到 %#v", r.Hits)
	}
}

// TestSearchContentShortKeywordFallsBackToLike 验证 <3 字符关键词退回 LIKE 子串匹配。
func TestSearchContentShortKeywordFallsBackToLike(t *testing.T) {
	ix, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer ix.Close()

	seedContent(t, ix, "lib1", "/lib1/a.md", "机器学习与人工智能")
	seedContent(t, ix, "lib1", "/lib1/b.txt", "abc def")
	seedContent(t, ix, "lib1", "/lib1/c.txt", "nothing here")

	for _, q := range []string{"机", "机器", "ab"} {
		if useContentFTS(q) {
			t.Fatalf("%q 不应走 FTS5", q)
		}
	}
	if !useContentFTS("abc") {
		t.Fatal("3 字符关键词应走 FTS5")
	}

	cases := []struct {
		q, want string
	}{
		{"机", "a.md"},
		{"机器", "a.md"},
		{"ab", "b.txt"},
	}
	for _, c := range cases {
		r, err := ix.SearchContent(c.q, "", 50)
		if err != nil {
			t.Fatalf("%q 搜索失败: %v", c.q, err)
		}
		if len(r.Hits) != 1 || r.Hits[0].Name != c.want {
			t.Errorf("%q 应命中 %s,得到 %#v", c.q, c.want, r.Hits)
		}
	}

	// 库过滤在回退路径上仍然生效。
	if r, _ := ix.SearchContent("机器", "lib2", 50); len(r.Hits) != 0 {
		t.Errorf("库过滤不生效,得到 %#v", r.Hits)
	}
}

// TestContentFTSTriggerSync 验证 content 的 INSERT/UPDATE/DELETE 会同步 FTS 索引。
func TestContentFTSTriggerSync(t *testing.T) {
	ix, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatal(err)
	}
	defer ix.Close()

	// INSERT:新行可被检索。
	seedContent(t, ix, "lib1", "/lib1/doc.txt", "alpha document body")
	if r, _ := ix.SearchContent("alpha", "", 50); len(r.Hits) != 1 {
		t.Fatalf("INSERT 后应可检索,得到 %#v", r.Hits)
	}
	if got := ftsRowCount(t, ix); got != 1 {
		t.Fatalf("INSERT 后 FTS 行数=%d, want 1", got)
	}

	// UPDATE:旧词失效,新词生效。
	if _, err := ix.db.Exec(`UPDATE content SET text = ? WHERE lib_id='lib1' AND path='/lib1/doc.txt'`,
		"beta replacement body"); err != nil {
		t.Fatal(err)
	}
	if r, _ := ix.SearchContent("alpha", "", 50); len(r.Hits) != 0 {
		t.Errorf("UPDATE 后旧词不应命中,得到 %#v", r.Hits)
	}
	if r, _ := ix.SearchContent("beta", "", 50); len(r.Hits) != 1 {
		t.Errorf("UPDATE 后新词应命中,得到 %#v", r.Hits)
	}
	if got := ftsRowCount(t, ix); got != 1 {
		t.Fatalf("UPDATE 后 FTS 行数=%d, want 1", got)
	}

	// INSERT OR REPLACE(抽取任务实际写法):不残留旧行、不撞 rowid。
	if _, err := ix.db.Exec(`INSERT OR REPLACE INTO content
		(lib_id,path,mtime,size,text,indexed_at) VALUES ('lib1','/lib1/doc.txt',1,1,'gamma final body',1)`); err != nil {
		t.Fatalf("INSERT OR REPLACE 同步 FTS 失败: %v", err)
	}
	if r, _ := ix.SearchContent("beta", "", 50); len(r.Hits) != 0 {
		t.Errorf("REPLACE 后旧词不应命中,得到 %#v", r.Hits)
	}
	if r, _ := ix.SearchContent("gamma", "", 50); len(r.Hits) != 1 {
		t.Errorf("REPLACE 后新词应命中,得到 %#v", r.Hits)
	}
	if got := ftsRowCount(t, ix); got != 1 {
		t.Fatalf("REPLACE 后 FTS 行数=%d, want 1", got)
	}

	// DELETE:索引行被移除。
	if _, err := ix.db.Exec(`DELETE FROM content WHERE lib_id='lib1' AND path='/lib1/doc.txt'`); err != nil {
		t.Fatal(err)
	}
	if r, _ := ix.SearchContent("gamma", "", 50); len(r.Hits) != 0 {
		t.Errorf("DELETE 后不应命中,得到 %#v", r.Hits)
	}
	if got := ftsRowCount(t, ix); got != 0 {
		t.Fatalf("DELETE 后 FTS 行数=%d, want 0", got)
	}
}

// TestContentFTSRebuildOldDB 验证旧库(早于 FTS 表)与失步索引在启动时自动重建。
func TestContentFTSRebuildOldDB(t *testing.T) {
	dir := t.TempDir()
	ix, err := OpenIndex(dir)
	if err != nil {
		t.Fatal(err)
	}
	seedContent(t, ix, "lib1", "/lib1/a.md", "深度学习模型训练")
	seedContent(t, ix, "lib1", "/lib1/b.txt", "database indexing primer")
	if err := ix.Close(); err != nil {
		t.Fatal(err)
	}

	// 模拟引入 FTS 之前的老库:删掉 FTS 表与触发器,user_version 归零。
	raw, err := sql.Open("sqlite", "file:"+filepath.ToSlash(filepath.Join(dir, "index.db")))
	if err != nil {
		t.Fatal(err)
	}
	for _, stmt := range []string{
		`DROP TRIGGER IF EXISTS content_fts_ai`,
		`DROP TRIGGER IF EXISTS content_fts_ad`,
		`DROP TRIGGER IF EXISTS content_fts_au`,
		`DROP TABLE IF EXISTS content_fts`,
		`PRAGMA user_version = 0`,
	} {
		if _, err := raw.Exec(stmt); err != nil {
			t.Fatalf("模拟旧库失败(%s): %v", stmt, err)
		}
	}
	if err := raw.Close(); err != nil {
		t.Fatal(err)
	}

	// 重新打开:应自动建表并 rebuild。
	ix, err = OpenIndex(dir)
	if err != nil {
		t.Fatal(err)
	}
	defer ix.Close()

	var ver int
	if err := ix.db.QueryRow(`PRAGMA user_version`).Scan(&ver); err != nil {
		t.Fatal(err)
	}
	if ver != contentFTSSchemaVersion {
		t.Errorf("user_version=%d, want %d", ver, contentFTSSchemaVersion)
	}
	var contentRows int
	if err := ix.db.QueryRow(`SELECT COUNT(*) FROM content`).Scan(&contentRows); err != nil {
		t.Fatal(err)
	}
	if got := ftsRowCount(t, ix); got != contentRows || got != 2 {
		t.Fatalf("rebuild 后 FTS 行数=%d, content 行数=%d, want 2/2", got, contentRows)
	}
	if r, _ := ix.SearchContent("深度学习", "", 50); len(r.Hits) != 1 || r.Hits[0].Name != "a.md" {
		t.Fatalf("rebuild 后 CJK 应命中 a.md,得到 %#v", r.Hits)
	}
	if r, _ := ix.SearchContent("indexing", "", 50); len(r.Hits) != 1 || r.Hits[0].Name != "b.txt" {
		t.Fatalf("rebuild 后 ASCII 应命中 b.txt,得到 %#v", r.Hits)
	}

	// 失步场景:清空 FTS 索引但保留 user_version,重启后应按行数差异重建。
	if _, err := ix.db.Exec(`INSERT INTO content_fts(content_fts) VALUES ('delete-all')`); err != nil {
		t.Fatal(err)
	}
	rebuild, err := contentFTSNeedsRebuild(ix.db)
	if err != nil {
		t.Fatal(err)
	}
	if !rebuild {
		t.Fatal("FTS 索引失步时应检测到需要重建")
	}
	if err := initContentFTS(ix.db); err != nil {
		t.Fatal(err)
	}
	if got := ftsRowCount(t, ix); got != 2 {
		t.Fatalf("失步重建后 FTS 行数=%d, want 2", got)
	}
	if r, _ := ix.SearchContent("database", "", 50); len(r.Hits) != 1 {
		t.Errorf("失步重建后应恢复检索,得到 %#v", r.Hits)
	}
}
