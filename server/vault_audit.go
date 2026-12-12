package main

// ============================================================
//  保险箱审计日志(DataDir/vault-audit.log)
//
//  保险箱的读写请求刻意不写进普通操作日志(见 security.go 的 shouldAudit,
//  避免把隐私文件路径写进「最近活动」),但「谁在什么时候解锁/上锁/改密码」
//  这类安全事件必须留痕,否则 B 档(二次口令 + 短期票据)出事无法追责。
//
//  记录只包含时间、动作、结果、用户名、来源 IP 与一小段说明,不含任何文件名
//  或路径。文件按 1MB 轮转、保留 3 个备份(复用 rotatingWriter)。
// ============================================================

import (
	"encoding/json"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"time"
)

// vaultAudit 追加一条保险箱安全事件。action: unlock / lock / setup / password。
// result: ok / fail。写入失败只忽略(不能因为日志问题挡住用户操作)。
//
// 每次写入都「打开-追加-关闭」而不是常驻句柄:保险箱安全事件很少发生(解锁/上锁),
// 开销可以忽略,但常驻句柄在 Windows 下会阻止删除/改名(测试的临时目录清理即会失败)。
func (s *Server) vaultAudit(r *http.Request, action, result, detail string) {
	if s == nil || s.cfg == nil || s.cfg.DataDir == "" {
		return
	}
	rec := map[string]any{
		"time":   time.Now().Unix(),
		"action": action,
		"result": result,
		"user":   currentUserName(r),
		"ip":     clientIP(r),
		"detail": detail,
	}
	b, err := json.Marshal(rec)
	if err != nil {
		return
	}
	b = append(b, '\n')
	appendVaultAuditLine(filepath.Join(s.cfg.DataDir, "vault-audit.log"), b, 1<<20, 3)
}

// appendVaultAuditLine 追加一行到 path;超过 maxBytes 时轮转(.1/.2/.3)。
func appendVaultAuditLine(path string, line []byte, maxBytes int64, keep int) {
	if info, err := os.Stat(path); err == nil && info.Size()+int64(len(line)) > maxBytes {
		for i := keep - 1; i >= 1; i-- {
			_ = os.Rename(path+"."+strconv.Itoa(i), path+"."+strconv.Itoa(i+1))
		}
		_ = os.Rename(path, path+".1")
	}
	f, err := os.OpenFile(path, os.O_CREATE|os.O_WRONLY|os.O_APPEND, 0o600)
	if err != nil {
		return
	}
	_, _ = f.Write(line)
	_ = f.Close()
}
