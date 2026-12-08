package main

import (
	"path/filepath"
	"strings"
	"testing"
	"time"
)

// rootReal 缓存:同一库根只解析一次,后续请求直接命中内存。
func TestCachedFinalRootCachesResult(t *testing.T) {
	root := t.TempDir()
	first, err := cachedFinalRoot(root)
	if err != nil {
		t.Fatalf("首次解析失败: %v", err)
	}
	if first != root {
		t.Fatalf("解析结果 %q != %q", first, root)
	}
	rootRealMu.Lock()
	cached, ok := rootRealCache[strings.ToLower(filepath.Clean(root))]
	rootRealMu.Unlock()
	if !ok || cached != root {
		t.Fatalf("根未进缓存: ok=%v cached=%q", ok, cached)
	}
	// 不存在的根:两次都报错,且不缓存
	bad := filepath.Join(root, "no-such-dir")
	if _, err := cachedFinalRoot(bad); err == nil {
		t.Fatal("不存在的根应报错")
	}
	rootRealMu.Lock()
	_, badCached := rootRealCache[strings.ToLower(filepath.Clean(bad))]
	rootRealMu.Unlock()
	if badCached {
		t.Fatal("失败结果不应缓存")
	}
}

// dirEntries TTL 缓存:TTL 内重复请求不重读盘;过期后重读反映新文件。
func TestDirCacheServesWithinTTL(t *testing.T) {
	dir := t.TempDir()
	mustWrite(t, filepath.Join(dir, "a.txt"), "aaa")
	entries, err := cachedDirEntries(dir)
	if err != nil || len(entries) != 1 {
		t.Fatalf("首次读取: entries=%d err=%v", len(entries), err)
	}
	// 写入新文件,但把缓存条目的过期时间推到未来 —— 应命中缓存
	mustWrite(t, filepath.Join(dir, "b.txt"), "bbb")
	key := strings.ToLower(filepath.Clean(dir))
	dirCacheMu.Lock()
	e := dirCache[key]
	e.expires = time.Now().Add(time.Hour).UnixNano()
	dirCache[key] = e
	dirCacheMu.Unlock()
	cached, err := cachedDirEntries(dir)
	if err != nil || len(cached) != 1 {
		t.Fatalf("TTL 内应命中缓存: entries=%d err=%v", len(cached), err)
	}
	// 过期后重读:应看到新文件
	dirCacheMu.Lock()
	e2 := dirCache[key]
	e2.expires = time.Now().Add(-time.Second).UnixNano()
	dirCache[key] = e2
	dirCacheMu.Unlock()
	fresh, err := cachedDirEntries(dir)
	if err != nil || len(fresh) != 2 {
		t.Fatalf("过期后应重读: entries=%d err=%v", len(fresh), err)
	}
}

// 缓存容量护栏:超过上限时丢掉最早的一半。
func TestPruneDirCacheDropsOldest(t *testing.T) {
	dirCacheMu.Lock()
	defer dirCacheMu.Unlock()
	dirCache = map[string]dirCacheEntry{}
	now := time.Now()
	for i := 0; i < dirCacheMax+10; i++ {
		dirCache[fmtKey(i)] = dirCacheEntry{expires: now.Add(time.Duration(i) * time.Second).UnixNano()}
	}
	pruneDirCacheLocked(now.UnixNano())
	if len(dirCache) > dirCacheMax {
		t.Fatalf("清理后仍超上限: %d", len(dirCache))
	}
}

func fmtKey(i int) string { return "dir-" + string(rune('a'+i%26)) + string(rune('a'+i/26%26)) }
