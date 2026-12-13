package main

import (
	"log"
	"strings"
	"sync"
	"time"
)

// ============================================================
//  总览聚合计数缓存
//
//  /api/overview 会被首页仪表盘周期性轮询。原来每次请求都对 files 表跑两条
//  GROUP BY 聚合(按库 / 按类型),文件量大时即使走覆盖索引也要逐行累加。
//  这里做一层带失效的缓存:
//    - 写路径(全量扫描 / 对账 / 增量上传删除移动 / 删库)通过
//      invalidateOverviewAgg* 打脏标记,按库分别记脏,类型统计全局记脏;
//    - 读路径只重算「脏库」与「脏类型」,其余直接从缓存取,避免每次全表扫;
//    - 另用 fileCount 与隐藏前缀签名做兜底校验,任何遗漏的写路径也不会读到
//      过期数字(文件数变了就整体重建)。
//
//  隐藏前缀(库 MediaHide)变化会改变统计口径,签名不同即整体重建。
// ============================================================

// overviewAggCache 缓存在 Index 上(数据源就是 index.db 的 files 表)。
// 只被 ix.agg 内嵌使用,零值可用。
type overviewAggCache struct {
	mu        sync.Mutex
	built     bool
	libAgg    map[string]overviewLibAgg
	kinds     overviewKinds
	hiddenSig string
	fileCount int
	// dirtyLibs 记录自上次构建后被改动过的库;dirtyKinds 表示类型统计需要重算。
	dirtyLibs  map[string]bool
	dirtyKinds bool
}

// currentFileCount 读取非目录文件计数(受 ix.mu 保护,避免 -race)。
func (ix *Index) currentFileCount() int {
	ix.mu.Lock()
	defer ix.mu.Unlock()
	return ix.fileCount
}

// touchActivity 记录一次索引数据活动时间,供 dirStats 判断索引是否仍然新鲜。
func (ix *Index) touchActivity() {
	ix.mu.Lock()
	ix.lastActivity = time.Now()
	ix.mu.Unlock()
}

// dirStatsIndexReady 判断索引能否用于目录统计:未在扫描、已扫描过,
// 且最近有写入活动(窗口 = max(IndexRefreshSeconds*3, 10 分钟))。
// 超出窗口视为快照过期,回落 WalkDir,避免拿陈旧数字回答「现在多大」。
func (ix *Index) dirStatsIndexReady(refreshSeconds int) bool {
	ix.mu.Lock()
	scanning := ix.scanning
	lastScan := ix.lastScan
	lastActivity := ix.lastActivity
	ix.mu.Unlock()
	if scanning || lastScan.IsZero() {
		return false
	}
	window := time.Duration(refreshSeconds) * 3 * time.Second
	if window < 10*time.Minute {
		window = 10 * time.Minute
	}
	act := lastActivity
	if act.IsZero() {
		act = lastScan
	}
	return time.Since(act) <= window
}

// invalidateOverviewAgg 把一个库标记为脏(空字符串表示不动库,只记类型脏)。
// 任何写索引数据的路径都应在完成后调用。
func (ix *Index) invalidateOverviewAgg(libID string) {
	c := &ix.agg
	c.mu.Lock()
	if c.dirtyLibs == nil {
		c.dirtyLibs = make(map[string]bool)
	}
	if libID != "" {
		c.dirtyLibs[libID] = true
	}
	c.dirtyKinds = true
	c.mu.Unlock()
}

// invalidateOverviewAggAll 让整份缓存失效(下次读取时整体重建)。
func (ix *Index) invalidateOverviewAggAll() {
	c := &ix.agg
	c.mu.Lock()
	c.built = false
	c.dirtyKinds = true
	c.libAgg = nil
	c.dirtyLibs = nil
	c.mu.Unlock()
}

// cachedOverviewAgg 返回按库聚合与按类型统计,命中缓存时跳过数据库查询。
// libWhere/libArgs 与 kindWhere/kindArgs 由调用方按当前隐藏前缀拼好传入;
// hiddenSig 是隐藏前缀签名,用于在配置变化时自动失效;libIDs 是当前配置的库。
func (ix *Index) cachedOverviewAgg(hiddenSig, libWhere string, libArgs []any, kindWhere string, kindArgs []any, libIDs []string) (map[string]overviewLibAgg, overviewKinds) {
	c := &ix.agg
	c.mu.Lock()
	defer c.mu.Unlock()

	fc := ix.currentFileCount()
	if !c.built || c.hiddenSig != hiddenSig || c.fileCount != fc {
		// 整体重建:所有当前库都标脏,类型统计重算。
		c.libAgg = make(map[string]overviewLibAgg, len(libIDs))
		c.dirtyLibs = make(map[string]bool, len(libIDs))
		for _, id := range libIDs {
			c.dirtyLibs[id] = true
		}
		c.dirtyKinds = true
		c.hiddenSig = hiddenSig
		c.fileCount = fc
		c.built = true
	}

	if c.dirtyKinds {
		c.kinds = ix.queryOverviewKindCounts(kindWhere, kindArgs)
		c.dirtyKinds = false
	}

	// 只重算脏库(或尚未有过结果的库),其余复用缓存。
	var need []string
	for _, id := range libIDs {
		if c.dirtyLibs[id] {
			need = append(need, id)
			continue
		}
		if _, ok := c.libAgg[id]; !ok {
			need = append(need, id)
		}
	}
	if len(need) > 0 {
		ix.queryOverviewLibCounts(libWhere, libArgs, need, c.libAgg)
		for _, id := range need {
			delete(c.dirtyLibs, id)
		}
	}

	out := make(map[string]overviewLibAgg, len(libIDs))
	for _, id := range libIDs {
		out[id] = c.libAgg[id]
	}
	return out, c.kinds
}

// queryOverviewLibCounts 统计指定库的文件数与字节数(只算 is_dir=0),
// 走 idx_files_lib_nodir 覆盖索引,而非全表扫描。
func (ix *Index) queryOverviewLibCounts(libWhere string, libArgs []any, libIDs []string, dst map[string]overviewLibAgg) {
	if len(libIDs) == 0 {
		return
	}
	placeholders := strings.TrimSuffix(strings.Repeat("?,", len(libIDs)), ",")
	args := make([]any, 0, len(libArgs)+len(libIDs))
	args = append(args, libArgs...)
	for _, id := range libIDs {
		args = append(args, id)
	}
	q := `SELECT lib_id, COUNT(*), COALESCE(SUM(size), 0) FROM files WHERE ` +
		libWhere + ` AND lib_id IN (` + placeholders + `) GROUP BY lib_id`
	rows, err := ix.db.Query(q, args...)
	if err != nil {
		log.Printf("总览:统计各库文件数失败: %v", err)
		return
	}
	defer rows.Close()
	for _, id := range libIDs {
		dst[id] = overviewLibAgg{}
	}
	for rows.Next() {
		var id string
		var a overviewLibAgg
		if err := rows.Scan(&id, &a.files, &a.bytes); err != nil {
			log.Printf("总览:读取各库统计失败: %v", err)
			break
		}
		dst[id] = a
	}
	if err := rows.Err(); err != nil {
		log.Printf("总览:读取各库统计失败: %v", err)
	}
}

// queryOverviewKindCounts 统计各类型条目数(video/image/audio/other/dir)。
func (ix *Index) queryOverviewKindCounts(kindWhere string, kindArgs []any) overviewKinds {
	var k overviewKinds
	kindSQL := `SELECT kind, COUNT(*) FROM files`
	if kindWhere != "" {
		kindSQL += ` WHERE ` + kindWhere
	}
	kindSQL += ` GROUP BY kind`
	rows, err := ix.db.Query(kindSQL, kindArgs...)
	if err != nil {
		log.Printf("总览:统计类型失败: %v", err)
		return k
	}
	defer rows.Close()
	for rows.Next() {
		var kind string
		var n int
		if err := rows.Scan(&kind, &n); err != nil {
			log.Printf("总览:读取类型统计失败: %v", err)
			break
		}
		switch kind {
		case "video":
			k.Video = n
		case "image":
			k.Image = n
		case "audio":
			k.Audio = n
		case "dir":
			k.Dir = n
		default:
			k.Other += n
		}
	}
	return k
}
