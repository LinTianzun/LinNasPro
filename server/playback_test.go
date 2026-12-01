package main

import (
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"strings"
	"testing"
	"time"
)

func TestPlaybackStoreIsolationAndPersistence(t *testing.T) {
	dir := t.TempDir()
	st := newPlaybackStore(dir)
	st.set("id:u1", "/lib1/a.mp4", 42.5, 600)
	st.set("id:u2", "/lib1/a.mp4", 10, 600)

	if e, ok := st.get("id:u1", "/lib1/a.mp4"); !ok || e.Position != 42.5 {
		t.Fatalf("u1 progress = %+v, ok=%v", e, ok)
	}
	if e, ok := st.get("id:u2", "/lib1/a.mp4"); !ok || e.Position != 10 {
		t.Fatalf("u2 progress = %+v, ok=%v", e, ok)
	}
	if _, ok := st.get("guest", "/lib1/a.mp4"); ok {
		t.Fatal("guest must not see other users' progress")
	}

	// 重新打开：应从 playback.json 恢复（写盘按间隔合并，重新打开前显式 flush）。
	if err := st.flush(); err != nil {
		t.Fatalf("flush: %v", err)
	}
	st2 := newPlaybackStore(dir)
	if _, ok := st2.get("id:u1", "/lib1/a.mp4"); !ok {
		t.Fatal("progress was not persisted")
	}
	if e, ok := st2.get("id:u2", "/lib1/a.mp4"); !ok || e.Position != 10 {
		t.Fatalf("u2 progress not persisted: %+v ok=%v", e, ok)
	}
}

// TestPlaybackStoreThrottlesDiskWrites 验证高频进度上报只在内存实时更新，
// 磁盘写入按 saveInterval 合并，flush 能补齐最新进度。
func TestPlaybackStoreThrottlesDiskWrites(t *testing.T) {
	dir := t.TempDir()
	st := newPlaybackStore(dir)
	st.saveInterval = time.Hour // 保证本用例内不会因真实耗时跨过间隔

	st.set("guest", "/lib1/a.mp4", 10, 600) // 首次落盘:lastSave 为零值,立即写入
	if !playedPos(t, dir, "guest", "/lib1/a.mp4", 10) {
		t.Fatal("first progress should be persisted immediately")
	}

	// 模拟播放器高频上报:磁盘不应每次跟进,内存必须实时。
	for i := 1; i <= 5; i++ {
		st.set("guest", "/lib1/a.mp4", float64(10+i), 600)
	}
	if e, ok := st.get("guest", "/lib1/a.mp4"); !ok || e.Position != 15 {
		t.Fatalf("in-memory progress should be live, got %+v ok=%v", e, ok)
	}
	if playedPos(t, dir, "guest", "/lib1/a.mp4", 15) {
		t.Fatal("disk write should be coalesced, not follow every report")
	}

	if err := st.flush(); err != nil {
		t.Fatalf("flush: %v", err)
	}
	if !playedPos(t, dir, "guest", "/lib1/a.mp4", 15) {
		t.Fatal("flush should persist the latest progress")
	}
}

// TestPlaybackStoreRemovalPersistsImmediately 验证「不再续播」的删除立即落盘，
// 不会在重启后把已看完的进度再翻出来。
func TestPlaybackStoreRemovalPersistsImmediately(t *testing.T) {
	dir := t.TempDir()
	st := newPlaybackStore(dir)
	st.saveInterval = time.Hour

	st.set("guest", "/lib1/b.mp4", 30, 100) // 首次落盘包含该条
	st.set("guest", "/lib1/b.mp4", 99, 100) // 接近结尾 → 删除记录，应立即写盘

	st2 := newPlaybackStore(dir)
	if _, ok := st2.get("guest", "/lib1/b.mp4"); ok {
		t.Fatal("removed progress should not survive a restart")
	}
}

// playedPos 重新从磁盘加载 playback.json，判断某账号某路径的进度是否等于 want。
func playedPos(t *testing.T, dir, user, vpath string, want float64) bool {
	t.Helper()
	e, ok := newPlaybackStore(dir).get(user, vpath)
	return ok && e.Position == want
}

// BenchmarkPlaybackMarshalCost 拆分「全量落盘」里序列化部分的占比，
// 判断换成紧凑编码（json.Marshal）能省多少：
// go test -bench 'PlaybackMarshalCost' -benchmem -run '^$' .
func BenchmarkPlaybackMarshalCost(b *testing.B) {
	doc := playbackDoc{Users: map[string][]playbackEntry{}}
	for u := 0; u < 2; u++ {
		list := make([]playbackEntry, 0, 40)
		for i := 0; i < 40; i++ {
			list = append(list, playbackEntry{
				VPath:    fmt.Sprintf("/lib1/dir%d/file-%04d.mp4", i%50, i),
				Position: float64(i % 600),
				Duration: 600,
				Updated:  int64(1700000000 + i),
			})
		}
		doc.Users[fmt.Sprintf("id:u%d", u)] = list
	}
	b.Run("indent", func(b *testing.B) {
		b.ReportAllocs()
		for i := 0; i < b.N; i++ {
			if _, err := json.MarshalIndent(doc, "", "  "); err != nil {
				b.Fatal(err)
			}
		}
	})
	b.Run("compact", func(b *testing.B) {
		b.ReportAllocs()
		for i := 0; i < b.N; i++ {
			if _, err := json.Marshal(doc); err != nil {
				b.Fatal(err)
			}
		}
	})
}

// BenchmarkPlaybackSaveCost 量化「一次全量落盘」的成本——优化前每收到一条进度上报
// 都要付这份成本（全量序列化所有账号的全部进度 + 写临时文件 + 原子替换）。
// 用于评估节流收益：go test -bench PlaybackSaveCost -benchmem -run '^$' .
func BenchmarkPlaybackSaveCost(b *testing.B) {
	for _, tc := range []struct {
		name  string
		users int
		each  int
	}{
		{"typical_2users_40", 2, 40},   // 常见小规模部署
		{"max_4users_1000", 4, 1000},   // playbackMaxPerUser 压满
	} {
		b.Run(tc.name, func(b *testing.B) {
			st := newPlaybackStore(b.TempDir())
			st.users = map[string][]playbackEntry{}
			for u := 0; u < tc.users; u++ {
				list := make([]playbackEntry, 0, tc.each)
				for i := 0; i < tc.each; i++ {
					list = append(list, playbackEntry{
						VPath:    fmt.Sprintf("/lib1/dir%d/file-%04d.mp4", i%50, i),
						Position: float64(i % 600),
						Duration: 600,
						Updated:  int64(1700000000 + i),
					})
				}
				st.users[fmt.Sprintf("id:u%d", u)] = list
			}
			b.ReportAllocs()
			b.ResetTimer()
			for i := 0; i < b.N; i++ {
				st.mu.Lock()
				if err := st.saveLocked(true); err != nil {
					b.Fatalf("saveLocked: %v", err)
				}
				st.mu.Unlock()
			}
		})
	}
}

func TestPlaybackStoreDropsUnneededProgress(t *testing.T) {
	st := newPlaybackStore(t.TempDir())
	st.set("guest", "/lib1/x", 1.0, 100)
	if _, ok := st.get("guest", "/lib1/x"); ok {
		t.Fatal("progress below minimum should be removed")
	}
	st.set("guest", "/lib1/x", 99, 100)
	if _, ok := st.get("guest", "/lib1/x"); ok {
		t.Fatal("progress near the end should be removed")
	}
	st.set("guest", "/lib1/x", 30, 100)
	if e, ok := st.get("guest", "/lib1/x"); !ok || e.Position != 30 {
		t.Fatalf("progress should be kept, got %+v ok=%v", e, ok)
	}
}

func TestValidPlaybackPath(t *testing.T) {
	for _, p := range []string{"/lib1/a.mp4", "/lib2/dir/b.mkv"} {
		if !validPlaybackPath(p) {
			t.Fatalf("%q should be valid", p)
		}
	}
	if validPlaybackPath("") {
		t.Fatal("empty path should be invalid")
	}
	if validPlaybackPath("lib1/a.mp4") {
		t.Fatal("relative path should be invalid")
	}
	if validPlaybackPath("/lib1/../etc/passwd") {
		t.Fatal("traversal path should be invalid")
	}
	if validPlaybackPath("/" + strings.Repeat("a", playbackMaxVPath)) {
		t.Fatal("overlong path should be invalid")
	}
}

func TestPlaybackHandlers(t *testing.T) {
	s := &Server{playback: newPlaybackStore(t.TempDir())}
	sess := &Session{UserID: "u1", Username: "alice"}

	body := strings.NewReader(`{"vpath":"/lib1/a.mp4","position":42,"duration":600}`)
	req := httptest.NewRequest(http.MethodPost, "/api/playback", body)
	req = req.WithContext(withUser(req.Context(), sess))
	rec := httptest.NewRecorder()
	s.handlePlaybackSet(rec, req)
	if rec.Code != http.StatusOK {
		t.Fatalf("set status=%d body=%s", rec.Code, rec.Body.String())
	}

	getReq := httptest.NewRequest(http.MethodGet, "/api/playback?vpath=/lib1/a.mp4", nil)
	getReq = getReq.WithContext(withUser(getReq.Context(), sess))
	getRec := httptest.NewRecorder()
	s.handlePlaybackGet(getRec, getReq)
	if getRec.Code != http.StatusOK || !strings.Contains(getRec.Body.String(), `"found":true`) {
		t.Fatalf("get status=%d body=%s", getRec.Code, getRec.Body.String())
	}

	// 另一个账号看不到 u1 的进度。
	other := &Session{UserID: "u2", Username: "bob"}
	otherReq := httptest.NewRequest(http.MethodGet, "/api/playback?vpath=/lib1/a.mp4", nil)
	otherReq = otherReq.WithContext(withUser(otherReq.Context(), other))
	otherRec := httptest.NewRecorder()
	s.handlePlaybackGet(otherRec, otherReq)
	if !strings.Contains(otherRec.Body.String(), `"found":false`) {
		t.Fatalf("other user should not see progress: %s", otherRec.Body.String())
	}
}
