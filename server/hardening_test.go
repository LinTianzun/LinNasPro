package main

import (
	"os"
	"path/filepath"
	"testing"
	"time"
)

// 目录缓存主动失效:删除对应条目后立刻能看到磁盘上的新文件;
// 不传路径时清空全部,避免旧条目在 TTL 内继续命中。
func TestInvalidateDirCacheRemovesAndClearsAll(t *testing.T) {
	dirA := t.TempDir()
	dirB := t.TempDir()
	mustWrite(t, filepath.Join(dirA, "a.txt"), "aaa")
	mustWrite(t, filepath.Join(dirB, "x.txt"), "xxx")

	if ents, err := cachedDirEntries(dirA); err != nil || len(ents) != 1 {
		t.Fatalf("预热 dirA 失败: %v %d", err, len(ents))
	}
	if ents, err := cachedDirEntries(dirB); err != nil || len(ents) != 1 {
		t.Fatalf("预热 dirB 失败: %v %d", err, len(ents))
	}
	// 把过期时间推远,确保下面看到的是「被主动清掉」而不是自然过期。
	dirCacheMu.Lock()
	for _, d := range []string{dirA, dirB} {
		k := dirCacheKey(d)
		e := dirCache[k]
		e.expires = time.Now().Add(time.Hour).UnixNano()
		dirCache[k] = e
	}
	dirCacheMu.Unlock()

	mustWrite(t, filepath.Join(dirA, "b.txt"), "bbb")
	invalidateDirCache(dirA)
	ents, err := cachedDirEntries(dirA)
	if err != nil || len(ents) != 2 {
		t.Fatalf("失效后应立刻读到新文件: err=%v entries=%d", err, len(ents))
	}

	invalidateDirCache()
	if _, err := cachedDirEntries(dirB); err != nil {
		t.Fatalf("清空后重读 dirB 失败: %v", err)
	}
}

// 回收站 ID 必须唯一(同秒删除同名主干文件不再互相覆盖),
// 且路径穿越/绝对路径形式的 ID 一律拒绝。
func TestTrashIDsUniqueForSameStem(t *testing.T) {
	dir := t.TempDir()
	libDir := filepath.Join(dir, "lib")
	if err := os.MkdirAll(libDir, 0o755); err != nil {
		t.Fatal(err)
	}
	lib := &Library{ID: "lib1", Name: "lib", Path: libDir}
	s := &Server{cfg: &Config{DataDir: dir, Libraries: []Library{*lib}}}

	for _, n := range []string{"same.txt", "same.jpg", "same.mp3"} {
		p := filepath.Join(libDir, n)
		mustWrite(t, p, n)
		if _, err := s.moveToTrash(lib, p); err != nil {
			t.Fatalf("moveToTrash(%s): %v", n, err)
		}
	}
	items := s.listTrash("")
	if len(items) != 3 {
		t.Fatalf("listTrash 应返回 3 条, 得到 %d", len(items))
	}
	seen := map[string]bool{}
	for _, it := range items {
		if seen[it.ID] {
			t.Fatalf("回收站 ID 重复: %q", it.ID)
		}
		seen[it.ID] = true
		if !validTrashID(it.ID) {
			t.Fatalf("生成的回收站 ID 不合法: %q", it.ID)
		}
	}
	for _, bad := range []string{"", ".", "..", "../x", "a/b", `a\b`, "c:x", "x\x00y"} {
		if validTrashID(bad) {
			t.Fatalf("非法 ID %q 不应通过校验", bad)
		}
		if _, _, ok := s.findTrashItem(lib, bad); ok {
			t.Fatalf("非法 ID %q 不应被 findTrashItem 命中", bad)
		}
	}
}

// 分享设置策略必须是事务性的:任一字段校验失败时,前面字段不得生效;
// 修改分享码必须检查排在自身之后的其它分享。
func TestSharePolicyTransactionalAndCodeChecksAll(t *testing.T) {
	dir := t.TempDir()
	st := newShareStore(dir)
	if err := st.Add(Share{ID: "aaa111", VPath: "/lib1/a.mp4", Name: "a.mp4", AllowDownload: true}); err != nil {
		t.Fatalf("Add a: %v", err)
	}
	if err := st.Add(Share{ID: "bbb222", VPath: "/lib1/b.mp4", Name: "b.mp4", AllowDownload: true}); err != nil {
		t.Fatalf("Add b: %v", err)
	}
	if err := st.SetCode("bbb222", "taken-code"); err != nil {
		t.Fatalf("SetCode b: %v", err)
	}
	if err := st.SetCode("aaa111", "taken-code"); err == nil {
		t.Fatal("占用其它分享的 code 应被拒绝")
	}
	if got := st.get("aaa111"); got == nil || got.Code != "" {
		t.Fatalf("失败的 SetCode 不应修改自身 code: %+v", got)
	}

	hours := 6
	neg := int64(-1)
	if _, err := st.SetPolicy("aaa111", sharePolicyPatch{ExpiresHours: &hours, MaxDownloads: &neg}); err == nil {
		t.Fatal("负数下载上限应报错")
	}
	if got := st.get("aaa111"); got == nil || got.ExpiresAt != 0 {
		t.Fatalf("失败的 SetPolicy 不应留下已修改的有效期: %+v", got)
	}
}

// 收集箱上传名额原子占用:达到 MaxFiles 后不得再放行;
// Get 返回深拷贝,外部修改不影响存储内部状态。
func TestInboxReserveUploadAndClone(t *testing.T) {
	st := newInboxStore(t.TempDir())
	st.items = []Inbox{{
		ID:       "ib1",
		Name:     "box",
		MaxFiles: 1,
		History:  []inboxRecord{{ID: "h1", Name: "old.txt"}},
		Meta:     map[string]inboxFileMeta{"old.txt": {Uploader: "u1"}},
	}}
	if !st.ReserveUpload("ib1") {
		t.Fatal("第一个名额应预留成功")
	}
	if st.ReserveUpload("ib1") {
		t.Fatal("达到 MaxFiles 后不应再预留成功")
	}
	if st.ReserveUpload("missing") {
		t.Fatal("不存在的收集箱不应预留成功")
	}
	got := st.Get("ib1")
	if got == nil || got.Received != 1 {
		t.Fatalf("Received 应为 1, 得到 %+v", got)
	}
	got.History[0].Name = "hacked"
	delete(got.Meta, "old.txt")
	again := st.Get("ib1")
	if again.History[0].Name != "old.txt" {
		t.Fatal("Get 返回的 History 应被深拷贝")
	}
	if _, ok := again.Meta["old.txt"]; !ok {
		t.Fatal("Get 返回的 Meta 应被深拷贝")
	}
}
