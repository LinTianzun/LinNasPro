package main

import (
	"bytes"
	"crypto/ed25519"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"net/http"
	"net/http/httptest"
	"os"
	"path/filepath"
	"strings"
	"testing"
)

func postUpdateJSON(t *testing.T, handler http.HandlerFunc, target string, body any) (int, map[string]any) {
	t.Helper()
	raw, _ := json.Marshal(body)
	req := httptest.NewRequest(http.MethodPost, target, bytes.NewReader(raw))
	req.Header.Set("Content-Type", "application/json")
	rec := httptest.NewRecorder()
	handler(rec, req)
	var out map[string]any
	_ = json.Unmarshal(rec.Body.Bytes(), &out)
	return rec.Code, out
}

func TestUpdateChannelBetaIncludesPrerelease(t *testing.T) {
	setupUpdateTestEnv(t)
	s := &Server{}
	code, body := getJSON(t, s.handleAppServerVersion, "/api/app/server-version?channel=beta&refresh=1")
	if code != 200 || body["channel"] != "beta" || body["source"] != "github" {
		t.Fatalf("beta 检测失败: code=%d body=%v", code, body)
	}
	if body["latestVersion"] != "9.9.10" || body["hasUpdate"] != true {
		t.Fatalf("beta 通道应选中 prerelease v9.9.10: %v", body)
	}
	// 正式通道仍走 /releases/latest，只看到 9.9.9。
	code, body = getJSON(t, s.handleAppServerVersion, "/api/app/server-version?refresh=1")
	if code != 200 || body["latestVersion"] != "9.9.9" || body["channel"] != "stable" {
		t.Fatalf("stable 通道不应包含 prerelease: code=%d body=%v", code, body)
	}
}

func TestUpdateSignatureStateAndApplyLocal(t *testing.T) {
	env := setupUpdateTestEnv(t)
	pub, priv, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	t.Setenv(updatePubKeyEnv, base64.StdEncoding.EncodeToString(pub))
	exe := "linNasPro-server-9.9.9-windows-amd64.exe"
	content := []byte("MZ-new-server-binary")
	exePath := filepath.Join(env.dir, exe)
	if err := os.WriteFile(exePath, content, 0o644); err != nil {
		t.Fatal(err)
	}
	sum := sha256.Sum256(content)
	hexSum := hex.EncodeToString(sum[:])
	if err := os.WriteFile(exePath+".sha256", []byte(hexSum+"  "+exe+"\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	s := &Server{cfg: &Config{DataDir: t.TempDir()}}
	// 缺签名 → signatureState=missing
	_, body := getJSON(t, s.handleAppServerVersion, "/api/app/server-version")
	if body["signatureState"] != "missing" {
		t.Fatalf("配置公钥后缺 .sig 应标 missing: %v", body)
	}
	// 写正确签名 → verified
	sig := ed25519.Sign(priv, content)
	if err := os.WriteFile(exePath+".sig", []byte(base64.StdEncoding.EncodeToString(sig)+"\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	_, body = getJSON(t, s.handleAppServerVersion, "/api/app/server-version")
	if body["signatureState"] != "verified" {
		t.Fatalf("有效签名应标 verified: %v", body)
	}

	// 准备可替换的目标与假助手（非 Windows 测试通过变量放行）。
	targetDir := t.TempDir()
	target := filepath.Join(targetDir, "linNasPro-server.exe")
	if err := os.WriteFile(target, []byte("MZ-old"), 0o644); err != nil {
		t.Fatal(err)
	}
	oldTarget, oldSpawn, oldForce, oldExit := updateApplyTargetFunc, spawnUpdateHelperFn, updateTestForceApplySupported, requestAppExitFunc
	t.Cleanup(func() {
		updateApplyTargetFunc, spawnUpdateHelperFn, updateTestForceApplySupported, requestAppExitFunc = oldTarget, oldSpawn, oldForce, oldExit
	})
	updateApplyTargetFunc = func() (string, error) { return target, nil }
	updateTestForceApplySupported = true
	requestAppExitFunc = func() {}
	var gotScript string
	var gotArgs []string
	spawnUpdateHelperFn = func(script string, args []string) error {
		gotScript, gotArgs = script, append([]string{}, args...)
		return nil
	}
	code, out := postUpdateJSON(t, s.handleAppServerApply, "/api/app/server/apply", map[string]any{
		"source": "local", "fileName": exe,
	})
	if code != 200 || out["ok"] != true || out["restarting"] != true {
		t.Fatalf("本机更新应用应成功: code=%d out=%v", code, out)
	}
	if gotScript == "" || len(gotArgs) < 10 {
		t.Fatalf("应启动更新助手脚本并传入参数: script=%q args=%v", gotScript, gotArgs)
	}
	foundNew, foundBackup := false, false
	for i := 0; i+1 < len(gotArgs); i++ {
		if gotArgs[i] == "-NewFile" && gotArgs[i+1] == exePath {
			foundNew = true
		}
		if gotArgs[i] == "-Backup" && gotArgs[i+1] == target+".bak" {
			foundBackup = true
		}
	}
	if !foundNew || !foundBackup {
		t.Fatalf("助手参数缺少新文件或备份路径: %v", gotArgs)
	}
	if _, err := os.Stat(s.updateApplyMetaPath()); err != nil {
		t.Fatalf("应写入 last-apply.json 以便回滚: %v", err)
	}

	// 备份存在后：检查结果应带 canRollback；回滚接口应把备份作为 NewFile 交给助手。
	if err := os.WriteFile(target+".bak", []byte("MZ-old"), 0o644); err != nil {
		t.Fatal(err)
	}
	_, body = getJSON(t, s.handleAppServerVersion, "/api/app/server-version")
	if body["canRollback"] != true || body["rollbackVersion"] != Version {
		t.Fatalf("回滚状态缺失: %v", body)
	}
	gotArgs = nil
	code, out = postUpdateJSON(t, s.handleAppServerRollback, "/api/app/server/rollback", map[string]any{})
	if code != 200 || out["ok"] != true {
		t.Fatalf("回滚应成功: code=%d out=%v", code, out)
	}
	foundRollback := false
	for i := 0; i+1 < len(gotArgs); i++ {
		if gotArgs[i] == "-NewFile" && gotArgs[i+1] == target+".bak" {
			foundRollback = true
		}
	}
	if !foundRollback {
		t.Fatalf("回滚助手应使用 .bak 作为新文件: %v", gotArgs)
	}
}

func TestUpdateApplyRejectsTamperedOrUnsignedPackage(t *testing.T) {
	env := setupUpdateTestEnv(t)
	exe := "linNasPro-server-9.9.9-windows-amd64.exe"
	exePath := filepath.Join(env.dir, exe)
	content := []byte("MZ-original")
	if err := os.WriteFile(exePath, content, 0o644); err != nil {
		t.Fatal(err)
	}
	sum := sha256.Sum256([]byte("MZ-something-else"))
	if err := os.WriteFile(exePath+".sha256", []byte(hex.EncodeToString(sum[:])+"  "+exe+"\n"), 0o644); err != nil {
		t.Fatal(err)
	}
	target := filepath.Join(t.TempDir(), "linNasPro-server.exe")
	if err := os.WriteFile(target, []byte("MZ-old"), 0o644); err != nil {
		t.Fatal(err)
	}
	oldTarget, oldSpawn, oldForce, oldExit := updateApplyTargetFunc, spawnUpdateHelperFn, updateTestForceApplySupported, requestAppExitFunc
	t.Cleanup(func() {
		updateApplyTargetFunc, spawnUpdateHelperFn, updateTestForceApplySupported, requestAppExitFunc = oldTarget, oldSpawn, oldForce, oldExit
	})
	updateApplyTargetFunc = func() (string, error) { return target, nil }
	updateTestForceApplySupported = true
	requestAppExitFunc = func() {}
	spawned := false
	spawnUpdateHelperFn = func(string, []string) error { spawned = true; return nil }
	s := &Server{cfg: &Config{DataDir: t.TempDir()}}
	code, out := postUpdateJSON(t, s.handleAppServerApply, "/api/app/server/apply", map[string]any{"source": "local", "fileName": exe})
	if code != 400 || spawned {
		t.Fatalf("SHA-256 不符必须拒绝且不启动助手: code=%d out=%v spawned=%v", code, out, spawned)
	}
	if msg, _ := out["error"].(string); !strings.Contains(msg, "SHA-256") {
		t.Fatalf("应给出 SHA-256 校验失败提示: %v", out)
	}
}

func TestGithubProxyForwardsRange(t *testing.T) {
	setupUpdateTestEnv(t)
	s := &Server{}
	req := httptest.NewRequest(http.MethodGet, "/api/app/server?source=github&name=linNasPro-server-9.9.9-windows-amd64.exe", nil)
	req.Header.Set("Range", "bytes=3-")
	rec := httptest.NewRecorder()
	s.handleAppServer(rec, req)
	if rec.Code != http.StatusPartialContent || rec.Body.String() != "fake-exe-bytes" {
		t.Fatalf("应透传 Range 并返回 206: code=%d body=%q", rec.Code, rec.Body.String())
	}
	if cr := rec.Header().Get("Content-Range"); cr != "bytes 3-16/17" {
		t.Fatalf("Content-Range 不符: %q", cr)
	}
	// 多段 Range 必须被拒绝
	req = httptest.NewRequest(http.MethodGet, "/api/app/server?source=github&name=linNasPro-server-9.9.9-windows-amd64.exe", nil)
	req.Header.Set("Range", "bytes=0-1,4-5")
	rec = httptest.NewRecorder()
	s.handleAppServer(rec, req)
	if rec.Code != http.StatusRequestedRangeNotSatisfiable {
		t.Fatalf("多段 Range 应 416: %d", rec.Code)
	}
}

func TestUpdateRolloutMarkerAndEligibility(t *testing.T) {
	t.Setenv("LINNAS_UPDATE_ROLLOUT_FORCE", "")
	rel := &ghRelease{Body: "更新说明\n<!-- rollout: 30 -->\n更多说明"}
	if got := updateRolloutPercent(rel); got != 30 {
		t.Fatalf("rollout 解析应为 30, got %d", got)
	}
	if got := updateRolloutPercent(&ghRelease{Body: "no marker"}); got != 100 {
		t.Fatalf("未写标记应全量 100, got %d", got)
	}
	if got := updateRolloutPercent(&ghRelease{Body: "<!-- rollout: 250 -->"}); got != 100 {
		t.Fatalf("超界 rollout 应夹到 100, got %d", got)
	}
	pct, b1, eligible := updateRolloutState(rel, "stable")
	_, b2, _ := updateRolloutState(rel, "stable")
	if pct != 30 || b1 != b2 || eligible != (b1 < 30) {
		t.Fatalf("灰度分桶不稳定或判断错误: pct=%d bucket=%d/%d eligible=%v", pct, b1, b2, eligible)
	}
	if _, _, betaEligible := updateRolloutState(rel, "beta"); !betaEligible {
		t.Fatal("beta 通道应绕过灰度限制全量可见")
	}
	t.Setenv("LINNAS_UPDATE_ROLLOUT_FORCE", "1")
	if _, _, forced := updateRolloutState(rel, "stable"); !forced {
		t.Fatal("强制开关应让当前设备命中灰度")
	}
}

func TestUpdateBuiltinPubkeyFallback(t *testing.T) {
	pub, _, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	oldBuiltin := updateBuiltinPubkey
	t.Cleanup(func() { updateBuiltinPubkey = oldBuiltin })
	t.Setenv(updatePubKeyEnv, "")
	updateBuiltinPubkey = base64.StdEncoding.EncodeToString(pub)
	got := updatePublicKey()
	if len(got) != ed25519.PublicKeySize || !bytes.Equal(got, pub) {
		t.Fatal("未配置环境变量时应回退到内置公钥")
	}
	// 环境变量优先于内置公钥
	otherPub, _, _ := ed25519.GenerateKey(rand.Reader)
	t.Setenv(updatePubKeyEnv, base64.StdEncoding.EncodeToString(otherPub))
	if got := updatePublicKey(); !bytes.Equal(got, otherPub) {
		t.Fatal("LINNAS_UPDATE_PUBKEY 应优先于内置公钥")
	}
}

func TestApplyHelperHasHealthCheckAndAutoRollback(t *testing.T) {
	for _, want := range []string{"$HealthUrl", "$ExpectedVersion", "auto rollback", "Invoke-WebRequest", "Replace-File", "error recovery restarted"} {
		if !strings.Contains(applyHelperScript, want) {
			t.Fatalf("更新助手脚本缺少自动回滚所需片段: %s", want)
		}
	}
}

func TestApplyHelperScriptWrittenWithUTF8BOM(t *testing.T) {
	p := filepath.Join(t.TempDir(), "apply-update.ps1")
	if err := writeApplyHelperScript(p); err != nil {
		t.Fatal(err)
	}
	raw, err := os.ReadFile(p)
	if err != nil {
		t.Fatal(err)
	}
	if len(raw) < 3 || raw[0] != 0xEF || raw[1] != 0xBB || raw[2] != 0xBF {
		t.Fatal("apply-update.ps1 必须带 UTF-8 BOM，否则 Windows PowerShell 5.1 会按 ANSI 解码并可能吞掉换行")
	}
	if !strings.HasPrefix(string(raw[3:]), "param(") {
		t.Fatal("BOM 之后的脚本正文不应错位")
	}
}

func TestServerCleanupKeepsNewestTwoVersions(t *testing.T) {
	env := setupUpdateTestEnv(t)
	var created []string
	for _, v := range []string{"1.0.0", "1.0.1", "1.0.2"} {
		name := "linNasPro-server-" + v + "-windows-amd64.exe"
		p := filepath.Join(env.dir, name)
		if err := os.WriteFile(p, []byte("MZ-"+v), 0o644); err != nil {
			t.Fatal(err)
		}
		if err := os.WriteFile(p+".sha256", []byte("00  "+name+"\n"), 0o644); err != nil {
			t.Fatal(err)
		}
		created = append(created, p)
	}
	s := &Server{cfg: &Config{DataDir: t.TempDir()}}
	code, out := postUpdateJSON(t, s.handleAppServerCleanup, "/api/app/server/cleanup", map[string]any{})
	if code != 200 || out["ok"] != true {
		t.Fatalf("清理应成功: code=%d out=%v", code, out)
	}
	if _, err := os.Stat(created[0]); !os.IsNotExist(err) {
		t.Fatalf("最旧版本应被清理: %v", err)
	}
	for _, p := range created[1:] {
		if _, err := os.Stat(p); err != nil {
			t.Fatalf("最新两个版本应保留: %s %v", p, err)
		}
	}
}
