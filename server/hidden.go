package main

// 「完全隐藏」(库 MediaHide)的统一判定与过滤。
//
// 语义:MediaHide 与 Exclude 不同——文件仍在「我的文件」里可见、可打开,
// 但一旦被标记为隐藏,就不得在下列任何用户可见的地方留下痕迹:
// 搜索(文件名 + 正文)、媒体库与媒体统计、最近播放、任务中心、操作日志、
// 存储空间分析与自动整理候选。
//
// 所有判定都基于虚拟路径前缀(/libN/rel),与媒体库口径一致。
//
// 收藏夹入口刻意不进本判定:用户明确要求收藏夹 / 合集浏览不区分 MediaHide
// (提交 c78c09b「媒体库隐藏参与查重」即此意图),收藏MediaHide 文件是预期行为,
// 勿当 bug 修;媒体库隐藏只约束媒体库、搜索、任务、日志等上方列出的入口。

import (
	"encoding/json"
	"strings"
)

// hiddenPrefixes 返回当前配置下「完全隐藏」的虚拟前缀。
func (s *Server) hiddenPrefixes() []string {
	if s == nil || s.cfg == nil {
		return nil
	}
	return mediaHiddenPrefixes(s.cfg)
}

// vpathHidden 判断虚拟路径是否落在完全隐藏范围内。
func (s *Server) vpathHidden(vpath string) bool {
	if strings.TrimSpace(vpath) == "" {
		return false
	}
	return vpathMediaHidden(s.hiddenPrefixes(), vpath)
}

// hiddenFilesClause 返回 files 表上的隐藏排除条件(空字符串表示无需过滤)。
func (s *Server) hiddenFilesClause() (string, []any) {
	return filesKindHiddenClause(s.hiddenPrefixes())
}

// appendHiddenClause 把隐藏条件并进已有的 WHERE 与参数;where 为空时直接返回该条件。
func (s *Server) appendHiddenClause(where string, args []any) (string, []any) {
	clause, hargs := s.hiddenFilesClause()
	if clause == "" {
		return where, args
	}
	if strings.TrimSpace(where) == "" {
		return clause, hargs
	}
	return where + " AND " + clause, append(args, hargs...)
}

// taskHidden 判断任务是否落在完全隐藏范围内。
// 上传任务的 Meta 带目标目录 vpath,备份任务带目录;下载任务只有名称,不参与判定。
func (s *Server) taskHidden(t *Task) bool {
	if t == nil || len(t.Meta) == 0 {
		return false
	}
	var meta map[string]any
	if err := json.Unmarshal(t.Meta, &meta); err != nil {
		return false
	}
	for _, key := range []string{"vpath", "dir", "path", "prefix"} {
		if v, ok := meta[key].(string); ok && s.vpathHidden(v) {
			return true
		}
	}
	return false
}

// filterOutHiddenTasks 去掉完全隐藏范围内的任务。
func (s *Server) filterOutHiddenTasks(tasks []*Task) []*Task {
	if len(tasks) == 0 || len(s.hiddenPrefixes()) == 0 {
		return tasks
	}
	out := tasks[:0]
	for _, t := range tasks {
		if !s.taskHidden(t) {
			out = append(out, t)
		}
	}
	return out
}

// filterOutHiddenAudit 去掉目标落在完全隐藏范围内的操作日志。
func (s *Server) filterOutHiddenAudit(entries []AuditEntry) []AuditEntry {
	if len(entries) == 0 || len(s.hiddenPrefixes()) == 0 {
		return entries
	}
	out := entries[:0]
	for _, e := range entries {
		if s.vpathHidden(e.Target) && e.Target != "" {
			continue
		}
		if s.vpathHidden(e.Path) && e.Path != "" {
			continue
		}
		out = append(out, e)
	}
	return out
}
