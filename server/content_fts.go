package main

import (
	"database/sql"
	"strconv"
	"strings"
	"time"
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

// ============================================================
//  FTS 写入自愈
//  - content 表的 INSERT/UPDATE/DELETE 由触发器同步 content_fts;若索引与
//    content 失步(历史版本、异常退出、外部工具改库等),触发器里的 'delete'
//    指令会报 "database disk image is malformed",导致该文件永远写不进正文索引。
//  - 这里在写入失败时自动按 content 重建一次 FTS 索引并重试,把「永久失败」
//    变成一次性自愈;数据库忙(SQLITE_BUSY)时也做短暂退避重试。
// ============================================================

const (
	// ftsWriteAttempts 是遇到 SQLITE_BUSY 时的最大尝试次数。
	ftsWriteAttempts = 3
	// ftsRepairCooldown 内只做一次全量重建,避免多 worker 反复重建。
	ftsRepairCooldown = 10 * time.Second
)

// isBusyDBErr 报告错误是否为数据库忙/被锁(malformed 之外的临时错误)。
func isBusyDBErr(err error) bool {
	if err == nil {
		return false
	}
	s := strings.ToLower(err.Error())
	return strings.Contains(s, "database is locked") ||
		strings.Contains(s, "database table is locked") ||
		strings.Contains(s, "sqlite_busy")
}

// isMalformedDBErr 报告错误是否为 FTS5/数据库结构性损坏(索引失步)。
func isMalformedDBErr(err error) bool {
	if err == nil {
		return false
	}
	s := strings.ToLower(err.Error())
	return strings.Contains(s, "malformed") || strings.Contains(s, "corrupt")
}

// rebuildContentFTS 按 content 表全量重建 FTS 索引(幂等,可在任意连接执行)。
func rebuildContentFTS(db *sql.DB) error {
	_, err := db.Exec(`INSERT INTO content_fts(content_fts) VALUES ('rebuild')`)
	return err
}

// repairContentFTS 串行化地重建 FTS 索引;冷却期内直接返回,让调用方重试写入。
func (ix *Index) repairContentFTS() error {
	ix.ftsRepairMu.Lock()
	defer ix.ftsRepairMu.Unlock()
	if !ix.ftsRepairedAt.IsZero() && time.Since(ix.ftsRepairedAt) < ftsRepairCooldown {
		return nil
	}
	if err := rebuildContentFTS(ix.db); err != nil {
		return err
	}
	ix.ftsRepairedAt = time.Now()
	return nil
}

// execFTSWrite 执行会触发 content_fts 同步的写语句:忙时退避重试,索引失步时
// 自动重建 FTS 后重试一次。返回最终(可能仍失败)的错误。
func (ix *Index) execFTSWrite(stmt string, args ...any) error {
	var err error
	for attempt := 0; attempt < ftsWriteAttempts; attempt++ {
		if _, err = ix.db.Exec(stmt, args...); err == nil {
			return nil
		}
		if !isBusyDBErr(err) {
			break
		}
		time.Sleep(time.Duration(attempt+1) * 100 * time.Millisecond)
	}
	if err == nil || !isMalformedDBErr(err) {
		return err
	}
	if rerr := ix.repairContentFTS(); rerr != nil {
		return err
	}
	_, retryErr := ix.db.Exec(stmt, args...)
	return retryErr
}


// useContentFTS 报告关键词是否长到可以走 FTS5(trigram 需要至少 3 个字符)。
func useContentFTS(q string) bool {
	return utf8.RuneCountInString(q) >= contentFTSMinRunes
}
