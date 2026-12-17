package main

// 服务端 2.0 门 1.3.1：CI 性能阈值断言。
//
// 复用 api_e2e_bench_test.go 的真实库 + 真实 httptest 路由（benchSeedLibrary /
// benchRoutes / benchGet / percentile），在 2 万文件档上对两个关键热接口取样
// （默认 50 样本，预热一次不计入），取 P95 与阈值比较；超阈值则测试失败并打印
// 实测值、阈值、样本数与口径来源。
//
// 触发方式：仅当环境变量 LINNAS_PERF_GATE=1 时运行（默认 `go test ./...`
// 直接 Skip，不造 2 万文件库，避免拖慢普通单测）。CI 的 perf-gate job 显式设置
// 该环境变量运行；本机验证命令：
//
//	$env:LINNAS_PERF_GATE=1
//	go test -run '^TestPerfThresholds$' -v -count=1 .
//
// 阈值集中声明在下方常量里，来源文档：
//   - docs/PROJECT_PERFORMANCE_2026-12-04.md §6 目标、§6.1 实达复核
//   - docs/SERVER_2_0_GATE.md §1.3、§3（门 3 不阻塞项）、§4（可判定线）
//   - docs/PERF_BASELINE_2026-12.md §2（2000 / 20000 档实测）

import (
	"fmt"
	"net/http"
	"os"
	"sort"
	"strings"
	"testing"
	"time"
)

const (
	// perfGateFiles 是门禁取样规模：2 万文件档（每目录 200 文件）。
	perfGateFiles = 20000
	// perfGateSamples 与 docs/PERF_BASELINE_2026-12.md 的 -benchtime=50x 口径一致。
	perfGateSamples = 50

	// perfSearchWideP95Target / perfSearchWideP95Gate 对应
	// BenchmarkAPISearch/files=20000/many（q=IMG_0，500 候选 / 回 100 条）。
	//
	// 判定线来源：PROJECT_PERFORMANCE_2026-12-04.md §6 目标「/api/search 宽查询
	// 2 万文件 P95 < 25ms」；§6.1 实测 25.468ms（较基线 34.9–37.1ms 降约 31%），
	// 超目标 0.468ms，已拍板「不为达标而重构，另案」；SERVER_2_0_GATE.md §3/§4
	// 也写明「25.468ms 按另案接受、不阻塞」。
	//
	// 因此门禁判定线（fail 线）取 30ms：高于已接受基线 25.468ms、留出 CI 机器与
	// 调度噪声余量，同时仍低于优化前的 34.9–37.1ms——一旦热路径优化被回退就会 fail。
	// 25ms 作为目标线只打印、不判 fail。
	perfSearchWideP95Target = 25 * time.Millisecond
	perfSearchWideP95Gate   = 30 * time.Millisecond

	// perfOverviewP95Gate 对应 BenchmarkAPIOverview/files=20000。
	//
	// 判定线来源：PROJECT_PERFORMANCE_2026-12-04.md §6 目标「/api/overview 不随
	// 文件数线性增长」；§6.1 实测 2 千→2 万 P95 0.568→0.944ms（1.66×，亚线性，
	// index_agg.go 脏标记缓存 + 覆盖索引）；缓存上线前第四轮实测 4.92ms。
	// 门禁取 3ms：约为已实测基线 0.944ms 的 3 倍，同时能挡住缓存失效回退到缓存前
	// 的 4.92ms（及更早的 9.05ms）。
	perfOverviewP95Gate = 3 * time.Millisecond
)

type perfGateCase struct {
	name    string
	path    string
	p95Gate time.Duration
	p95Goal time.Duration // 0 表示无单独目标线，只按 p95Gate 判定
	docNote string
}

// perfGateCheckP95 是纯判定函数：P95 严格大于阈值即返回带实测值 / 阈值 / 样本数的
// 错误；便于 TestPerfGateEvaluation 无基准地验证「超阈值必 fail」。
func perfGateCheckP95(name string, p50, p95, limit time.Duration, samples int) error {
	if p95 > limit {
		return fmt.Errorf("%s: P95 %s 超过阈值 %s（P50 %s，样本数 %d）",
			name, p95, limit, p50, samples)
	}
	return nil
}

// perfGateMeasure 对同一 URL 预热一次后采集 samples 个请求耗时，返回 P50/P95/响应字节。
// 口径与 benchPercentiles 一致（同一 http.Client、同一预热、同一 percentile 算法），
// 只是样本数由参数给定而不是 b.N。
func perfGateMeasure(tb testing.TB, url string, samples int) (p50, p95 time.Duration, respBytes int) {
	tb.Helper()
	client := &http.Client{
		Transport: &http.Transport{MaxIdleConnsPerHost: 8},
		Timeout:   60 * time.Second,
	}
	var err error
	respBytes, err = benchGet(client, url)
	if err != nil {
		tb.Fatalf("预热请求失败 %s: %v", url, err)
	}
	durations := make([]time.Duration, 0, samples)
	for i := 0; i < samples; i++ {
		start := time.Now()
		n, err := benchGet(client, url)
		if err != nil {
			tb.Fatalf("请求失败 %s: %v", url, err)
		}
		durations = append(durations, time.Since(start))
		if n > respBytes {
			respBytes = n
		}
	}
	sort.Slice(durations, func(i, j int) bool { return durations[i] < durations[j] })
	return percentile(durations, 0.50), percentile(durations, 0.95), respBytes
}

// TestPerfThresholds 是门 1.3.1 的 CI 阈值断言：2 万文件档跑 /api/search 宽查询
// 与 /api/overview，P95 超阈值即 fail。
//
// 默认跳过；仅 LINNAS_PERF_GATE=1 时运行（CI perf-gate job 显式开启）。
func TestPerfThresholds(t *testing.T) {
	if os.Getenv("LINNAS_PERF_GATE") != "1" {
		t.Skip("性能阈值门禁耗时（需造 2 万文件库），仅 CI perf-gate job 或 LINNAS_PERF_GATE=1 时运行")
	}

	cases := []perfGateCase{
		{
			name:    "/api/search 宽查询（q=IMG_0, many）",
			path:    "/api/search?q=IMG_0",
			p95Gate: perfSearchWideP95Gate,
			p95Goal: perfSearchWideP95Target,
			docNote: "PROJECT_PERFORMANCE_2026-12-04.md §6 目标 <25ms；§6.1 实测 25.468ms 按另案接受；SERVER_2_0_GATE.md §3/§4",
		},
		{
			name:    "/api/overview 首页总览",
			path:    "/api/overview",
			p95Gate: perfOverviewP95Gate,
			p95Goal: 0,
			docNote: "PROJECT_PERFORMANCE_2026-12-04.md §6 目标：不随文件数线性增长；§6.1 2 万档 P95 0.944ms（缓存前 4.92ms）",
		},
	}

	// 两个接口共用同一份 2 万文件库与同一个 server，避免重复造库。
	s := benchSeedLibrary(t, perfGateFiles)
	srv := benchRoutes(t, s)

	for _, c := range cases {
		p50, p95, respBytes := perfGateMeasure(t, srv.URL+c.path, perfGateSamples)
		err := perfGateCheckP95(fmt.Sprintf("%s files=%d", c.name, perfGateFiles), p50, p95, c.p95Gate, perfGateSamples)
		if err != nil {
			t.Errorf("%v；阈值来源：%s", err, c.docNote)
		}
		goalState := "无单独目标线"
		if c.p95Goal > 0 {
			if p95 <= c.p95Goal {
				goalState = fmt.Sprintf("达目标线 %v", c.p95Goal)
			} else {
				goalState = fmt.Sprintf("超目标线 %v（未列入 fail，按文档另案）", c.p95Goal)
			}
		}
		t.Logf("%s files=%d: P50=%v P95=%v（门禁阈值 %v，%s；响应 %dB，样本 %d；%s）",
			c.name, perfGateFiles, p50, p95, c.p95Gate, goalState, respBytes, perfGateSamples, c.docNote)
	}
}

// TestPerfGateEvaluation 无需跑基准即可验证门禁判定本身：超阈值必失败且错误信息
// 带实测值 / 阈值 / 样本数，恰好等于阈值不算超，低于阈值通过。
// 这样默认 `go test ./...` 也会覆盖「门禁可判失败」这一能力。
func TestPerfGateEvaluation(t *testing.T) {
	limit := 30 * time.Millisecond

	if err := perfGateCheckP95("case", 20*time.Millisecond, 30*time.Millisecond, limit, 50); err != nil {
		t.Fatalf("P95 恰好等于阈值不应失败: %v", err)
	}
	if err := perfGateCheckP95("case", 20*time.Millisecond, 29*time.Millisecond, limit, 50); err != nil {
		t.Fatalf("P95 低于阈值不应失败: %v", err)
	}
	err := perfGateCheckP95("case", 21*time.Millisecond, 31*time.Millisecond, limit, 50)
	if err == nil {
		t.Fatal("P95 31ms 超过阈值 30ms 必须失败")
	}
	for _, want := range []string{"31ms", "30ms", "50", "case"} {
		if !strings.Contains(err.Error(), want) {
			t.Errorf("失败信息缺少 %q：%s", want, err.Error())
		}
	}
}
