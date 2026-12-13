package main

import (
	"database/sql"
	"path/filepath"
	"testing"
)

// openRawSQLite 直接打开测试用的数据库文件(驱动已在 index.go 中注册)。
func openRawSQLite(t *testing.T, path string) *sql.DB {
	t.Helper()
	db, err := sql.Open("sqlite", "file:"+filepath.ToSlash(path))
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { _ = db.Close() })
	return db
}

func tableColumns(t *testing.T, db *sql.DB, table string) map[string]bool {
	t.Helper()
	rows, err := db.Query(`PRAGMA table_info(` + table + `)`)
	if err != nil {
		t.Fatal(err)
	}
	defer rows.Close()
	cols := map[string]bool{}
	for rows.Next() {
		var (
			cid, notNull, pk int
			name, typ        string
			dflt             any
		)
		if err := rows.Scan(&cid, &name, &typ, &notNull, &dflt, &pk); err != nil {
			t.Fatal(err)
		}
		cols[name] = true
	}
	if err := rows.Err(); err != nil {
		t.Fatal(err)
	}
	return cols
}

// 旧版 index.db(没有 schema_migrations / files_staging)升级后应保留数据,
// 登记为 v1,并且重复启动不会重复登记。
func TestIndexLegacyDatabaseMigratesToV1(t *testing.T) {
	dir := t.TempDir()
	raw := openRawSQLite(t, filepath.Join(dir, "index.db"))
	for _, stmt := range []string{
		`CREATE TABLE files (
			lib_id TEXT NOT NULL, path TEXT NOT NULL, parent TEXT NOT NULL,
			name TEXT NOT NULL, is_dir INTEGER NOT NULL, size INTEGER NOT NULL,
			mod_time INTEGER NOT NULL, kind TEXT NOT NULL, PRIMARY KEY (lib_id, path))`,
		`CREATE TABLE meta (k TEXT PRIMARY KEY, v TEXT NOT NULL)`,
		`CREATE TABLE file_sig (
			lib_id TEXT NOT NULL, path TEXT NOT NULL, size INTEGER NOT NULL,
			mod_time INTEGER NOT NULL, sig TEXT NOT NULL, sig_at INTEGER NOT NULL,
			PRIMARY KEY (lib_id, path))`,
		`CREATE TABLE content (
			lib_id TEXT NOT NULL, path TEXT NOT NULL, mtime INTEGER NOT NULL,
			size INTEGER NOT NULL, text TEXT NOT NULL, indexed_at INTEGER NOT NULL,
			PRIMARY KEY (lib_id, path))`,
		`CREATE TABLE content_meta (k TEXT PRIMARY KEY, v TEXT NOT NULL)`,
	} {
		if _, err := raw.Exec(stmt); err != nil {
			t.Fatal(err)
		}
	}
	if _, err := raw.Exec(`INSERT INTO files
		(lib_id,path,parent,name,is_dir,size,mod_time,kind) VALUES ('lib1','/lib1/old.txt','/lib1','old.txt',0,1,1,'other')`); err != nil {
		t.Fatal(err)
	}
	if err := raw.Close(); err != nil {
		t.Fatal(err)
	}

	ix, err := OpenIndex(dir)
	if err != nil {
		t.Fatal(err)
	}
	defer ix.Close()

	wantVer := len(indexMigrations)
	if v, err := currentSchemaVersion(ix.db); err != nil || v != wantVer {
		t.Fatalf("schema version = %d (err=%v), want %d", v, err, wantVer)
	}
	var rows int
	if err := ix.db.QueryRow(`SELECT COUNT(*) FROM schema_migrations`).Scan(&rows); err != nil {
		t.Fatal(err)
	}
	if rows != wantVer {
		t.Fatalf("schema_migrations rows = %d, want %d", rows, wantVer)
	}
	var staging int
	if err := ix.db.QueryRow(`SELECT COUNT(*) FROM files_staging`).Scan(&staging); err != nil {
		t.Fatalf("files_staging table missing: %v", err)
	}
	var old int
	if err := ix.db.QueryRow(`SELECT COUNT(*) FROM files WHERE path = '/lib1/old.txt'`).Scan(&old); err != nil {
		t.Fatal(err)
	}
	if old != 1 {
		t.Fatalf("legacy row lost after migration")
	}
	// v2 迁移应为旧行补上 taken_time = mod_time,媒体时间轴才有可排序时间。
	var taken int64
	if err := ix.db.QueryRow(`SELECT taken_time FROM files WHERE path = '/lib1/old.txt'`).Scan(&taken); err != nil {
		t.Fatalf("taken_time missing: %v", err)
	}
	if taken != 1 {
		t.Fatalf("taken_time = %d, want mod_time 1", taken)
	}
	_ = ix.Close()

	// 再次打开:迁移已登记,不应重复执行。
	ix2, err := OpenIndex(dir)
	if err != nil {
		t.Fatal(err)
	}
	defer ix2.Close()
	if err := ix2.db.QueryRow(`SELECT COUNT(*) FROM schema_migrations`).Scan(&rows); err != nil {
		t.Fatal(err)
	}
	if rows != wantVer {
		t.Fatalf("schema_migrations rows after reopen = %d, want %d", rows, wantVer)
	}
}

// 旧版 space.db 缺少 device_* / vpath 列时,升级应补列且保留数据。
func TestSpaceLegacyDatabaseMigratesToV1(t *testing.T) {
	dir := t.TempDir()
	raw := openRawSQLite(t, filepath.Join(dir, "space.db"))
	for _, stmt := range []string{
		`CREATE TABLE space_messages (
			seq INTEGER PRIMARY KEY AUTOINCREMENT, owner TEXT NOT NULL, kind TEXT NOT NULL,
			body TEXT NOT NULL, sender TEXT NOT NULL, client_id TEXT NOT NULL DEFAULT '',
			created INTEGER NOT NULL, reply_to INTEGER NOT NULL DEFAULT 0,
			reply_sender TEXT NOT NULL DEFAULT '', reply_text TEXT NOT NULL DEFAULT '')`,
		`CREATE TABLE space_attachments (
			id TEXT PRIMARY KEY, owner TEXT NOT NULL, message_seq INTEGER NOT NULL DEFAULT 0,
			name TEXT NOT NULL, size INTEGER NOT NULL, mime TEXT NOT NULL,
			path TEXT NOT NULL, created INTEGER NOT NULL)`,
	} {
		if _, err := raw.Exec(stmt); err != nil {
			t.Fatal(err)
		}
	}
	if _, err := raw.Exec(`INSERT INTO space_messages(owner,kind,body,sender,created)
		VALUES ('u1','text','hello','u1',1)`); err != nil {
		t.Fatal(err)
	}
	if _, err := raw.Exec(`INSERT INTO space_attachments(id,owner,message_seq,name,size,mime,path,created)
		VALUES ('a1','u1',1,'x.bin',3,'application/octet-stream','/tmp/x',1)`); err != nil {
		t.Fatal(err)
	}
	if err := raw.Close(); err != nil {
		t.Fatal(err)
	}

	st, err := openSpaceStore(dir)
	if err != nil {
		t.Fatal(err)
	}
	defer st.db.Close()

	if v, err := currentSchemaVersion(st.db); err != nil || v != 1 {
		t.Fatalf("schema version = %d (err=%v), want 1", v, err)
	}
	msgCols := tableColumns(t, st.db, "space_messages")
	for _, col := range []string{"device_id", "device_name", "platform"} {
		if !msgCols[col] {
			t.Errorf("space_messages missing column %q after migration", col)
		}
	}
	if !tableColumns(t, st.db, "space_attachments")["vpath"] {
		t.Error("space_attachments missing vpath after migration")
	}
	var body, vpath string
	if err := st.db.QueryRow(`SELECT body FROM space_messages WHERE seq = 1`).Scan(&body); err != nil {
		t.Fatal(err)
	}
	if body != "hello" {
		t.Fatalf("legacy message body = %q, want hello", body)
	}
	if err := st.db.QueryRow(`SELECT vpath FROM space_attachments WHERE id = 'a1'`).Scan(&vpath); err != nil {
		t.Fatal(err)
	}
	if vpath != "" {
		t.Fatalf("legacy attachment vpath = %q, want empty", vpath)
	}
}

// 已登记 v1 但缺 conv_id 的老库(1.18.83 → 1.18.84 的真实升级路径)必须能打开:
// v2 幂等 DDL 里先建 idx_space_msg_conv 会以 "no such column: conv_id" 失败,
// 导致 /api/space/* 全部 503。回归用例锁住「先补列、后建索引」的顺序。
func TestSpaceV2UpgradeFromRegisteredV1AddsConvID(t *testing.T) {
	dir := t.TempDir()
	raw := openRawSQLite(t, filepath.Join(dir, "space.db"))
	for _, stmt := range []string{
		`CREATE TABLE space_messages (
			seq INTEGER PRIMARY KEY AUTOINCREMENT, owner TEXT NOT NULL, kind TEXT NOT NULL,
			body TEXT NOT NULL, sender TEXT NOT NULL, client_id TEXT NOT NULL DEFAULT '',
			created INTEGER NOT NULL, reply_to INTEGER NOT NULL DEFAULT 0,
			reply_sender TEXT NOT NULL DEFAULT '', reply_text TEXT NOT NULL DEFAULT '',
			device_id TEXT NOT NULL DEFAULT '', device_name TEXT NOT NULL DEFAULT '',
			platform TEXT NOT NULL DEFAULT '')`,
		`CREATE TABLE schema_migrations (
			version INTEGER PRIMARY KEY, name TEXT NOT NULL, applied_at INTEGER NOT NULL)`,
		`INSERT INTO schema_migrations(version,name,applied_at) VALUES (1,'baseline',1)`,
		`INSERT INTO space_messages(owner,kind,body,sender,created) VALUES ('u1','text','hi','u1',1)`,
	} {
		if _, err := raw.Exec(stmt); err != nil {
			t.Fatal(err)
		}
	}
	if err := raw.Close(); err != nil {
		t.Fatal(err)
	}

	st, err := openSpaceStore(dir)
	if err != nil {
		t.Fatalf("openSpaceStore on registered-v1 legacy db: %v", err)
	}
	defer st.db.Close()

	if !tableColumns(t, st.db, "space_messages")["conv_id"] {
		t.Fatal("space_messages missing conv_id after v2 upgrade")
	}
	var body string
	if err := st.db.QueryRow(`SELECT body FROM space_messages WHERE seq = 1`).Scan(&body); err != nil {
		t.Fatal(err)
	}
	if body != "hi" {
		t.Fatalf("legacy body = %q, want hi", body)
	}
	// 索引必须真的建出来(否则会话查询会全表扫)。
	var n int
	if err := st.db.QueryRow(`SELECT count(*) FROM sqlite_master WHERE type='index' AND name='idx_space_msg_conv'`).Scan(&n); err != nil {
		t.Fatal(err)
	}
	if n != 1 {
		t.Fatal("idx_space_msg_conv not created")
	}
}

// 迁移失败必须回滚该迁移且不登记版本,已成功的迁移保持生效。
func TestSchemaMigrationFailureRollsBack(t *testing.T) {
	dir := t.TempDir()
	db := openRawSQLite(t, filepath.Join(dir, "migrate.db"))
	migrations := []schemaMigration{
		{version: 1, name: "create_t", apply: func(ex schemaExecer) error {
			_, err := ex.Exec(`CREATE TABLE t (a TEXT NOT NULL)`)
			return err
		}},
		{version: 2, name: "broken", apply: func(ex schemaExecer) error {
			_, err := ex.Exec(`CREATE TABLE t (a TEXT NOT NULL)`) // 重复建表 → 失败
			return err
		}},
	}
	if err := applySchemaMigrations(db, "test", "", migrations); err == nil {
		t.Fatal("expected migration failure")
	}
	if v, err := currentSchemaVersion(db); err != nil || v != 1 {
		t.Fatalf("schema version after failure = %d (err=%v), want 1", v, err)
	}
	var n int
	if err := db.QueryRow(`SELECT COUNT(*) FROM schema_migrations`).Scan(&n); err != nil {
		t.Fatal(err)
	}
	if n != 1 {
		t.Fatalf("schema_migrations rows = %d, want 1", n)
	}
}
