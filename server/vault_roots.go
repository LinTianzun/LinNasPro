package main

import (
	"os"
	"path"
	"path/filepath"
	"sort"
	"strings"
)

// 保险箱多根：每个「已启用且可写」的存储库各有一个 .linNasVault，
// 保险箱页把所有根汇总成一个列表；文件仍然共用同一把主密钥（vault.json 在 DataDir）。
//
// 逻辑路径（/api/vault/* 的 path 参数、vaultEntry.Path）约定：
//   - 无前缀        = 主根（兼容旧行为：显式 VaultDir / 第一个可写存储库 / DataDir/vault）
//   - "lib:<库ID>/x" = 该存储库根下的子路径 x
//
// 这样旧客户端、旧数据、旧 token 派生（vaultFileToken 依赖相对根路径）全部保持不变。

const vaultLibRelPrefix = "lib:"

// vaultRoot 是参与保险箱的一个物理根目录。
type vaultRoot struct {
	ID   string // 存储库 ID；"" = 主根（旧行为）
	Name string // 展示名
	Dir  string
}

// vaultRoots 返回当前参与保险箱的所有根，主根永远排第一。
// 每个「已启用且可写」的存储库各自有一根 <库根>/.linNasVault。
func (s *Server) vaultRoots() []vaultRoot {
	// 主根:启动时的解析结果(含旧版自动接管/首次创建时固定的 VaultDir)优先。
	// 显式 VaultDir 只决定「无前缀」的落点,不会关掉其他存储库各自的保险箱。
	primary := filepath.Clean(s.vaultDir())
	out := []vaultRoot{{ID: "", Name: "保险箱", Dir: primary}}
	for _, l := range s.cfg.Libraries {
		if !l.Enabled {
			continue
		}
		dir := filepath.Join(l.Path, ".linNasVault")
		if filepath.Clean(dir) == primary {
			continue // 主根已经覆盖这个库
		}
		if l.ReadOnly {
			// 只读库只有在曾经放过保险箱内容时才纳入（仍可读/导出）。
			if fi, err := os.Stat(dir); err != nil || !fi.IsDir() {
				continue
			}
		}
		out = append(out, vaultRoot{ID: l.ID, Name: l.Name, Dir: dir})
	}
	// 深度优先，保证 withinRoot 匹配时先命中更具体的根。
	sort.SliceStable(out[1:], func(i, j int) bool {
		return len(out[1+i].Dir) > len(out[1+j].Dir)
	})
	return out
}

// vaultPrimaryRoot 返回默认落点（无来源的直接上传、封面目录等）。
func (s *Server) vaultPrimaryRoot() vaultRoot {
	rs := s.vaultRoots()
	return rs[0]
}

// vaultRootFor 按存储库 ID 找根。
func (s *Server) vaultRootFor(id string) (vaultRoot, bool) {
	for _, r := range s.vaultRoots() {
		if r.ID == id && id != "" {
			return r, true
		}
	}
	return vaultRoot{}, false
}

// vaultRootForLibPath 按存储库磁盘路径找根。
func (s *Server) vaultRootForLibPath(libPath string) (vaultRoot, bool) {
	want := filepath.Clean(filepath.Join(libPath, ".linNasVault"))
	for _, r := range s.vaultRoots() {
		if filepath.Clean(r.Dir) == want {
			return r, true
		}
	}
	return vaultRoot{}, false
}

// vaultDirsAll 返回所有根目录（索引排除、统计、备份、扫描用）。
func (s *Server) vaultDirsAll() []string {
	rs := s.vaultRoots()
	out := make([]string, 0, len(rs))
	for _, r := range rs {
		out = append(out, r.Dir)
	}
	return out
}

// splitVaultLibRel 解析 "lib:<id>/inner"。
func splitVaultLibRel(rel string) (id, inner string, ok bool) {
	if !strings.HasPrefix(rel, vaultLibRelPrefix) {
		return "", "", false
	}
	rest := strings.TrimPrefix(rel, vaultLibRelPrefix)
	if i := strings.IndexByte(rest, '/'); i >= 0 {
		return rest[:i], rest[i+1:], true
	}
	return rest, "", true
}

// vaultResolve 把逻辑路径解析成绝对路径 + 所属根（防穿越）。
func (s *Server) vaultResolve(rel string) (string, vaultRoot, error) {
	rel = strings.ReplaceAll(rel, "\\", "/")
	rel = strings.TrimPrefix(rel, "/")
	if id, inner, ok := splitVaultLibRel(rel); ok {
		root, found := s.vaultRootFor(id)
		if !found {
			return "", vaultRoot{}, errBadPath
		}
		clean := strings.TrimPrefix(path.Clean("/"+inner), "/")
		abs := filepath.Join(root.Dir, filepath.FromSlash(clean))
		if !withinRoot(root.Dir, abs) {
			return "", vaultRoot{}, errBadPath
		}
		return abs, root, nil
	}
	root := s.vaultPrimaryRoot()
	clean := strings.TrimPrefix(path.Clean("/"+rel), "/")
	abs := filepath.Join(root.Dir, filepath.FromSlash(clean))
	if !withinRoot(root.Dir, abs) {
		return "", vaultRoot{}, errBadPath
	}
	return abs, root, nil
}

// vaultRelForRoot 把根内绝对路径换成逻辑路径。
func vaultRelForRoot(r vaultRoot, dirAbs string) string {
	rel, err := filepath.Rel(filepath.Clean(r.Dir), filepath.Clean(dirAbs))
	if err != nil || strings.HasPrefix(rel, "..") {
		return ""
	}
	slash := filepath.ToSlash(rel)
	if slash == "." {
		slash = ""
	}
	if r.ID == "" {
		return slash
	}
	if slash == "" {
		return vaultLibRelPrefix + r.ID
	}
	return vaultLibRelPrefix + r.ID + "/" + slash
}

// vaultKeyOpensAnyRoot 多根密钥自检:有容器的根都必须能解开。
// 全部根都没有容器时返回 true(空保险箱无法也没必要验证)。
func (s *Server) vaultKeyOpensAnyRoot(mk []byte) bool {
	for _, dir := range s.vaultDirsAll() {
		if firstVaultContainer(dir) == "" {
			continue
		}
		if !vaultKeyOpensVault(mk, dir) {
			return false
		}
	}
	return true
}

// vaultAnyContainer 报告任一根里是否存在加密容器。
func (s *Server) vaultAnyContainer() bool {
	for _, dir := range s.vaultDirsAll() {
		if firstVaultContainer(dir) != "" {
			return true
		}
	}
	return false
}

// isVaultRootAbs 判断 abs 是否正好是某个根目录(禁止整体删除/移动根)。
func (s *Server) isVaultRootAbs(abs string) bool {
	clean := filepath.Clean(abs)
	for _, dir := range s.vaultDirsAll() {
		if filepath.Clean(dir) == clean {
			return true
		}
	}
	return false
}

// vaultRootsInfo 给设置页/保险箱页用的根列表(不含物理路径细节以外的东西)。
func (s *Server) vaultRootsInfo() []map[string]any {
	rs := s.vaultRoots()
	out := make([]map[string]any, 0, len(rs))
	for _, r := range rs {
		exists := false
		if fi, err := os.Stat(r.Dir); err == nil && fi.IsDir() {
			exists = true
		}
		out = append(out, map[string]any{
			"id": r.ID, "name": r.Name, "dir": r.Dir, "exists": exists,
		})
	}
	return out
}
