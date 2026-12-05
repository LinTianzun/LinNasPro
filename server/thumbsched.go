package main

import (
	"sort"
	"sync"
	"time"
)

const (
	// thumbMaxConcurrent 是全局同时生成缩略图的上限,避免一次浏览大量图片时
	// 同时拉起过多 ffmpeg 进程把 CPU / 磁盘打满。图片缩略图(单帧解码)比视频快得多,
	// 2 路在滚一屏 60 张的相册时明显排队(实测首屏要等十几秒),提高到 4 路兼顾吞吐与 CPU。
	thumbMaxConcurrent = 4
	// thumbFailTTL 是失败结果的缓存时长:同一输出文件在 5 分钟内失败过,
	// 直接复用错误,不再反复调用 ffmpeg。
	thumbFailTTL = 5 * time.Minute
	// thumbFailureMax 限制失败缓存条目数:条目只在「同一个 key 再次请求」时才会
	// 被清理,长时间运行 + 反复浏览坏文件会让这个 map 无界增长(第四轮审查 GO-P-13)。
	thumbFailureMax = 4096
)

// thumbSlots 是缩略图生成的全局信号量。
var thumbSlots = make(chan struct{}, thumbMaxConcurrent)

// thumbCall 是一次正在进行的缩略图生成。等待者通过 done 感知结束。
type thumbCall struct {
	done chan struct{}
	err  error
}

type thumbFailure struct {
	at  time.Time
	err error
}

var (
	thumbSchedMu  sync.Mutex
	thumbInflight = map[string]*thumbCall{}
	thumbFailures = map[string]thumbFailure{}
)

// generateThumbOnce 对同一 key(缩略图输出文件绝对路径)做单飞与失败缓存:
//   - 并发生成同一 key 时只有第一个真正执行 fn,其余等待并复用结果;
//   - fn 失败后 5 分钟内同一 key 直接返回缓存错误;
//   - 等待者不会被单个请求的取消影响(生成本身不接收请求上下文)。
func generateThumbOnce(key string, fn func() error) error {
	thumbSchedMu.Lock()
	if f, ok := thumbFailures[key]; ok {
		if time.Since(f.at) < thumbFailTTL {
			err := f.err
			thumbSchedMu.Unlock()
			return err
		}
		delete(thumbFailures, key)
	}
	if call, ok := thumbInflight[key]; ok {
		thumbSchedMu.Unlock()
		<-call.done
		return call.err
	}
	call := &thumbCall{done: make(chan struct{})}
	thumbInflight[key] = call
	thumbSchedMu.Unlock()

	err := runThumbWithSlot(fn)

	thumbSchedMu.Lock()
	call.err = err
	delete(thumbInflight, key)
	if err != nil {
		thumbFailures[key] = thumbFailure{at: time.Now(), err: err}
		pruneThumbFailuresLocked(time.Now())
	}
	close(call.done)
	thumbSchedMu.Unlock()
	return err
}

// pruneThumbFailuresLocked 清理过期失败缓存;仍超过上限时丢弃最早的一半。
// 调用方必须持有 thumbSchedMu。上限本身只是兜底:正常情况下过期项占总多数。
func pruneThumbFailuresLocked(now time.Time) {
	if len(thumbFailures) <= thumbFailureMax {
		return
	}
	for k, f := range thumbFailures {
		if now.Sub(f.at) >= thumbFailTTL {
			delete(thumbFailures, k)
		}
	}
	if len(thumbFailures) <= thumbFailureMax {
		return
	}
	// 极端情况:短时间内大量不同 key 失败(例如整个目录都是坏文件)。
	// 按写入时间排序,丢掉最早的一半,保证 map 有界且留下最近失败的缓存。
	keys := make([]string, 0, len(thumbFailures))
	for k := range thumbFailures {
		keys = append(keys, k)
	}
	sort.Slice(keys, func(i, j int) bool {
		return thumbFailures[keys[i]].at.Before(thumbFailures[keys[j]].at)
	})
	for _, k := range keys[:len(keys)/2] {
		delete(thumbFailures, k)
	}
}

// runThumbWithSlot 在全局并发上限内执行一次生成。
func runThumbWithSlot(fn func() error) error {
	thumbSlots <- struct{}{}
	defer func() { <-thumbSlots }()
	return fn()
}
