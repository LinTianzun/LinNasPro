package main

import (
	"encoding/json"
	"os"
	"path/filepath"
	"testing"
	"time"
)

// readShareFromDisk 直接读 shares.json 里的某条分享;文件不存在或没这条返回 nil。
// 用来区分「内存已更新」和「真的落盘了」——本组用例的核心就是这两者的差异。
func readShareFromDisk(t *testing.T, dir, id string) *Share {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join(dir, "shares.json"))
	if err != nil {
		return nil
	}
	var doc sharesDoc
	if json.Unmarshal(raw, &doc) != nil {
		t.Fatalf("解析 shares.json 失败: %s", raw)
	}
	for i := range doc.Shares {
		if doc.Shares[i].ID == id {
			return &doc.Shares[i]
		}
	}
	return nil
}

// flushProbeStore 造一个「写盘必然失败」的 store:把 path 指向一个目录,
// os.WriteFile 就会报错。于是 flushLocked 是否真的发起了写盘,可以直接从
// 返回值看出来 —— nil 表示按窗口跳过了,非 nil 表示确实尝试过写。
func flushProbeStore(t *testing.T) *shareStore {
	t.Helper()
	return &shareStore{path: t.TempDir()}
}

// TestShareStoreFlushThrottle 直接压 flushLocked 的三个分支:
// 不 dirty 不写、窗口内跳过、窗口外 / force 才写,以及写失败保留 dirty。
func TestShareStoreFlushThrottle(t *testing.T) {
	// 不 dirty:即使 force 也不应发起写盘(否则每次访问都白做一次 IO)。
	st := flushProbeStore(t)
	if err := st.flushLocked(true); err != nil {
		t.Errorf("未 dirty 时不应发起写盘,却发起了: %v", err)
	}

	// dirty + 窗口内:跳过写盘,且必须保留 dirty,否则变更就丢了。
	st.dirty = true
	st.lastSave = time.Now()
	if err := st.flushLocked(false); err != nil {
		t.Errorf("窗口内应跳过写盘,却发起了写: %v", err)
	}
	if !st.dirty {
		t.Error("跳过写盘后 dirty 必须保留,否则该次变更永久丢失")
	}

	// dirty + 窗口外:真的发起写盘(写失败 → 非 nil)。
	st.lastSave = time.Now().Add(-shareSaveInterval - time.Second)
	if err := st.flushLocked(false); err == nil {
		t.Error("窗口外应发起写盘")
	}
	if !st.dirty {
		t.Error("写失败后 dirty 必须保留,以便下次重试")
	}

	// dirty + force:无视窗口立即写(管理员操作 / 退出落盘走这条)。
	st.lastSave = time.Now()
	if err := st.flushLocked(true); err == nil {
		t.Error("force=true 应无视窗口立即写盘")
	}
}

// TestShareStoreThrottledVisitPersistsOnClose 验证访问统计的合并落盘:
// 窗口内多次 RecordVisit 只改内存不写盘,Close 时兜底一次性落盘。
func TestShareStoreThrottledVisitPersistsOnClose(t *testing.T) {
	dir := t.TempDir()
	st := newShareStore(dir)
	if err := st.Add(Share{ID: "s1", VPath: "/lib1/a.txt", Name: "a.txt", AllowDownload: true}); err != nil {
		t.Fatalf("添加分享失败: %v", err)
	}
	// Add 是管理员操作,立即落盘。
	if sh := readShareFromDisk(t, dir, "s1"); sh == nil {
		t.Fatal("Add 后磁盘上应能读到分享")
	}

	// 把上次落盘时间拉近,保证接下来的访问统计一定落在合并窗口内。
	st.mu.Lock()
	st.lastSave = time.Now()
	st.mu.Unlock()

	const visits = 5
	for i := 0; i < visits; i++ {
		st.RecordVisit("s1", "10.0.0.1")
	}

	// 内存里立即生效(配额 / 统计判定都读内存)。
	st.mu.Lock()
	got := st.raw("s1")
	var inMem int64
	if got != nil {
		inMem = got.Visits
	}
	st.mu.Unlock()
	if inMem != visits {
		t.Errorf("内存中 Visits = %d,期望 %d", inMem, visits)
	}

	// 但窗口内的变更还没落盘 —— 这正是省掉的那几次 shares.json 重写。
	if sh := readShareFromDisk(t, dir, "s1"); sh != nil && sh.Visits != 0 {
		t.Errorf("窗口内不应落盘,磁盘上 Visits = %d,期望 0", sh.Visits)
	}

	// 退出前 Close 兜底强制落盘。
	if err := st.Close(); err != nil {
		t.Fatalf("Close 失败: %v", err)
	}
	if sh := readShareFromDisk(t, dir, "s1"); sh == nil || sh.Visits != visits {
		t.Errorf("Close 后磁盘上 Visits = %v,期望 %d", sh, visits)
	}
}

// TestShareStoreOneTimeDisablePersistsImmediately 是本组里最关键的安全断言:
// 单次链接用尽会让链接失效,这是安全相关的状态跃迁,必须立即持久化 ——
// 不能因为「在合并窗口内」就被推迟,否则进程崩溃后已失效的链接会复活。
func TestShareStoreOneTimeDisablePersistsImmediately(t *testing.T) {
	dir := t.TempDir()
	st := newShareStore(dir)
	sh := Share{ID: "s1", VPath: "/lib1/a.txt", Name: "a.txt", AllowDownload: true, OneTime: true}
	if err := st.Add(sh); err != nil {
		t.Fatalf("添加分享失败: %v", err)
	}

	// 把上次落盘时间拉近:若没有 force,接下来的写盘会被窗口挡掉。
	st.mu.Lock()
	st.lastSave = time.Now()
	st.mu.Unlock()

	if ok, _ := st.ConsumeDownload("s1"); !ok {
		t.Fatal("单次链接第一次下载应成功")
	}

	onDisk := readShareFromDisk(t, dir, "s1")
	if onDisk == nil {
		t.Fatal("磁盘上应能读到分享")
	}
	if !onDisk.Disabled {
		t.Error("单次链接用尽后应立即落盘 Disabled,不能等合并窗口")
	}
	if onDisk.Downloads != 1 {
		t.Errorf("磁盘上 Downloads = %d,期望 1", onDisk.Downloads)
	}
}

// TestShareStorePlainCountIsThrottled 与上一条对照:没到失效跃迁时,
// 单纯的计数累加确实被合并窗口挡掉(否则这项优化等于没做)。
func TestShareStorePlainCountIsThrottled(t *testing.T) {
	dir := t.TempDir()
	st := newShareStore(dir)
	sh := Share{ID: "s1", VPath: "/lib1/a.txt", Name: "a.txt", AllowDownload: true, MaxDownloads: 100}
	if err := st.Add(sh); err != nil {
		t.Fatalf("添加分享失败: %v", err)
	}

	st.mu.Lock()
	st.lastSave = time.Now()
	st.mu.Unlock()

	if ok, rem := st.ConsumeDownload("s1"); !ok || rem != 99 {
		t.Fatalf("下载应成功且剩余 99; ok=%v rem=%d", ok, rem)
	}

	// 内存已累加……
	st.mu.Lock()
	got := st.raw("s1")
	var inMem int64
	if got != nil {
		inMem = got.Downloads
	}
	st.mu.Unlock()
	if inMem != 1 {
		t.Errorf("内存中 Downloads = %d,期望 1", inMem)
	}

	// ……但这次计数没有立即落盘。
	if onDisk := readShareFromDisk(t, dir, "s1"); onDisk != nil && onDisk.Downloads != 0 {
		t.Errorf("窗口内计数不应落盘,磁盘上 Downloads = %d,期望 0", onDisk.Downloads)
	}
}
