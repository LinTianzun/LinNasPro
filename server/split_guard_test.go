package main

import (
	"os"
	"path/filepath"
	"regexp"
	"sort"
	"strings"
	"testing"
)

// splitGuardTest 防「切块间隙丢声明」的棘轮测试(Web/Android 拆分护栏的 Go 版)。
//
// 背景:2026-12 服务端把 space.go/index.go/backup.go/space_conversations.go
// 按领域拆成多文件。切块脚本按行号切片,行号勘验失误会把间隙里的声明
// 静默丢弃(Go 同包编译不报「缺函数」——调用方若也丢了才报,纯声明丢失
// 可能拖到运行时才炸)。本测试钉住:每个拆分批次的原文件顶层声明
// (func/type/const/var)必须全部出现在新文件并集里。
//
// 新批次拆分时把 (原文件, 新文件...) 登记进 splitBatches,棘轮只减不增。

var splitBatches = []struct {
	orig  string
	parts []string
}{
	{"space.go", []string{"space_store.go", "space_handlers.go", "space_attachments.go"}},
	{"index.go", []string{"index_store.go", "index_search.go", "index_media.go"}},
	{"backup.go", []string{"backup_core.go", "backup_stream.go", "backup_verify.go", "backup_scheduler.go"}},
	{"space_conversations.go", []string{"space_conv_helpers.go", "space_conv_store.go", "space_conv_handlers.go"}},
	{"index_store.go", []string{"index_store.go", "index_scan.go", "index_update.go", "index_reconcile.go"}},
}

// goDeclRe 匹配顶层声明(行首无缩进):func / type / const / var。
var goDeclRe = regexp.MustCompile(`^(?:func |type |const |var )(\w+)`)

func topLevelDecls(text string) map[string]bool {
	out := map[string]bool{}
	for _, line := range strings.Split(text, "\n") {
		if strings.HasPrefix(line, "\t") {
			continue // 缩进行是方法体,不是顶层声明
		}
		if m := goDeclRe.FindStringSubmatch(line); m != nil {
			out[m[1]] = true
		}
	}
	return out
}

func TestSplitGuardDeclarationsPreserved(t *testing.T) {
	wd, err := os.Getwd()
	if err != nil {
		t.Fatal(err)
	}
	// 测试工作目录是 server/,相对路径直接可用
	for _, batch := range splitBatches {
		origPath := filepath.Join(wd, batch.orig)
		origText, err := os.ReadFile(origPath)
		if err != nil {
			t.Fatalf("读 %s 失败: %v(拆分登记表里的文件名是否正确?)", batch.orig, err)
		}
		orig := topLevelDecls(string(origText))

		union := map[string]bool{}
		for _, part := range batch.parts {
			p := filepath.Join(wd, part)
			text, err := os.ReadFile(p)
			if err != nil {
				t.Fatalf("读 %s 失败: %v", part, err)
			}
			for name := range topLevelDecls(string(text)) {
				union[name] = true
			}
		}

		var missing []string
		for name := range orig {
			if !union[name] {
				missing = append(missing, name)
			}
		}
		if len(missing) > 0 {
			sort.Strings(missing)
			t.Errorf("%s 拆分丢失了 %d 个顶层声明: %s\n(切块间隙被丢弃;登记进 splitBatches 的新文件是否齐?)",
				batch.orig, len(missing), strings.Join(missing, ", "))
		}
	}
}

// 自检:护栏本身要能抓住「丢声明」。
func TestSplitGuardSelfCheck(t *testing.T) {
	orig := "package main\n\nfunc kept() {}\nfunc dropped() {}\n"
	parts := "package main\n\nfunc kept() {}\n"
	o := topLevelDecls(orig)
	p := topLevelDecls(parts)
	lost := 0
	for name := range o {
		if !p[name] {
			lost++
		}
	}
	if lost != 1 || !o["dropped"] {
		t.Errorf("自检失败:应恰好丢 dropped,实际丢 %d 个", lost)
	}
}
