package main

import (
	"database/sql"
	"unicode/utf8"
)

// ============================================================
//  文件名 trigram 检索(第四轮性能优化 GO-P-01)
//  - files_fts 是外部内容表(content='files'),只镜像 files.name;
//    用 trigram 分词器,让 `name LIKE '%q%'` 这类子串搜索走索引,而不是全表扫描。
//  - 索引维护不走触发器,而是在 files 的写入点显式用「批量 SELECT」同步:
//    实测触发器逐行插入在整库切换(10 万行、单个短事务)上要 10 秒级,
//    会把别的写者堵到 busy_timeout 之外;而 `INSERT ... SELECT ... FROM files`
//    这种批量形态只有 3.7 µs/行(逐行触发器 106 µs/行,差 28 倍)。
//  - 旧库(没有版本记录)或索引失步(行数比对)时,启动阶段自动 rebuild,
//    幂等且不产生重复行。
// ============================================================

const (
	// nameFTSSchemaVersion 写在 meta 表,用于识别建表/同步版本。
	nameFTSSchemaVersion = "1"
	// nameFTSVersionKey 是 meta 表里记录该版本号的键。
	nameFTSVersionKey = "files_fts_version"
)

// nameFTSStatements 是幂等的建表 DDL。
var nameFTSStatements = []string{
	`CREATE VIRTUAL TABLE IF NOT EXISTS files_fts USING fts5(
		name,
		content='files',
		content_rowid='rowid',
		tokenize='trigram'
	)`,
}

// nameFTSExecer 是 *sql.DB 与 *sql.Tx 的公共子集,便于在事务内外复用同步逻辑。
type nameFTSExecer interface {
	Exec(query string, args ...any) (sql.Result, error)
}

// dropNameFTSRows 在删除 files 行之前,按同一条件把它们在 FTS 里的条目清掉。
// FTS5 的 'delete' 指令要求 (rowid, name) 与建索引时完全一致,因此从 files 表回读;
// 再用 files_fts_docsize 过滤掉本来就没被索引的行,避免对未建索引的 rowid
// 执行 'delete' 触发 FTS5 的 "database disk image is malformed"。
func dropNameFTSRows(ex nameFTSExecer, cond string, args ...any) error {
	_, err := ex.Exec(
		`INSERT INTO files_fts(files_fts, rowid, name)
		SELECT 'delete', rowid, name FROM files
		WHERE `+cond+` AND rowid IN (SELECT rowid FROM files_fts_docsize)`,
		args...)
	return err
}

// addNameFTSRows 在写入 files 行之后,按同一条件把它们的文件名补进 FTS 索引。
func addNameFTSRows(ex nameFTSExecer, cond string, args ...any) error {
	_, err := ex.Exec(`INSERT INTO files_fts(rowid, name) SELECT rowid, name FROM files WHERE `+cond, args...)
	return err
}

// initNameFTS 建立文件名 FTS 索引与同步触发器,必要时(旧库/失步)重建一次。
func initNameFTS(db *sql.DB) error {
	for _, stmt := range nameFTSStatements {
		if _, err := db.Exec(stmt); err != nil {
			return err
		}
	}
	rebuild, err := nameFTSNeedsRebuild(db)
	if err != nil {
		return err
	}
	if !rebuild {
		return nil
	}
	// 'rebuild' 会先清空 files_fts、再从 files 表重建,天然幂等。
	if _, err := db.Exec(`INSERT INTO files_fts(files_fts) VALUES ('rebuild')`); err != nil {
		return err
	}
	_, err = db.Exec(`INSERT OR REPLACE INTO meta(k, v) VALUES (?, ?)`,
		nameFTSVersionKey, nameFTSSchemaVersion)
	return err
}

// nameFTSNeedsRebuild 判断文件名 FTS 索引是否需要重建:
//   - meta 里没有版本记录(旧库,或首次引入);
//   - 或版本号与当前实现不一致;
//   - 或索引行数与 files 行数不一致(索引失步/残留)。
func nameFTSNeedsRebuild(db *sql.DB) (bool, error) {
	var ver string
	err := db.QueryRow(`SELECT v FROM meta WHERE k = ?`, nameFTSVersionKey).Scan(&ver)
	switch {
	case err == sql.ErrNoRows:
		return true, nil
	case err != nil:
		return false, err
	}
	if ver != nameFTSSchemaVersion {
		return true, nil
	}
	var fileRows, ftsRows int
	if err := db.QueryRow(`SELECT COUNT(*) FROM files`).Scan(&fileRows); err != nil {
		return false, err
	}
	// 注意:外部内容表上的 COUNT(*) FROM files_fts 会回读 files 表,无法反映
	// 索引自身状态;files_fts_docsize 才是每个已索引 docid 一条,用它比对。
	if err := db.QueryRow(`SELECT COUNT(*) FROM files_fts_docsize`).Scan(&ftsRows); err != nil {
		return false, err
	}
	return fileRows != ftsRows, nil
}

// rebuildNameFTS 按 files 表全量重建文件名 FTS 索引(幂等,可在任意连接执行)。
func rebuildNameFTS(db *sql.DB) error {
	_, err := db.Exec(`INSERT INTO files_fts(files_fts) VALUES ('rebuild')`)
	return err
}

// useNameFTS 报告关键词是否长到可以走 FTS5(trigram 需要至少 3 个字符)。
func useNameFTS(q string) bool {
	return utf8.RuneCountInString(q) >= contentFTSMinRunes
}

// searchOrderSQL 给出搜索结果排序子句;prefix 为空表示单表查询(files),
// 传 "f." 表示 JOIN 查询中限定到 files 表的别名。
func searchOrderSQL(mode, prefix string) string {
	order := "CASE " + prefix + "kind WHEN 'video' THEN 0 WHEN 'image' THEN 1 WHEN 'audio' THEN 2 ELSE 3 END, " +
		prefix + "name"
	if mode == SearchModeAll {
		order = prefix + "is_dir DESC, " + order
	}
	return order
}
