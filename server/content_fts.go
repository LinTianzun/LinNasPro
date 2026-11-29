package main

import (
	"database/sql"
	"strconv"
	"strings"
	"unicode/utf8"
)

// ============================================================
//  FTS5 全文检索(里程碑 B2)
//  - content_fts 是外部内容表(content='content'),只镜像可检索列 text;
//    用 trigram 分词器,支持中文等无空格语言的子串匹配。
//  - content 的 INSERT/UPDATE/DELETE 由触发器同步 FTS 索引。
//  - 旧库(早于 FTS 表)或用 PRAGMA user_version / 行数比对发现失步时,
//    启动阶段自动 rebuild,幂等且不产生重复行。
// ============================================================

const (
	// contentFTSSchemaVersion 写在 PRAGMA user_version,用于识别建表/同步版本。
	contentFTSSchemaVersion = 1
	// contentFTSMinRunes 是走 FTS5 匹配的最短关键词长度(trigram 需至少 3 个字符)。
	contentFTSMinRunes = 3
)

// contentFTSStatements 是幂等的建表与同步触发器 DDL。
var contentFTSStatements = []string{
	`CREATE VIRTUAL TABLE IF NOT EXISTS content_fts USING fts5(
		text,
		content='content',
		content_rowid='rowid',
		tokenize='trigram'
	)`,
	`CREATE TRIGGER IF NOT EXISTS content_fts_ai AFTER INSERT ON content BEGIN
		INSERT INTO content_fts(rowid, text) VALUES (new.rowid, new.text);
	END`,
	`CREATE TRIGGER IF NOT EXISTS content_fts_ad AFTER DELETE ON content BEGIN
		INSERT INTO content_fts(content_fts, rowid, text) VALUES ('delete', old.rowid, old.text);
	END`,
	`CREATE TRIGGER IF NOT EXISTS content_fts_au AFTER UPDATE ON content BEGIN
		INSERT INTO content_fts(content_fts, rowid, text) VALUES ('delete', old.rowid, old.text);
		INSERT INTO content_fts(rowid, text) VALUES (new.rowid, new.text);
	END`,
}

// initContentFTS 创建 FTS5 外部内容表与同步触发器,并在必要时(旧库 / 索引失步)
// 重建一次索引。整个过程幂等:重复启动不会产生重复行,也不会丢数据。
func initContentFTS(db *sql.DB) error {
	for _, stmt := range contentFTSStatements {
		if _, err := db.Exec(stmt); err != nil {
			return err
		}
	}

	rebuild, err := contentFTSNeedsRebuild(db)
	if err != nil {
		return err
	}
	if !rebuild {
		return nil
	}
	// 'rebuild' 会先清空 FTS 索引、再从 content 表重建,天然幂等。
	if _, err := db.Exec(`INSERT INTO content_fts(content_fts) VALUES ('rebuild')`); err != nil {
		return err
	}
	_, err = db.Exec(`PRAGMA user_version = ` + strconv.Itoa(contentFTSSchemaVersion))
	return err
}

// contentFTSNeedsRebuild 判断现有 FTS 索引是否需要重建:
//   - user_version 低于当前版本(旧库,或首次引入 FTS);
//   - 或 FTS 索引行数与 content 行数不一致(索引失步/残留)。
func contentFTSNeedsRebuild(db *sql.DB) (bool, error) {
	var ver int
	if err := db.QueryRow(`PRAGMA user_version`).Scan(&ver); err != nil {
		return false, err
	}
	if ver < contentFTSSchemaVersion {
		return true, nil
	}
	var contentRows, ftsRows int
	if err := db.QueryRow(`SELECT COUNT(*) FROM content`).Scan(&contentRows); err != nil {
		return false, err
	}
	// 注意:外部内容表上的 COUNT(*) FROM content_fts 会回读 content 表,无法
	// 反映索引自身状态;content_fts_docsize 才是每个已索引 docid 一条,用它比对。
	if err := db.QueryRow(`SELECT COUNT(*) FROM content_fts_docsize`).Scan(&ftsRows); err != nil {
		return false, err
	}
	return contentRows != ftsRows, nil
}

// ftsPhrase 把用户关键词包成一个 FTS5 短语(引号内的双引号按规则翻倍转义),
// 既避免 MATCH 语法注入,又保留 trigram 的子串匹配语义。
func ftsPhrase(q string) string {
	return `"` + strings.ReplaceAll(q, `"`, `""`) + `"`
}

// useContentFTS 报告关键词是否长到可以走 FTS5(trigram 需要至少 3 个字符)。
func useContentFTS(q string) bool {
	return utf8.RuneCountInString(q) >= contentFTSMinRunes
}
