package main

import (
	"encoding/json"
	"fmt"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"testing"
	"time"
)

// P0-2 / N-S-2 回归:并发写 config 的 handler(handleSettingsUpdate / handleLibUpdate /
// handleVaultSetup / handleWolAdd / handleMediaHide)与裸 SaveConfig 并发跑时,
// 必须 ①-race 无数据竞争 ②config.json 永远是完整 JSON(半写即失败)。
// 注:本文件用例在 -race 下才有完全意义;非 race 模式仍验证「不出现半写配置」。

// raceTestServer 构建一个带一个可用库的 Server,并返回它与其数据目录。
func raceTestServer(t *testing.T) (*Server, string) {
	t.Helper()
	dataDir := t.TempDir()
	libDir := t.TempDir()
	cfg := &Config{
		DataDir:   dataDir,
		Libraries: []Library{{ID: "lib1", Name: "测试库", Path: libDir, Enabled: true}},
	}
	s := NewServer(cfg)
	// audit 的异步写入器持有常开文件句柄,不关掉的话 t.TempDir 的清理
	// 在 Windows 上会报 unlinkat ... being used by another process。
	// t.Cleanup 是 LIFO:这里注册的清理先于 t.TempDir 的清理执行。
	t.Cleanup(func() { _ = s.audit.Close() })
	return s, dataDir
}

// racePostJSON 向 handler 发一个 JSON 请求并返回记录器(由调用方断言状态码)。
func racePostJSON(s *Server, method, path, body string) *httptest.ResponseRecorder {
	rec := httptest.NewRecorder()
	req := httptest.NewRequest(method, path, strings.NewReader(body))
	s.Handler().ServeHTTP(rec, req)
	return rec
}

// readConfigRaw 从磁盘读 config.json,解析失败(半写)直接 Fatal。
func readConfigRaw(t *testing.T, dataDir string) *Config {
	t.Helper()
	raw, err := os.ReadFile(filepath.Join(dataDir, "config.json"))
	if err != nil {
		t.Fatalf("读 config.json 失败: %v", err)
	}
	cfg := &Config{}
	if err := json.Unmarshal(raw, cfg); err != nil {
		t.Fatalf("config.json 不是完整 JSON(半写?): %v\n内容片段: %.200s", err, string(raw))
	}
	return cfg
}

// TestConcurrentConfigWritersRace P0-2:五类写 handler 并发 + 直接 SaveConfig,
// 任何时刻磁盘上的 config.json 都必须是完整 JSON;同时给 -race 提供写-写竞争面。
func TestConcurrentConfigWritersRace(t *testing.T) {
	s, dataDir := raceTestServer(t)

	const rounds = 12
	var wg sync.WaitGroup
	errCh := make(chan error, rounds*6)

	// ① settings:改 ServerName + Port(合法端口,避免 restartRequired 的路径分歧)。
	for i := 0; i < rounds; i++ {
		wg.Add(1)
		go func(i int) {
			defer wg.Done()
			body := fmt.Sprintf(`{"serverName":"并发设置 %d"}`, i)
			rec := httptest.NewRecorder()
			req := httptest.NewRequest("POST", "/api/settings", strings.NewReader(body))
			s.Handler().ServeHTTP(rec, req)
			if rec.Code != 200 {
				errCh <- fmt.Errorf("settings = %d body=%s", rec.Code, rec.Body.String())
			}
		}(i)
	}
	// ② lib update:改库名。
	for i := 0; i < rounds; i++ {
		wg.Add(1)
		go func(i int) {
			defer wg.Done()
			body := fmt.Sprintf(`{"id":"lib1","name":"库 %d","readOnly":false}`, i)
			rec := httptest.NewRecorder()
			req := httptest.NewRequest("POST", "/api/libs/update", strings.NewReader(body))
			s.Handler().ServeHTTP(rec, req)
			if rec.Code != 200 {
				errCh <- fmt.Errorf("libs/update = %d body=%s", rec.Code, rec.Body.String())
			}
		}(i)
	}
	// ③ WoL 增删。
	for i := 0; i < rounds; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			rec := httptest.NewRecorder()
			req := httptest.NewRequest("POST", "/api/wol", strings.NewReader(`{"name":"nas","mac":"AA-BB-CC-DD-EE-FF"}`))
			s.Handler().ServeHTTP(rec, req)
			if rec.Code != 200 {
				errCh <- fmt.Errorf("wol add = %d body=%s", rec.Code, rec.Body.String())
			}
		}()
		wg.Add(1)
		go func() {
			defer wg.Done()
			rec := httptest.NewRecorder()
			req := httptest.NewRequest("DELETE", "/api/wol?id=deadbeef", nil)
			s.Handler().ServeHTTP(rec, req)
			if rec.Code != 200 && rec.Code != 404 {
				errCh <- fmt.Errorf("wol delete = %d body=%s", rec.Code, rec.Body.String())
			}
		}()
	}
	// ④ vault setup:首次创建(409 之后由分支容错;这里 200 与 409 都算合法结局)。
	wg.Add(1)
	go func() {
		defer wg.Done()
		for i := 0; i < rounds; i++ {
			rec := httptest.NewRecorder()
			req := httptest.NewRequest("POST", "/api/vault/setup", strings.NewReader(`{"password":"vault-pass-1"}`))
			s.Handler().ServeHTTP(rec, req)
			if rec.Code != 200 && rec.Code != 409 {
				errCh <- fmt.Errorf("vault/setup = %d body=%s", rec.Code, rec.Body.String())
			}
		}
	}()
	// ⑤ media-hide(写到 lib.MediaHide)。
	for i := 0; i < rounds; i++ {
		wg.Add(1)
		go func(i int) {
			defer wg.Done()
			hidden := "true"
			if i%2 == 0 {
				hidden = "false"
			}
			body := fmt.Sprintf(`{"vpath":"/lib1/rel-%d","hidden":%s}`, i, hidden)
			rec := httptest.NewRecorder()
			req := httptest.NewRequest("POST", "/api/libs/media-hide", strings.NewReader(body))
			s.Handler().ServeHTTP(rec, req)
			// rel-N 不存在会 400;只要不是 5xx 就行。
			if rec.Code >= 500 {
				errCh <- fmt.Errorf("media-hide = %d body=%s", rec.Code, rec.Body.String())
			}
		}(i)
	}
	// ⑥ 裸 SaveConfig(模拟别的写路径)。
	for i := 0; i < rounds; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			s.cfgMu.Lock()
			defer s.cfgMu.Unlock()
			if err := s.cfg.SaveConfig(); err != nil {
				errCh <- fmt.Errorf("SaveConfig: %w", err)
			}
		}()
	}

	wg.Wait()
	close(errCh)
	for err := range errCh {
		t.Error(err)
	}

	// 收尾校验:config.json 完整且字段都来自某一次合法写入。
	cfg := readConfigRaw(t, dataDir)
	name := cfg.ServerName
	if !strings.Contains(name, "并发设置") && !strings.HasPrefix(name, "库 ") && name != "测试库" && name != "" {
		t.Fatalf("ServerName 出现撕裂值: %q", name)
	}
}

// TestSaveConfigTempNameNotClobbered N-S-2:两个 goroutine(不同 Server、同一 DataDir)
// 并发 SaveConfig,临时文件名互不覆盖(随机名),产物完整;残留 tmp 启动清理能收走。
func TestSaveConfigTempNameNotClobbered(t *testing.T) {
	dataDir := t.TempDir()
	cfgA := &Config{DataDir: dataDir, ServerName: "A-very-long-server-name-for-detection"}
	cfgB := &Config{DataDir: dataDir, ServerName: "B-very-long-server-name-for-detection"}

	var wg sync.WaitGroup
	for i := 0; i < 8; i++ {
		wg.Add(2)
		go func() { defer wg.Done(); _ = cfgA.SaveConfig() }()
		go func() { defer wg.Done(); _ = cfgB.SaveConfig() }()
	}
	wg.Wait()

	raw, err := os.ReadFile(filepath.Join(dataDir, "config.json"))
	if err != nil {
		t.Fatalf("读 config.json 失败: %v", err)
	}
	got := &Config{}
	if err := json.Unmarshal(raw, got); err != nil {
		t.Fatalf("config.json 撕裂: %v", err)
	}
	switch got.ServerName {
	case cfgA.ServerName, cfgB.ServerName:
		// 必须是某一方完整的内容,不允许混合串。
	default:
		t.Fatalf("config.json 内容既不是 A 也不是 B: %q", got.ServerName)
	}

	// 残留清理:造一个旧的 tmp,启动清理必须删掉它。
	stale := filepath.Join(dataDir, "config.json-stale123.tmp")
	if err := os.WriteFile(stale, []byte("{}"), 0o600); err != nil {
		t.Fatal(err)
	}
	// 1 分钟内的不删:造一个旧的 modtime。
	old := time.Now().Add(-2 * time.Minute)
	if err := os.Chtimes(stale, old, old); err != nil {
		t.Fatal(err)
	}
	fresh := filepath.Join(dataDir, "config.json-fresh.tmp")
	if err := os.WriteFile(fresh, []byte("{}"), 0o600); err != nil {
		t.Fatal(err)
	}
	startupCleanupConfigTmp(dataDir)
	if _, err := os.Stat(stale); !os.IsNotExist(err) {
		t.Fatalf("旧 tmp 应被清理, err=%v", err)
	}
	if _, err := os.Stat(fresh); err != nil {
		t.Fatalf("1 分钟内的 tmp 不应被清理: %v", err)
	}
}

// TestVaultSetupDoesNotBreakLibraries P0-2 专项:并发 vault setup 与 lib update,
// cfg.Libraries 永远不丢失(历史上两个 handler 并发会让库列表被撕裂覆盖)。
func TestVaultSetupDoesNotBreakLibraries(t *testing.T) {
	s, dataDir := raceTestServer(t)
	var wg sync.WaitGroup
	for i := 0; i < 20; i++ {
		wg.Add(2)
		go func() {
			defer wg.Done()
			rec := httptest.NewRecorder()
			req := httptest.NewRequest("POST", "/api/vault/setup", strings.NewReader(`{"password":"vault-pass-2"}`))
			s.Handler().ServeHTTP(rec, req)
		}()
		go func() {
			defer wg.Done()
			body := fmt.Sprintf(`{"id":"lib1","name":"库名 %d","readOnly":false}`, i)
			rec := httptest.NewRecorder()
			req := httptest.NewRequest("POST", "/api/libs/update", strings.NewReader(body))
			s.Handler().ServeHTTP(rec, req)
		}()
	}
	wg.Wait()

	cfg := readConfigRaw(t, dataDir)
	if len(cfg.Libraries) != 1 || cfg.Libraries[0].ID != "lib1" {
		t.Fatalf("并发写后库列表损坏: %+v", cfg.Libraries)
	}
	if !strings.HasPrefix(cfg.Libraries[0].Name, "库名 ") && cfg.Libraries[0].Name != "测试库" {
		t.Fatalf("库名出现撕裂值: %q", cfg.Libraries[0].Name)
	}
}
