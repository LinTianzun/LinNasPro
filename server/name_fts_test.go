package main

import (
	"database/sql"
	"fmt"
	"strings"
	"testing"
	"time"
)

// nameFTSSyncAll 在测试直接改写 files 表后重建整个文件名索引,
// 让「手工种数据」的用例与生产写入路径保持一致。
func nameFTSSyncAll(t testing.TB, ix *Index) {
	t.Helper()
	if err := rebuildNameFTS(ix.db); err != nil {
		t.Fatalf("重建文件名索引失败: %v", err)
	}
}

// nameFTSInsert 直接向 files 表写一行并同步文件名索引,用于构造测试数据。
func nameFTSInsert(t testing.TB, ix *Index, libID, path, name, kind string, isDir bool) {
	t.Helper()
	dir := int64(0)
	if isDir {
		dir = 1
	}
	_, err := ix.db.Exec(`INSERT INTO files(lib_id,path,parent,name,is_dir,size,mod_time,kind,taken_time)
		VALUES (?,?,?,?,?,?,?,?,?)`,
		libID, path, "/"+libID, name, dir, 1, 1000, kind, 1000)
	if err != nil {
		t.Fatalf("写入索引行 %q 失败: %v", path, err)
	}
	// 与生产写入点保持一致:files 行插入后立刻按同一条件补文件名索引。
	if err := addNameFTSRows(ix.db, `lib_id = ? AND path = ?`, libID, path); err != nil {
		t.Fatalf("同步文件名索引 %q 失败: %v", path, err)
	}
}

// nameFTSSeed 批量写入 n 行文件名,名称贴近真实相册/文档混合目录。
func nameFTSSeed(tb testing.TB, ix *Index, n int) {
	tb.Helper()
	tx, err := ix.db.Begin()
	if err != nil {
		tb.Fatalf("开启事务失败: %v", err)
	}
	stmt, err := tx.Prepare(`INSERT INTO files(lib_id,path,parent,name,is_dir,size,mod_time,kind,taken_time)
		VALUES (?,?,?,?,?,?,?,?,?)`)
	if err != nil {
		tb.Fatalf("准备插入失败: %v", err)
	}
	defer func() { _ = stmt.Close() }()
	for i := 0; i < n; i++ {
		var name, kind string
		switch i % 4 {
		case 0:
			name, kind = fmt.Sprintf("IMG_%06d.jpg", i), "image"
		case 1:
			name, kind = fmt.Sprintf("VID_%06d.mp4", i), "video"
		case 2:
			name, kind = fmt.Sprintf("holiday_%06d_%s.txt", i, strings.Repeat("x", i%7)), "other"
		default:
			name, kind = fmt.Sprintf("document-%06d.pdf", i), "other"
		}
		if err := func() error {
			_, execErr := stmt.Exec("lib1", fmt.Sprintf("/lib1/dir%03d/%s", i%500, name), "/lib1", name, 0, 1, 1000, kind, 1000)
			return execErr
		}(); err != nil {
			tb.Fatalf("写入第 %d 行失败: %v", i, err)
		}
		if (i+1)%2000 == 0 {
			if err := tx.Commit(); err != nil {
				tb.Fatalf("批量提交失败: %v", err)
			}
			if tx, err = ix.db.Begin(); err != nil {
				tb.Fatalf("开启下一批事务失败: %v", err)
			}
			if stmt, err = tx.Prepare(`INSERT INTO files(lib_id,path,parent,name,is_dir,size,mod_time,kind,taken_time)
				VALUES (?,?,?,?,?,?,?,?,?)`); err != nil {
				tb.Fatalf("准备下一批插入失败: %v", err)
			}
		}
	}
	if err := tx.Commit(); err != nil {
		tb.Fatalf("提交最后一批失败: %v", err)
	}
}

// likeSearchRef 复刻优化前的 LIKE 全表扫描实现,作为语义对照的基准。
func (ix *Index) likeSearchRef(q, libID string, limit int, mode string) ([]IndexHit, error) {
	args := []any{"%" + q + "%"}
	where := "name LIKE ?"
	switch mode {
	case SearchModeDir:
		where += " AND is_dir = 1"
	case SearchModeAll:
	default:
		where += " AND is_dir = 0"
	}
	if libID != "" {
		where += " AND lib_id = ?"
		args = append(args, libID)
	}
	order := searchOrderSQL(mode, "")
	args = append(args, limit)
	rows, err := ix.db.Query(`SELECT lib_id,path,name,size,mod_time,kind FROM files WHERE `+where+
		` ORDER BY `+order+` LIMIT ?`, args...)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	return scanHits(rows)
}

func openNameFTSIndex(t testing.TB) *Index {
	t.Helper()
	ix, err := OpenIndex(t.TempDir())
	if err != nil {
		t.Fatalf("打开索引失败: %v", err)
	}
	t.Cleanup(func() { _ = ix.Close() })
	return ix
}

// FTS 路径与 LIKE 路径必须返回完全一致的结果(集合、顺序、limit 截断都一致)。
func TestNameFTSSearchMatchesLike(t *testing.T) {
	ix := openNameFTSIndex(t)
	rows := []struct {
		path, name, kind string
		isDir            bool
	}{
		{"/lib1/a/IMG_000001.jpg", "IMG_000001.jpg", "image", false},
		{"/lib1/a/img_000002.jpg", "img_000002.jpg", "image", false},
		{"/lib1/a/VID_000003.mp4", "VID_000003.mp4", "video", false},
		{"/lib1/b/holiday Photo 2024.jpg", "holiday Photo 2024.jpg", "image", false},
		{"/lib1/b/假期相册", "假期相册", "other", true},
		{"/lib1/b/假期相册第二辑", "假期相册第二辑", "other", true},
		{"/lib1/c/document-2024.pdf", "document-2024.pdf", "other", false},
		{"/lib1/c/report.FINAL.docx", "report.FINAL.docx", "other", false},
	}
	for _, r := range rows {
		nameFTSInsert(t, ix, "lib1", r.path, r.name, r.kind, r.isDir)
	}

	queries := []string{"IMG", "img", "holiday", "假期", "2024", "FINAL", "final", "VID_000003", "不存在", "相册"}
	modes := []string{SearchModeFile, SearchModeDir, SearchModeAll}
	for _, q := range queries {
		for _, mode := range modes {
			got, err := ix.Search(q, "", 100, mode)
			if err != nil {
				t.Fatalf("Search(%q, %s) 报错: %v", q, mode, err)
			}
			want, err := ix.likeSearchRef(q, "", 100, mode)
			if err != nil {
				t.Fatalf("参考实现 Search(%q, %s) 报错: %v", q, mode, err)
			}
			if len(got) != len(want) {
				t.Fatalf("q=%q mode=%s: FTS 结果 %d 条, LIKE 结果 %d 条", q, mode, len(got), len(want))
			}
			for i := range got {
				if got[i].Path != want[i].Path {
					t.Fatalf("q=%q mode=%s 第 %d 条不一致: FTS=%q LIKE=%q", q, mode, i, got[i].Path, want[i].Path)
				}
			}
		}
	}

	// 库过滤与 limit 截断也必须一致。
	got, err := ix.Search("holiday", "lib1", 2, SearchModeFile)
	if err != nil {
		t.Fatalf("带库过滤的 Search 报错: %v", err)
	}
	want, err := ix.likeSearchRef("holiday", "lib1", 2, SearchModeFile)
	if err != nil {
		t.Fatalf("参考实现报错: %v", err)
	}
	if len(got) != len(want) || len(got) > 2 {
		t.Fatalf("limit/库过滤不一致: FTS=%d LIKE=%d", len(got), len(want))
	}
}

// 短关键词(trigram 无法建令牌)必须自动退回 LIKE,并仍然命中。
func TestNameFTSFallsBackForShortQuery(t *testing.T) {
	ix := openNameFTSIndex(t)
	nameFTSInsert(t, ix, "lib1", "/lib1/ab.jpg", "ab.jpg", "image", false)
	nameFTSInsert(t, ix, "lib1", "/lib1/abc.jpg", "abc.jpg", "image", false)

	for _, q := range []string{"a", "ab", "abc"} {
		if useNameFTS(q) != (len([]rune(q)) >= contentFTSMinRunes) {
			t.Fatalf("useNameFTS(%q) 判定错误", q)
		}
		hits, err := ix.Search(q, "", 100, SearchModeFile)
		if err != nil {
			t.Fatalf("Search(%q) 报错: %v", q, err)
		}
		if len(hits) == 0 {
			t.Fatalf("Search(%q) 应有命中", q)
		}
	}
}

// nameFTSReplaceRow 复刻 Reconcile 里「INSERT OR REPLACE 一行」的写法
// (index.go 中同名步骤):先按 (库, 路径) 删旧 FTS 条目,写完再补新的。
func nameFTSReplaceRow(t *testing.T, ix *Index, libID, path, name string) {
	t.Helper()
	tx, err := ix.db.Begin()
	if err != nil {
		t.Fatalf("开启事务失败: %v", err)
	}
	defer func() { _ = tx.Rollback() }()
	if err := dropNameFTSRows(tx, `lib_id = ? AND path = ?`, libID, path); err != nil {
		t.Fatalf("清理旧文件名索引失败: %v", err)
	}
	if _, err := tx.Exec(`INSERT OR REPLACE INTO files
		(lib_id,path,parent,name,is_dir,size,mod_time,kind,taken_time) VALUES (?,?,?,?,?,?,?,?,?)`,
		libID, path, "/"+libID, name, 0, 1, 1000, "image", 1000); err != nil {
		t.Fatalf("写入索引行失败: %v", err)
	}
	if err := addNameFTSRows(tx, `lib_id = ? AND path = ?`, libID, path); err != nil {
		t.Fatalf("补文件名索引失败: %v", err)
	}
	if err := tx.Commit(); err != nil {
		t.Fatalf("提交失败: %v", err)
	}
}

// 生产写入路径(单行替换 / 子树删除 / 整库删除)必须让索引行数与 files 一致。
func TestNameFTSStaysInSync(t *testing.T) {
	ix := openNameFTSIndex(t)
	nameFTSInsert(t, ix, "lib1", "/lib1/keep.jpg", "keep.jpg", "image", false)
	nameFTSInsert(t, ix, "lib1", "/lib1/old-name.jpg", "old-name.jpg", "image", false)
	nameFTSInsert(t, ix, "lib1", "/lib1/gone.jpg", "gone.jpg", "image", false)

	assertNameFTSSynced(t, ix)

	// 改名(等价于对账时替换同一路径的行):旧名不再命中,新名命中。
	nameFTSReplaceRow(t, ix, "lib1", "/lib1/old-name.jpg", "new-name.jpg")
	if hits := mustSearch(t, ix, "old-name", SearchModeFile); len(hits) != 0 {
		t.Fatalf("改名后旧名仍能搜到: %+v", hits)
	}
	if hits := mustSearch(t, ix, "new-name", SearchModeFile); len(hits) != 1 {
		t.Fatalf("改名后新名搜不到,命中 %d 条", len(hits))
	}
	assertNameFTSSynced(t, ix)

	// 删除走生产函数 removeSubtreeRows(单文件即子树只有自己)。
	ix.removeSubtreeRows("lib1", "/lib1/gone.jpg")
	if hits := mustSearch(t, ix, "gone", SearchModeFile); len(hits) != 0 {
		t.Fatalf("删除后仍能搜到: %+v", hits)
	}
	assertNameFTSSynced(t, ix)

	// 整库删除(移除存储库)也必须同步;RemoveLibRows 是异步的,轮询等待。
	ix.RemoveLibRows("lib1")
	deadline := time.Now().Add(5 * time.Second)
	for {
		var n int
		if err := ix.db.QueryRow(`SELECT COUNT(*) FROM files`).Scan(&n); err == nil && n == 0 {
			break
		}
		if time.Now().After(deadline) {
			t.Fatalf("RemoveLibRows 后索引未清空")
		}
		time.Sleep(10 * time.Millisecond)
	}
	if hits := mustSearch(t, ix, "keep", SearchModeAll); len(hits) != 0 {
		t.Fatalf("清空库后仍能搜到: %+v", hits)
	}
	assertNameFTSSynced(t, ix)
}

// 整库切换(swapStaging)是索引热路径,文件名索引必须跟着整库替换而不是残留旧行。
func TestNameFTSSwapStagingKeepsSync(t *testing.T) {
	ix := openNameFTSIndex(t)
	nameFTSInsert(t, ix, "lib1", "/lib1/stale-old.jpg", "stale-old.jpg", "image", false)

	for i, name := range []string{"fresh-one.jpg", "fresh-two.jpg"} {
		if _, err := ix.db.Exec(`INSERT INTO files_staging
			(lib_id,path,parent,name,is_dir,size,mod_time,kind,taken_time) VALUES (?,?,?,?,?,?,?,?,?)`,
			"lib1", fmt.Sprintf("/lib1/%s", name), "/lib1", name, 0, 1, 2000+i, "image", 2000); err != nil {
			t.Fatalf("写入 staging 失败: %v", err)
		}
	}
	if err := ix.swapStaging("lib1"); err != nil {
		t.Fatalf("切换 staging 失败: %v", err)
	}
	assertNameFTSSynced(t, ix)
	if hits := mustSearch(t, ix, "stale-old", SearchModeAll); len(hits) != 0 {
		t.Fatalf("整库切换后旧文件仍能搜到: %+v", hits)
	}
	for _, name := range []string{"fresh-one", "fresh-two"} {
		if hits := mustSearch(t, ix, name, SearchModeAll); len(hits) != 1 {
			t.Fatalf("整库切换后搜不到 %q,命中 %d 条", name, len(hits))
		}
	}
}

func assertNameFTSSynced(t testing.TB, ix *Index) {
	t.Helper()
	var fileRows, ftsRows int
	if err := ix.db.QueryRow(`SELECT COUNT(*) FROM files`).Scan(&fileRows); err != nil {
		t.Fatalf("统计 files 失败: %v", err)
	}
	if err := ix.db.QueryRow(`SELECT COUNT(*) FROM files_fts_docsize`).Scan(&ftsRows); err != nil {
		t.Fatalf("统计 files_fts 失败: %v", err)
	}
	if fileRows != ftsRows {
		t.Fatalf("索引失步: files=%d files_fts=%d", fileRows, ftsRows)
	}
}

func mustSearch(t testing.TB, ix *Index, q, mode string) []IndexHit {
	t.Helper()
	hits, err := ix.Search(q, "", 100, mode)
	if err != nil {
		t.Fatalf("Search(%q) 报错: %v", q, err)
	}
	return hits
}

// 旧库(无版本记录)与失步索引在启动阶段必须自动重建。
func TestNameFTSRebuildsOnOpen(t *testing.T) {
	dir := t.TempDir()
	ix, err := OpenIndex(dir)
	if err != nil {
		t.Fatalf("打开索引失败: %v", err)
	}
	nameFTSInsert(t, ix, "lib1", "/lib1/needle.jpg", "needle.jpg", "image", false)
	if err := ix.Close(); err != nil {
		t.Fatalf("关闭索引失败: %v", err)
	}

	// 模拟旧库:清掉版本记录,并人为删空 FTS 索引。
	raw, err := sql.Open("sqlite", "file:"+strings.ReplaceAll(dir+"/index.db", "\\", "/")+
		"?_pragma=busy_timeout(5000)&_pragma=journal_mode(WAL)")
	if err != nil {
		t.Fatalf("直连索引库失败: %v", err)
	}
	if _, err := raw.Exec(`DELETE FROM meta WHERE k = ?`, nameFTSVersionKey); err != nil {
		t.Fatalf("清除版本记录失败: %v", err)
	}
	if _, err := raw.Exec(`INSERT INTO files_fts(files_fts) VALUES ('delete-all')`); err != nil {
		t.Fatalf("清空 FTS 失败: %v", err)
	}
	_ = raw.Close()

	reopened, err := OpenIndex(dir)
	if err != nil {
		t.Fatalf("重新打开索引失败: %v", err)
	}
	defer func() { _ = reopened.Close() }()
	assertNameFTSSynced(t, reopened)
	if hits := mustSearch(t, reopened, "needle", SearchModeFile); len(hits) != 1 {
		t.Fatalf("重建后搜不到目标文件,命中 %d 条", len(hits))
	}
	ok, err := nameFTSNeedsRebuild(reopened.db)
	if err != nil {
		t.Fatalf("判定失步失败: %v", err)
	}
	if ok {
		t.Fatalf("重建后仍判定为需要重建")
	}
}

// BenchmarkSearchLIKE 是优化前的全表扫描成本(10 万行)。
func BenchmarkSearchLIKE(b *testing.B) {
	ix := openNameFTSIndex(b)
	nameFTSSeed(b, ix, 100000)
	for _, q := range []string{"holiday_0042", "IMG_09", "document"} {
		b.Run(q, func(b *testing.B) {
			b.ReportAllocs()
			b.ResetTimer()
			for i := 0; i < b.N; i++ {
				hits, err := ix.likeSearchRef(q, "", 100, SearchModeFile)
				if err != nil {
					b.Fatalf("LIKE 搜索失败: %v", err)
				}
				_ = hits
			}
		})
	}
}

// BenchmarkSearchFTS 是优化后的 trigram 索引成本(10 万行)。
func BenchmarkSearchFTS(b *testing.B) {
	ix := openNameFTSIndex(b)
	nameFTSSeed(b, ix, 100000)
	for _, q := range []string{"holiday_0042", "IMG_09", "document"} {
		b.Run(q, func(b *testing.B) {
			b.ReportAllocs()
			b.ResetTimer()
			for i := 0; i < b.N; i++ {
				hits, err := ix.Search(q, "", 100, SearchModeFile)
				if err != nil {
					b.Fatalf("FTS 搜索失败: %v", err)
				}
				_ = hits
			}
		})
	}
}

// BenchmarkNameFTSSeedBulk 是不维护文件名索引时批量写入 2 万行的基准。
func BenchmarkNameFTSSeedBulk(b *testing.B) {
	ix := openNameFTSIndex(b)
	b.ReportAllocs()
	b.ResetTimer()
	nameFTSSeed(b, ix, 20000)
}

// BenchmarkNameFTSBulkBackfill 量化的正是整库切换里的实际写法:
// 表内已有数据后,用一条 `INSERT ... SELECT ... FROM files` 批量补文件名索引。
func BenchmarkNameFTSBulkBackfill(b *testing.B) {
	ix := openNameFTSIndex(b)
	nameFTSSeed(b, ix, 20000)
	b.ReportAllocs()
	b.ResetTimer()
	for i := 0; i < b.N; i++ {
		if _, err := ix.db.Exec(`INSERT INTO files_fts(files_fts) VALUES ('delete-all')`); err != nil {
			b.Fatalf("清空 FTS 失败: %v", err)
		}
		if err := addNameFTSRows(ix.db, `lib_id = ?`, "lib1"); err != nil {
			b.Fatalf("批量回填失败: %v", err)
		}
	}
}

// BenchmarkNameFTSSwapStaging 是索引热路径的端到端基准:
// 2 万行整库切换(旧行删除 -> staging 行插入 -> 文件名索引整库重建)。
func BenchmarkNameFTSSwapStaging(b *testing.B) {
	ix := openNameFTSIndex(b)
	nameFTSSeed(b, ix, 20000)
	b.ReportAllocs()
	b.ResetTimer()
	for i := 0; i < b.N; i++ {
		if _, err := ix.db.Exec(`INSERT INTO files_staging
			(lib_id,path,parent,name,is_dir,size,mod_time,kind,taken_time)
			SELECT lib_id,path,parent,name,is_dir,size,mod_time,kind,taken_time
			FROM files WHERE lib_id = ?`, "lib1"); err != nil {
			b.Fatalf("写入 staging 失败: %v", err)
		}
		if err := ix.swapStaging("lib1"); err != nil {
			b.Fatalf("切换 staging 失败: %v", err)
		}
	}
}
