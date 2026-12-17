package main

// 第四轮优化的端到端基准:真实存储库 + 真实扫描器建索引 + 真实 HTTP 往返,
// 覆盖 /api/list、/api/media、/api/search、/api/overview 四个首页/列表热接口。
//
// 与 *_bench_test.go 里那些「直调函数」的微基准不同,这里的数字包含:
// 路由分发、handler 内部逻辑、SQLite 查询、结果路径校验、JSON 序列化与 gzip、
// 以及 loopback HTTP 的传输与解析。鉴权中间件被跳过(直接用 withUser 注入会话),
// 因为它的成本与数据规模无关。
//
// 只在显式 `go test -bench` 时运行,不参与 `go test ./...`。
// 2 万档 P95 阈值门禁见 server/perf_gate_test.go(TestPerfThresholds,
// 仅 LINNAS_PERF_GATE=1 时运行,CI 的 perf-gate job 显式触发)。
// 用法:
//
//	go test -run '^$' -bench 'Benchmark(API|Reconcile)' -benchtime=50x .
//	LINNAS_BENCH_BIG=1  ...  追加 10 万文件档
//	LINNAS_BENCH_HUGE=1 ...  追加 24.5 万文件档(硬链接造数据,需在目标机跑)
//
// 口径:每档 50 次样本,取 P50/P95;见 docs/PERF_BASELINE_2026-12.md。

import (
	"fmt"
	"io"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"sort"
	"testing"
	"time"
)

// e2eScales 是本轮实测的库规模(文件数)。
// LINNAS_BENCH_BIG=1 追加十万级规模,LINNAS_BENCH_HUGE=1 追加 24.5 万文件档;
// 两档都默认不跑(造数据慢,24.5 万档需目标机)。
func e2eScales() []int {
	scales := []int{2000, 20000}
	if os.Getenv("LINNAS_BENCH_BIG") == "1" {
		scales = append(scales, 100000)
	}
	if os.Getenv("LINNAS_BENCH_HUGE") == "1" {
		scales = append(scales, 245000)
	}
	return scales
}

// benchSeedBody 是种子文件内容:1 字节即可,基准关心的是条目数而非体积。
const benchSeedBody = "x"

// benchWriteSeedFile 写一个基准用文件。
// 大库(>=10 万)用硬链接指向同一个 1 字节种子文件,避免 24.5 万份独立文件分配;
// Windows NTFS 与 POSIX 均支持硬链接,不支持的文件系统(如 FAT32)退回普通写入,
// 保证基准在不同环境下都能跑通。种子文件放在库目录之外(同一卷),不被 scanLib 扫到。
func benchWriteSeedFile(b testing.TB, seedPath, dst string, hardlink bool) {
	b.Helper()
	if hardlink {
		if err := os.Link(seedPath, dst); err == nil {
			return
		}
	}
	if err := os.WriteFile(dst, []byte(benchSeedBody), 0o644); err != nil {
		b.Fatal(err)
	}
}

// benchSeedLibrary 造一个真实存储库(每目录 200 个文件,接近相册结构),
// 并用生产同款扫描器 scanLib 建索引。
// 接受 testing.TB,让基准(*testing.B)与阈值门禁测试(*testing.T)共用同一套造库逻辑。
func benchSeedLibrary(b testing.TB, n int) *Server {
	b.Helper()
	root := b.TempDir()
	libDir := filepath.Join(root, "lib")
	dataDir := filepath.Join(root, "linnas-data")
	if err := os.MkdirAll(dataDir, 0o755); err != nil {
		b.Fatal(err)
	}
	useHardlink := n >= 100000
	seedPath := filepath.Join(root, ".bench-seed")
	if useHardlink {
		if err := os.WriteFile(seedPath, []byte(benchSeedBody), 0o644); err != nil {
			b.Fatal(err)
		}
	}
	const perDir = 200
	dirCount := (n + perDir - 1) / perDir
	for d := 0; d < dirCount; d++ {
		dir := filepath.Join(libDir, fmt.Sprintf("dir%03d", d))
		if err := os.MkdirAll(dir, 0o755); err != nil {
			b.Fatal(err)
		}
		from := d * perDir
		to := from + perDir
		if to > n {
			to = n
		}
		for i := from; i < to; i++ {
			// 混合图片 / 视频 / 文本,让媒体库与搜索都有真实分布。
			name := fmt.Sprintf("IMG_%06d.jpg", i)
			switch {
			case i%7 == 0:
				name = fmt.Sprintf("VID_%06d.mp4", i)
			case i%31 == 0:
				name = fmt.Sprintf("holiday_%06d_note.txt", i)
			}
			benchWriteSeedFile(b, seedPath, filepath.Join(dir, name), useHardlink)
		}
	}

	cfg := &Config{
		DataDir:   dataDir,
		Libraries: []Library{{ID: "lib1", Name: "lib", Path: libDir, Enabled: true}},
	}
	ix, err := OpenIndex(dataDir)
	if err != nil {
		b.Fatal(err)
	}
	b.Cleanup(func() { _ = ix.Close() })
	if err := ix.scanLib(cfg, cfg.Libraries[0], vaultDirForConfig(cfg)); err != nil {
		b.Fatal(err)
	}
	s := NewServer(cfg)
	s.index = ix
	return s
}

// benchRoutes 起一个真实的 httptest 服务端,把四个热接口按生产路由暴露出来。
// 鉴权中间件用 withUser 注入会话代替(成本与数据规模无关,不影响可比性)。
// 接受 testing.TB,供基准与阈值门禁测试共用。
func benchRoutes(b testing.TB, s *Server) *httptest.Server {
	b.Helper()
	sess := &Session{UserID: "bench", Username: "bench", Role: "admin"}
	wrap := func(h http.HandlerFunc) http.HandlerFunc {
		return func(w http.ResponseWriter, r *http.Request) {
			h(w, r.WithContext(withUser(r.Context(), sess)))
		}
	}
	mux := http.NewServeMux()
	mux.HandleFunc("/api/list", wrap(s.handleList))
	mux.HandleFunc("/api/media", wrap(s.handleMedia))
	mux.HandleFunc("/api/search", wrap(s.handleSearch))
	mux.HandleFunc("/api/overview", wrap(s.handleOverview))
	srv := httptest.NewServer(mux)
	b.Cleanup(srv.Close)
	return srv
}

// benchGet 发一次请求并读干响应体,返回响应字节数。
func benchGet(client *http.Client, url string) (int, error) {
	resp, err := client.Get(url)
	if err != nil {
		return 0, err
	}
	n, err := io.Copy(io.Discard, resp.Body)
	_ = resp.Body.Close()
	return int(n), err
}

// percentile 返回已排序样本的 p 分位值(p 取 0..1)。
func percentile(sorted []time.Duration, p float64) time.Duration {
	if len(sorted) == 0 {
		return 0
	}
	idx := int(p * float64(len(sorted)-1))
	if idx < 0 {
		idx = 0
	}
	if idx >= len(sorted) {
		idx = len(sorted) - 1
	}
	return sorted[idx]
}

// benchReportDurations 上报一组耗时的 P50/P95(µs)。
// 样本少于 10 个时不上报分位数,避免把单次抖动当成稳态读数。
func benchReportDurations(b *testing.B, samples []time.Duration) {
	b.Helper()
	if len(samples) < 10 {
		return
	}
	sort.Slice(samples, func(i, j int) bool { return samples[i] < samples[j] })
	b.ReportMetric(float64(percentile(samples, 0.50).Microseconds()), "p50µs")
	b.ReportMetric(float64(percentile(samples, 0.95).Microseconds()), "p95µs")
}

// benchPercentiles 对同一 URL 重复请求并上报 p50/p95 与响应体积。
func benchPercentiles(b *testing.B, url string) {
	b.Helper()
	client := &http.Client{
		Transport: &http.Transport{MaxIdleConnsPerHost: 8},
		Timeout:   60 * time.Second,
	}
	// 预热:建立连接、让 handler 侧的缓存(库根 realpath)与 SQLite page cache 就位。
	// 预热不计入统计,但会让「稳态」数字比「冷启动首次请求」乐观——这是有意为之,
	// 因为界面上的持续交互本来就处于稳态。
	respBytes, err := benchGet(client, url)
	if err != nil {
		b.Fatal(err)
	}

	samples := make([]time.Duration, 0, b.N)
	b.ResetTimer()
	for i := 0; i < b.N; i++ {
		start := time.Now()
		n, err := benchGet(client, url)
		if err != nil {
			b.Fatal(err)
		}
		samples = append(samples, time.Since(start))
		if n > respBytes {
			respBytes = n
		}
	}
	b.StopTimer()

	b.ReportMetric(float64(respBytes), "resp-B")
	benchReportDurations(b, samples)
}

// BenchmarkAPIListDir 目录列表(200 个条目/目录)。
func BenchmarkAPIListDir(b *testing.B) {
	for _, n := range e2eScales() {
		b.Run(fmt.Sprintf("files=%d", n), func(b *testing.B) {
			s := benchSeedLibrary(b, n)
			srv := benchRoutes(b, s)
			benchPercentiles(b, srv.URL+"/api/list?vpath=/lib1/dir000")
		})
	}
}

// BenchmarkAPIMedia 媒体库首屏(图片、按名称升序,limit=100)。
func BenchmarkAPIMedia(b *testing.B) {
	for _, n := range e2eScales() {
		b.Run(fmt.Sprintf("files=%d", n), func(b *testing.B) {
			s := benchSeedLibrary(b, n)
			srv := benchRoutes(b, s)
			benchPercentiles(b, srv.URL+"/api/media?type=image&sort=name&order=asc&limit=100")
		})
	}
}

// BenchmarkAPIMediaDeepScroll 媒体库深翻页(offset 取库规模的 1/4,模拟「加载更多」到中段)。
func BenchmarkAPIMediaDeepScroll(b *testing.B) {
	for _, n := range e2eScales() {
		b.Run(fmt.Sprintf("files=%d", n), func(b *testing.B) {
			s := benchSeedLibrary(b, n)
			srv := benchRoutes(b, s)
			offset := n / 4
			benchPercentiles(b, fmt.Sprintf("%s/api/media?type=image&sort=name&order=asc&limit=100&offset=%d", srv.URL, offset))
		})
	}
}

// BenchmarkAPISearch 文件名搜索(few hits / many hits 两种选择度)。
func BenchmarkAPISearch(b *testing.B) {
	queries := []struct {
		name string
		q    string
	}{
		{name: "few", q: "holiday_000062"}, // 唯一命中
		{name: "many", q: "IMG_0"},         // 大量命中
	}
	for _, n := range e2eScales() {
		s := benchSeedLibrary(b, n)
		srv := benchRoutes(b, s)
		for _, c := range queries {
			b.Run(fmt.Sprintf("files=%d/%s", n, c.name), func(b *testing.B) {
				benchPercentiles(b, srv.URL+"/api/search?q="+c.q)
			})
		}
	}
}

// BenchmarkAPIOverview 首页仪表盘总览。
func BenchmarkAPIOverview(b *testing.B) {
	for _, n := range e2eScales() {
		b.Run(fmt.Sprintf("files=%d", n), func(b *testing.B) {
			s := benchSeedLibrary(b, n)
			srv := benchRoutes(b, s)
			benchPercentiles(b, srv.URL+"/api/overview")
		})
	}
}

// BenchmarkReconcile 全量对账耗时(索引已与磁盘一致时的稳态成本)。
// 不复用 reconcile_test.go 的 writeTestFile/seedIndexFile 夹具:那些是最小单文件 fixture,
// 而这里要的是「真实库 + 已建好索引 + Config/Server」才能跑 ReconcileAll,复用改造成本高于
// 另起一份;TestReconcile* 的行为保持不变。
// 复用 benchSeedLibrary 造库并建好索引;预热一次让 SQLite page cache 与目录项缓存就位,
// 之后每次迭代跑 ReconcileAll(WalkDir + 逐文件元数据 + 与 DB 差异比对,单事务提交)。
// 口径与 API 基准一致:50 次样本取 P50/P95,见 docs/PERF_BASELINE_2026-12.md。
func BenchmarkReconcile(b *testing.B) {
	for _, n := range e2eScales() {
		b.Run(fmt.Sprintf("files=%d", n), func(b *testing.B) {
			s := benchSeedLibrary(b, n)
			cfg := s.cfg
			s.index.ReconcileAll(cfg) // 预热,不计入统计

			samples := make([]time.Duration, 0, b.N)
			b.ResetTimer()
			for i := 0; i < b.N; i++ {
				start := time.Now()
				s.index.ReconcileAll(cfg)
				samples = append(samples, time.Since(start))
			}
			b.StopTimer()
			benchReportDurations(b, samples)
		})
	}
}
